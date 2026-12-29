package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftCreativeEffectsTest {
    private val commands = setOf("effects.apply", "effects.setParam")
    private val effects = listOf(
        "light_leaks", "rgb_split", "posterize", "lens_flare", "edge_glow", "wonder_glow",
        "echo_glow", "glint", "brush_strokes", "emboss", "color_emboss", "roughen_edges",
        "replicate", "wave_warp", "turbulent_displace", "color_pass", "twirl", "lens_distortion",
    )
    private val frame = 8_467_200_000L
    private fun timeline(selected: Long? = 9L, count: Int = 5, known: Boolean = true,
                         ids: Set<String> = setOf("motion", "opacity", "time_remap", "lumetri")): CraftTimeline {
        val clip = CraftTimelineClip(9, "Scene", 12 * frame, 60 * frame, 1.0, false, ids,
            sound = 12, effectCount = count, effectStackKnown = known)
        return CraftTimeline(4uL, 0, frame, listOf(clip), selectedClipId = selected)
    }

    private fun catalog() = buildJsonArray {
        for (id in effects) addJsonObject {
            put("kind", "Video")
            put("id", id)
            if (id in listOf("twirl", "lens_distortion")) putJsonArray("paramInfo") {
                addJsonObject {
                    put("type", "float")
                    put("id", if (id == "twirl") "angle" else "curvature")
                    put("min", -100)
                    put("max", 100)
                }
            }
        }
        addJsonObject { put("id", "unknown") }
        addJsonObject { put("id", "motion") }
    }.toString()

    private fun singleTool(commands: Set<String>, timeline: CraftTimeline, raw: String?) =
        CraftCreativeEffects.tools(commands, timeline, raw).singleOrNull { it.id == "creative_effect" }

    private fun toolbox(timeline: CraftTimeline = timeline()) = CraftAgentToolbox(
        listOf(CraftAgentGroup("video", "Video")),
        listOf(assertNotNull(singleTool(commands, timeline, catalog()))),
    )

    private fun plan(toolbox: CraftAgentToolbox, choice: String) = toolbox.compose(
        """{"steps":[{"tool":"creative_effect","parameter":{"choice":"$choice"},"probability":0.98}]}""",
    ).steps

    @Test fun nativeCatalogOffersOnlyRecognizedVisualChoices() {
        val toolbox = toolbox()
        val request = toolbox.planRequest("add a glow", buildJsonObject {})
        val options = request.getValue("tools").jsonArray.single().jsonObject.getValue("parameter")
            .jsonObject.getValue("criteria").jsonObject
        assertEquals(effects.toSet(), options.keys)
        assertFalse("effects.apply" in request.toString())
        assertFails { plan(toolbox, "unknown") }
        for (choice in effects) {
            val steps = plan(toolbox, choice)
            CraftCreativeEffects.validate(steps, timeline())
            val edits = steps.single().edits
            assertEquals("effects.apply", edits.first().commandId)
            assertEquals(JsonPrimitive(choice), edits.first().parameters["effect"])
            assertEquals(buildJsonArray { add(9L) }, edits.first().parameters["clips"])
            assertEquals(42 * frame, CraftCreativeEffects.previewTick(steps, timeline()))
            assertEquals(if (choice in listOf("twirl", "lens_distortion")) 2 else 1, edits.size)
        }
    }

    @Test fun noEffectWhenCatalogOrNativeTargetIsInvalid() {
        for (invalid in listOf(null, "", "bad", "{}", "[]", """[{"id":"motion"}]""",
            """[{"id":"glint","kind":"Audio"}]""", """[{"id":"glint"},{"id":"glint"}]""")) {
            assertNull(singleTool(commands, timeline(), invalid))
        }
        for (changed in listOf(timeline(null), timeline(4), timeline(count = 256), timeline(known = false)))
            assertNull(singleTool(commands, changed, catalog()))
        assertNull(singleTool(setOf("effects.setParam"), timeline(), catalog()))
        val current = toolbox(timeline(ids = setOf("twirl", "emboss")))
        assertFails { plan(current, "twirl") }
        assertFails { plan(current, "emboss") }
    }

    @Test fun oneAvailableEffectDoesNotBreakTheNativeChoiceQuestion() {
        val only = assertNotNull(singleTool(commands, timeline(), """[{"id":"glint"}]"""))
        assertNull(only.parameter)
        assertEquals(JsonPrimitive("glint"), only.edits.single().parameters["effect"])
    }

    @Test fun neutralDefaultsRequireAvailableNumericParametersAndSafeBounds() {
        val distortion = """[{"id":"twirl","paramInfo":[{"id":"angle","type":"float","min":-100,"max":100}]}]"""
        assertNull(singleTool(setOf("effects.apply"), timeline(), distortion))
        for (invalid in listOf(distortion.replace("angle", "radius"), distortion.replace("float", "int"),
            distortion.replace(":100", ":60"), distortion.replace(":100", ":\"100\""))) {
            assertNull(singleTool(commands, timeline(), invalid))
        }
    }

    @Test fun distortionTargetsOnlyTheNewEffectAndRejectsStaleOrdering() {
        val steps = plan(toolbox(), "twirl")
        val write = steps.single().edits.last().parameters
        assertEquals(JsonPrimitive(5), write["effect"])
        assertEquals(JsonPrimitive(90.0), write["value"])
        assertFails { CraftCreativeEffects.validate(steps, timeline(count = 6)) }
        assertFails { CraftCreativeEffects.validate(steps, timeline(ids = setOf("twirl"))) }
        val earlier = CraftAgentStep("noise", "Noise", 1.0, true, listOf(
            CraftProposedEdit("effects.apply", buildJsonObject { put("effect", "noise") })))
        assertFails { CraftCreativeEffects.validate(listOf(earlier) + steps, timeline()) }
        CraftCreativeEffects.validate(steps + earlier, timeline())
        assertNull(CraftCreativeEffects.previewTick(listOf(earlier), timeline()))
    }
}
