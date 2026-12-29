package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftCreativeEffectsStackTest {
    private val frame = 8_467_200_000L
    private val commands = setOf("effects.apply", "effects.setParam")
    private val group = VideoEditGroup.STACKS
    private val catalog = buildJsonArray {
        fun effect(id: String, param: String? = null, max: Int = 100) = addJsonObject {
            put("id", id)
            put("kind", "Video")
            if (param != null) putJsonArray("paramInfo") {
                addJsonObject {
                    put("id", param)
                    put("type", "float")
                    put("min", 0)
                    put("max", max)
                }
            }
        }
        effect("rgb_split", "amount")
        effect("edge_glow", "intensity", 200)
        effect("light_leaks", "intensity")
        effect("wonder_glow", "intensity")
        effect("echo_glow", "intensity")
        effect("wave_warp", "height")
        effect("glint", "length")
        effect("posterize", "levels")
        effect("replicate", "count")
        effect("twirl", "angle")
        effect("color_emboss")
        effect("color_pass")
        effect("lens_flare")
        effect("brush_strokes")
        effect("roughen_edges")
        effect("emboss")
    }.toString()

    private fun timeline(count: Int = 5, extra: String? = null, selected: Long? = 19L): CraftTimeline {
        val effects = setOfNotNull("motion", "opacity", "time_remap", "lumetri", extra)
        val clip = CraftTimelineClip(19, "secret.mov", 90 * frame, 60 * frame, 1.0, false, effects, 20L, count)
        return CraftTimeline(5uL, 0L, frame, listOf(clip), selectedClipId = selected)
    }

    private fun tools(view: CraftTimeline) = assertNotNull(CraftVideoTools.toolbox(commands, view, catalog))

    @Test fun localRankerAndPlannerShareAllNativeCombinations() {
        val view = timeline()
        val toolbox = tools(view)
        val palette = CraftVideoPalette(view, toolbox)
        val options = palette.options(group)
        assertEquals(14, options.size)
        val ranking = palette.request(group, "project", "request", "add subtle highlights", false)
        assertEquals(options.map { it.id } + "keep_current", ranking.candidates.map { it.id })
        val model = toolbox.planRequest("Make it look like an old photograph", buildJsonObject {})
        val stack = model.getValue("tools").jsonArray.single { it.jsonObject["id"] == JsonPrimitive("creative_stack") }.jsonObject
        assertEquals(JsonPrimitive("creative_effect"), stack["family"])
        assertFalse("effects.setParam" in model.toString())
        for (option in options) {
            val choice = option.id.substringAfter('.')
            val plan = toolbox.compose(
                """{"steps":[{"tool":"creative_stack","probability":1,"parameter":{"choice":"$choice"}}]}"""
            )
            val picked = palette.step(group, option.id, "")
            assertEquals(option.label, plan.steps.single().label)
            assertEquals(picked.edits, CraftVideoTools.commands(plan.steps, view))
            assertEquals(picked.edits.indices.toSet(), plan.enabledEdits)
            assertEquals(120 * frame, CraftCreativeEffects.previewTick(plan.steps, view))
            assertTrue(picked.edits.count { it.commandId == "effects.apply" } in 2..3)
            assertTrue(picked.edits.all { it.commandId in commands && it.label == option.label })
        }
    }

    @Test fun cloudDiscoveryAndReviewBindOnlyTheOfferedStackToTheSelectedClip() {
        val view = timeline()
        val menu = WorkshopNativeMenu.video("private-target", tools(view), view)
        val mcp = WorkshopToolset(false, buildJsonObject { put("_tools", menu.snapshot()) })
        fun call(name: String, args: String) = mcp.execute(name, Json.parseToJsonElement(args).jsonObject)
        val list = call("list_presets", """{"group":"stacks","query":"neon"}""").output
        val option = list.getValue("choices").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive("creative_stack.neon_glitch"), option["id"])
        assertTrue("Edge glow + RGB split" in option.getValue("label").jsonPrimitive.content)
        for (token in listOf("secret.mov", "private-target", "effects.apply", "effects.setParam")) {
            assertFalse(token in list.toString())
        }
        val row = """{"id":"creative_stack.neon_glitch"}"""
        fun preview(rows: String) = call("preview_native", """{"title":"Glitch preview","choices":[$rows]}""").card
        val card = assertIs<WorkshopCard.Native>(preview(row))
        val context = buildJsonObject { put("_tools", menu.snapshot()) }
        for (prompt in listOf("/edit Neon glitch", "/edit creative_stack.neon_glitch",
            "/edit Neon glitch · Edge glow + RGB split")) {
            assertEquals(card.copy(title = "Review edits"), WorkshopShortcut.offer(prompt, false, context))
        }
        assertNull(WorkshopShortcut.offer("/edit Neon glitch | RGB split", false, context))
        assertNull(WorkshopShortcut.offer("/edit Neon", false, context))
        assertNull(WorkshopShortcut.offer("/edit Neon glitch=unexpected", false, context))
        val edits = CraftVideoTools.commands(menu.steps(card), view)
        assertEquals(listOf("effects.apply", "effects.setParam", "effects.apply", "effects.setParam"), edits.map { it.commandId })
        assertEquals(listOf("edge_glow", "rgb_split"), edits.filter { it.commandId == "effects.apply" }.map {
            assertEquals(buildJsonArray { add(19L) }, it.parameters["clips"])
            it.parameters.getValue("effect").jsonPrimitive.content
        })
        val writes = edits.filter { it.commandId == "effects.setParam" }.map { it.parameters }
        assertTrue(writes.all { it["clip"] == JsonPrimitive(19L) })
        assertEquals(listOf(5, 6), writes.map { it.getValue("effect").jsonPrimitive.int })
        assertEquals(listOf("intensity", "amount"), writes.map { it.getValue("param").jsonPrimitive.content })
        assertEquals(listOf(115.0, 12.0), writes.map { it.getValue("value").jsonPrimitive.double })
        assertNull(preview("""$row,{"id":"creative_effect.rgb_split"}"""))
        assertNull(preview("""{"id":"creative_stack.neon_glitch","value":10}"""))
        assertNull(preview("""{"id":"creative_stack.unknown"}"""))
        val changed = timeline(extra = "rgb_split")
        assertFails { WorkshopNativeMenu.video("private-target", tools(changed), changed).steps(card) }
    }

    @Test fun incompleteOrAmbiguousNativeCapabilitiesNeverProduceAPartialStack() {
        val glow = """{"id":"edge_glow","paramInfo":[{"id":"intensity","type":"float","min":0,"max":120}]}"""
        val split = """{"id":"rgb_split","paramInfo":[{"id":"amount","type":"float","min":0,"max":20}]}"""
        fun offered(raw: String, available: Set<String> = commands) =
            CraftCreativeEffects.tools(available, timeline(), raw).singleOrNull { it.id == "creative_stack" }
        val single = assertNotNull(offered("[$glow,$split]"))
        assertNull(single.parameter)
        assertEquals(4, single.edits.size)
        for (invalid in listOf(glow.replace("120", "100"), glow.replace("float", "int"),
            glow.replace("intensity", "intensity2"), glow.replace("120", "\"120\""),
            """{"id":"edge_glow","kind":"Audio"}""", "$glow,$glow")) {
            assertNull(offered("[$invalid,$split]"))
        }
        assertNull(offered("[$glow]"))
        assertNull(offered("[$glow,$split]", setOf("effects.apply")))
        val fixed = assertNotNull(offered("""[{"id":"emboss"},{"id":"glint"}]""", setOf("effects.apply")))
        assertEquals(listOf("effects.apply", "effects.apply"), fixed.edits.map { it.commandId })
    }

    @Test fun checkedIndicesNeverOverwriteAnotherEffectsParameters() {
        val view = timeline()
        val palette = CraftVideoPalette(view, tools(view))
        val step = palette.step(group, "creative_stack.vintage_postcard", "")
        assertEquals(JsonPrimitive(7), step.edits.last().parameters["effect"])
        for (stale in listOf(timeline(count = 4), timeline(selected = null), timeline(extra = "brush_strokes"))) {
            assertFails { CraftVideoTools.commands(listOf(step), stale) }
        }
        val partial = CraftAgentStep(step.toolId, step.label, 1.0, true, step.edits.dropLast(1))
        assertFails { CraftVideoTools.commands(listOf(partial), view) }
        assertFails { CraftVideoTools.commands(listOf(step, step), view) }
        val earlier = CraftAgentStep("grade", "Grade", 1.0, true, listOf(
            CraftProposedEdit("effects.apply", buildJsonObject { put("effect", "lumetri") })))
        assertFails { CraftVideoTools.commands(listOf(earlier, step), view) }
        val full = timeline(count = 255)
        assertTrue(CraftVideoPalette(full, tools(full)).options(group).isEmpty())
        val limited = timeline(count = 254)
        val options = CraftVideoPalette(limited, tools(limited)).options(group)
        assertTrue(options.isNotEmpty())
        assertFalse(options.any { it.id == "creative_stack.vintage_postcard" })
    }
}
