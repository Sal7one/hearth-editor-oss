package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopTimelineOpsTest {
    private val target = "private-target-snapshot"
    private val stack = """[null,{"kind":"edge_glow","label":"Edge glow"},{"kind":"rgb_split","label":"RGB split"}]"""

    private fun context(
        receipt: String? = target,
        effects: String = stack,
        eligible: Boolean = true,
        customize: JsonObjectBuilder.() -> Unit = {},
    ) = buildJsonObject {
        putJsonObject("_tools") {
            put("target", "private-menu")
            receipt?.let { put("handoffTarget", it) }
            put("curveEligible", eligible)
            put("effects", Json.parseToJsonElement(effects))
        }
        put("nativeReady", true)
        put("pendingReview", false)
        put("busy", false)
        put("previewBusy", false)
        put("hasDraft", false)
        put("playing", false)
        put("durationSeconds", 7)
        customize()
    }

    private fun WorkshopToolRegistry.request(name: String, args: String) =
        dispatch(name, Json.parseToJsonElement(args).jsonObject)

    private fun WorkshopToolRegistry.card(name: String, args: String): WorkshopCard.TimelineOp {
        val result = request(name, args)
        assertEquals(buildJsonObject { put("review_required", true) }, result.output)
        val card = assertIs<WorkshopCard.TimelineOp>(result.card)
        assertTrue(WorkshopCards.accepts(card, false))
        assertFalse(WorkshopCards.accepts(card, true))
        val json = Json.encodeToString(WorkshopCard.serializer(), card)
        assertEquals(card, Json.decodeFromString(WorkshopCard.serializer(), json))
        return card
    }

    private fun WorkshopToolRegistry.reject(name: String, args: String) {
        val result = request(name, args)
        assertNull(result.card, args)
        assertTrue("error" in result.output, args)
    }

    @Test fun curvesAreBoundToTheClipAndKeepPrivateIdentifiersLocal() {
        val registry = WorkshopToolRegistry(false, context())
        for (curve in listOf("slow_fast", "fast_slow", "pulse", "dip")) {
            for (strength in listOf(1, 75, 95)) {
                val args = """{"curve":"$curve","strength":$strength}"""
                val card = registry.card("continuous_speed_ramp", args)
                assertTrue(card.matches(context()))
                assertEquals(target, card.target)
                assertEquals(
                    Json.parseToJsonElement("""{"kind":"retime","clip":5,"sequence":9,"curve":"$curve","strength":$strength}"""),
                    card.operation(clip = 5, sequence = 9),
                )
                assertFalse(card.matches(context(receipt = "new-session")))
                assertFalse(card.matches(context(eligible = false)))
                assertFalse(card.copy(title = "Different edit").matches(context()))
                assertFalse(WorkshopCards.accepts(card.copy(from = 0), false))
                assertFalse(WorkshopCards.accepts(card.copy(strength = 0), false))
                assertFailsWith<IllegalArgumentException> { card.operation(0, 3) }
            }
        }
        assertEquals(75, registry.card("continuous_speed_ramp", """{"curve":"pulse"}""").strength)
    }

    @Test fun reorderMapsDisplayedPositionsToAbsoluteIndicesWithoutLeakingNativeKinds() {
        val registry = WorkshopToolRegistry(false, context())
        val inspected = registry.request("inspect_project", "{}").output
        assertEquals(
            Json.parseToJsonElement("""[{"position":1,"label":"Edge glow"},{"position":2,"label":"RGB split"}]"""),
            inspected["effects"],
        )
        val card = registry.card("reorder_effect", """{"from":2,"to":1}""")
        assertTrue(card.matches(context()))
        assertEquals(
            Json.parseToJsonElement("""{"kind":"reorder","clip":5,"sequence":9,"from":2,"to":1,"fromEffect":"rgb_split","toEffect":"edge_glow"}"""),
            card.operation(5, 9),
        )
        assertFalse(card.matches(context(effects = stack.replace("edge_glow", "unknown"))))
        assertFalse(card.matches(context(effects = stack.replace("null,", ""))))
        assertFalse(card.copy(fromEffect = "other").matches(context()))
        assertFalse(WorkshopCards.accepts(card.copy(to = 2), false))
        assertFalse(WorkshopCards.accepts(card.copy(kind = "other"), false))
        assertFalse(WorkshopCards.accepts(card.copy(curve = "dip"), false))
        val prompt = WorkshopSystemPrompt.text(false, context(), true)
        for (name in listOf("continuous_speed_ramp", "reorder_effect", "review_playback", "prepare_export")) {
            assertTrue(name in prompt)
            assertTrue(name in registry.tools.toString())
        }
        assertTrue("same response" in prompt)
        for (text in listOf(prompt, inspected.toString(), registry.tools.toString())) {
            assertFalse("private-" in text)
            assertFalse("edge_glow" in text)
            assertFalse("rgb_split" in text)
            assertFalse("Send alone" in text)
        }
    }

    @Test fun invalidOrProviderSuppliedNativeArgumentsNeverProduceCards() {
        val registry = WorkshopToolRegistry(false, context())
        for (args in listOf(
            """{}""", """{"curve":"invalid"}""", """{"curve":1}""", """{"curve":"slow_fast "}""",
            """{"curve":"pulse","clip":6}""", """{"curve":"pulse","target":"override"}""",
            """{"curve":"dip","strength":"85"}""", """{"curve":"dip","strength":96}""",
            """{"curve":"dip","strength":0}""", """{"curve":"dip","strength":1.25}""",
            """{"curve":"dip","strength":null}""",
        )) registry.reject("continuous_speed_ramp", args)
        for (args in listOf(
            """{"from":-1,"to":1}""", """{"from":0,"to":1}""", """{"from":1,"to":3}""",
            """{"from":1,"to":1}""", """{"from":"1","to":2}""", """{"from":1,"to":2.2}""",
            """{"from":1,"to":2,"fromEffect":"other"}""", """{"from":1,"to":2,"sequence":4}""",
        )) registry.reject("reorder_effect", args)
        registry.reject("show_ui", """{"template":"timeline_operation","data":{"title":"Fake","kind":"retime"}}""")
    }

    @Test fun staleAndUnavailableStatesHideToolsAndFailClosed() {
        for ((photo, snapshot) in listOf(
            true to context(),
            false to context(receipt = null),
            false to context { put("pendingReview", true) },
            false to context { put("hasDraft", true) },
            false to context { put("playing", true) },
            false to context { put("busy", true) },
            false to context { put("previewBusy", true) },
            false to context(eligible = false, effects = stack.replace("edge_glow", "")),
            false to context(eligible = false, effects = stack.replace("null,", "").replace("},{", "},null,{")),
        )) {
            val registry = WorkshopToolRegistry(photo, snapshot)
            val prompt = WorkshopSystemPrompt.text(photo, snapshot, true)
            for (name in listOf("continuous_speed_ramp", "reorder_effect")) {
                assertFalse(name in registry.tools.toString())
                assertFalse(name in prompt)
            }
            registry.reject("continuous_speed_ramp", """{"curve":"pulse"}""")
            registry.reject("reorder_effect", """{"from":1,"to":2}""")
            assertFalse("effects" in registry.request("inspect_project", "{}").output)
        }
    }

    @Test fun movesCanNeverCrossFixedSlotsEvenIfSomeAdjacentEffectsCanMove() {
        val rows = """[{"kind":"rgb_split","label":"RGB split"},""" + stack.drop(1)
        val registry = WorkshopToolRegistry(false, context(effects = rows))
        registry.reject("reorder_effect", """{"from":3,"to":1}""")
        registry.reject("reorder_effect", """{"from":1,"to":2}""")
        val card = registry.card("reorder_effect", """{"from":3,"to":2}""")
        assertEquals(3, card.from)
        assertEquals(2, card.to)
        assertTrue(card.matches(context(effects = rows)))
    }
}
