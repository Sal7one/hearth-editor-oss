package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoTransitionsTest {
    private val frame = 8_467_200_000L
    private val video = "sequence.applyVideoTransition"
    private val audio = "sequence.applyAudioTransition"
    private val available = setOf(video, audio)

    private fun clip(id: Int, start: Int, duration: Int = 90, link: Int? = null, enabled: Boolean = true) =
        """{"clip":$id,"start":${frame * start},"duration":${frame * duration},"link":$link,"enabled":$enabled}"""

    private fun inspected(
        items: String, selected: Int = 1, transitions: String = "[]", sound: String = "",
        audioLocked: Boolean = false, audioTransitions: String = "[]",
    ) = assertNotNull(CraftTimeline.parse("""{
        "revision":3,"sequence":{"id":9,"settings":{"frame_rate":{"num":30,"den":1}},
        "selection":[$selected],"video":[{"enabled":true,"locked":false,"transitions":$transitions,"items":[$items]}],
        "audio":[{"enabled":true,"locked":$audioLocked,"muted":false,"transitions":$audioTransitions,"items":[$sound]}]}}
        """))

    private fun toolbox(timeline: CraftTimeline) = assertNotNull(CraftVideoTools.toolbox(available, timeline))
    private fun transition(name: String, target: String = "all") =
        """{"tool":"transition","probability":0.95,"target":{"choice":"$target"},"parameter":{"choice":"$name"}}"""
    private fun fade(edge: String, seconds: Double, target: String = "clip1") =
        """{"tool":"fade_$edge","probability":0.98,"target":{"choice":"$target"},"parameter":{"type":"exact","value":$seconds}}"""
    private fun steps(timeline: CraftTimeline, vararg rows: String) =
        toolbox(timeline).compose("""{"steps":[${rows.joinToString()}]}""").steps

    @Test fun offersOnlyTypedTransitionsAndTheFourSupportedDipColors() {
        val timeline = inspected(clip(1, 0) + "," + clip(2, 90))
        val tools = toolbox(timeline)
        val request = tools.planRequest("A soft wipe", CraftVideoTools.state(timeline))
        assertFalse(video in request.toString())
        val choices = request["tools"]!!.jsonArray.single { it.jsonObject["id"] == JsonPrimitive("transition") }
            .jsonObject["parameter"]!!.jsonObject["criteria"]!!.jsonObject
        assertEquals(36, choices.size)
        assertEquals(17, choices.keys.count { !CraftVideoTransitions.isDirectional(it) })
        val colors = mapOf("dip_red" to "#D93333", "dip_amber" to "#FFB02E", "dip_blue" to "#3A86FF", "dip_purple" to "#A855F7")
        for (choice in choices.keys.filterNot(CraftVideoTransitions::isDirectional)) {
            val chosen = steps(timeline, transition(choice))
            val edit = CraftVideoTools.commands(chosen, timeline).single()
            assertEquals(video, edit.commandId)
            assertEquals(JsonPrimitive(2), edit.parameters["clip"])
            assertEquals(JsonPrimitive("in"), edit.parameters["edge"])
            assertEquals(JsonPrimitive(23), edit.parameters["frames"])
            val color = colors[choice]
            assertEquals(JsonPrimitive(if (color == null) choice else "dip_to_color"), edit.parameters["effect"])
            if (color == null) assertNull(edit.parameters["params"])
            else assertEquals(JsonPrimitive(color), edit.parameters["params"]?.jsonObject?.get("color"))
            assertEquals(89 * frame, CraftVideoTransitions.previewTick(timeline, chosen))
        }
        assertFails { steps(timeline, transition("arbitrary_transition")) }
        assertNull(CraftVideoTools.toolbox(setOf(audio), timeline))
    }

    @Test fun directionalChoicesBindARealCutAndKeepLocalAndCloudCommandsIdentical() {
        val timeline = inspected(clip(1, 0) + "," + clip(2, 90))
        val tools = toolbox(timeline)
        val palette = CraftVideoPalette(timeline, tools)
        val group = VideoEditGroup.DIRECTIONAL
        val request = palette.request(group, "p", "q", "slide from the bottom", false)
        assertEquals(20, request.candidates.size)
        assertEquals("keep_current", request.candidates.last().id)
        assertEquals(17, palette.options(VideoEditGroup.TRANSITIONS).size)
        val menu = WorkshopNativeMenu.video("session", tools, timeline)
        val workshop = WorkshopToolset(false, buildJsonObject { put("_tools", menu.snapshot()) })
        val listed = workshop.execute("list_presets", buildJsonObject { put("group", "directional") })
        assertEquals(19, listed.output.getValue("choices").jsonArray.size)
        fun preview(vararg ids: String) = workshop.execute("preview_native", buildJsonObject {
            put("title", "Review")
            putJsonArray("choices") { ids.forEach { id -> addJsonObject { put("id", id) } } }
        }).card
        for (option in palette.options(group)) {
            val key = option.id.removePrefix("transition.")
            val step = steps(timeline, transition(key, "cut1"))
            val edit = step.single().edits.single()
            assertEquals(video, edit.commandId)
            val params = edit.parameters
            assertEquals(JsonPrimitive(2), params["clip"])
            assertEquals(JsonPrimitive(23), params["frames"])
            assertEquals(JsonPrimitive("in"), params["edge"])
            assertEquals(89 * frame, CraftVideoTransitions.previewTick(timeline, step))
            assertEquals(params, palette.step(group, option.id, "").edits.single().parameters)
            val card = assertIs<WorkshopCard.Native>(preview(option.id))
            assertEquals(params, menu.steps(card).single().edits.single().parameters)
            assertFails { menu.steps(card.copy(target = "different session")) }
            assertNull(preview(option.id, "transition.cross_dissolve"))
            when {
                "_from_" in key -> {
                    assertEquals(JsonPrimitive(key.substringBefore("_from_")), params["effect"])
                    val index = listOf("top", "right", "bottom", "left").indexOf(key.substringAfter("_from_"))
                    assertEquals(buildJsonObject { put("direction", index) }, params["params"])
                    assertNull(params["reverse"])
                }
                key.startsWith("reverse_") -> {
                    assertEquals(JsonPrimitive(key.removePrefix("reverse_")), params["effect"])
                    assertEquals(JsonPrimitive(true), params["reverse"])
                    assertNull(params["params"])
                }
                else -> {
                    assertEquals(JsonPrimitive(key.substringBeforeLast("_")), params["effect"])
                    assertEquals(buildJsonObject {
                        put("angle", if (key.endsWith("plus45")) 45 else -45)
                        put("feather", if (key.startsWith("soft_")) 300 else 0)
                    }, params["params"])
                    assertNull(params["reverse"])
                }
            }
        }
    }

    @Test fun selectionPrefersAnIncomingCutWhileAllPreservesNativeOrder() {
        val timeline = inspected((1..4).joinToString { clip(it, (it - 1) * 90) }, selected = 3)
        val targets = toolbox(timeline).tools.single { it.id == "transition" }.targets
        assertEquals("cut2", targets.first().id)
        assertTrue("before the selected clip" in targets.first().description)
        val selected = steps(timeline, transition("cross_dissolve", targets.first().id))
        assertEquals(JsonPrimitive(3), selected.single().edits.single().parameters["clip"])
        val all = steps(timeline, transition("film_dissolve"))
        assertEquals(listOf(2, 3, 4), CraftVideoTools.commands(all, timeline).map { it.parameters.getValue("clip").jsonPrimitive.int })
    }

    @Test fun pictureAndAudioFadeTogetherOnlyOnSynchronizedOpenEdges() {
        val picture = clip(1, 0, link = 8)
        val soundtrack = clip(2, 0, link = 8)
        val timeline = inspected(picture, sound = soundtrack)
        val plan = steps(timeline, fade("in", 0.5), fade("out", 1.0))
        assertEquals(listOf("fade_in", "fade_out"), plan.map { it.toolId })
        val edits = CraftVideoTools.commands(plan, timeline)
        assertEquals(listOf(video, audio, video, audio), edits.map { it.commandId })
        assertEquals(listOf(15, 15, 30, 30), edits.map { it.parameters.getValue("frames").jsonPrimitive.int })
        assertEquals(listOf(1, 2, 1, 2), edits.map { it.parameters.getValue("clip").jsonPrimitive.int })
        assertEquals(JsonPrimitive("constant_power"), edits[1].parameters["effect"])
        assertEquals(7 * frame, CraftVideoTransitions.previewTick(timeline, plan))
        assertEquals(74 * frame, CraftVideoTransitions.previewTick(timeline, plan.takeLast(1)))
        val busy = """[{"start":0,"duration":$frame}]"""
        for (unsupported in listOf(
            inspected(picture, sound = soundtrack, audioLocked = true),
            inspected(picture, sound = soundtrack, audioTransitions = busy),
            inspected(picture, sound = clip(2, 1, link = 8)),
            inspected(picture, sound = soundtrack + "," + clip(3, 90, link = 8)),
            inspected(picture, sound = soundtrack + "," + clip(3, 90)),
        )) {
            val single = steps(unsupported, fade("out", 0.5)).single().edits.single()
            assertEquals(video, single.commandId)
            assertTrue("picture" in single.label.orEmpty())
        }
    }

    @Test fun gapsAndOccupiedOrUnknownSpansDoNotRedirectTransitions() {
        val items = clip(1, 0) + "," + clip(2, 90)
        val gap = inspected(clip(1, 0) + "," + clip(2, 120))
        assertTrue(toolbox(gap).tools.none { it.id == "transition" })
        val isolated = steps(gap, fade("in", 1.0, "clip2")).single().edits.single()
        assertEquals(JsonPrimitive(2), isolated.parameters["clip"])
        val busy = """[{"start":${frame * 78},"duration":${frame * 24}}]"""
        assertTrue(toolbox(inspected(items, transitions = busy)).tools.none { it.id == "transition" })
        val disabled = inspected(clip(1, 0) + "," + clip(2, 90, enabled = false))
        assertEquals(listOf("fade_in"), toolbox(disabled).tools.map { it.id })
        assertNull(CraftVideoTools.toolbox(available, inspected(items, transitions = "[{}]")))
        assertNull(CraftVideoTools.toolbox(available, inspected(clip(2, 90) + "," + clip(1, 0))))
        assertNull(CraftVideoTools.toolbox(available, inspected(clip(1, 0, 1))))
        assertNull(CraftVideoTools.toolbox(available, inspected(clip(1, 0) + "," + clip(2, 89))))
    }

    @Test fun shortFadesAreClampedToFreeSpaceAndNativeFrameLimits() {
        val timeline = inspected(clip(1, 0, 12), transitions = """[{"start":${frame * 4},"duration":${frame * 4}}]""")
        val edits = steps(timeline, fade("in", 2.0), fade("out", 2.0)).flatMap { it.edits }
        assertEquals(listOf(4, 4), edits.map { it.parameters.getValue("frames").jsonPrimitive.int })
        val veryLong = inspected(clip(1, 0, 300))
        assertEquals(JsonPrimitive(120), steps(veryLong, fade("out", 3600.0)).single().edits.single().parameters["frames"])
    }
}
