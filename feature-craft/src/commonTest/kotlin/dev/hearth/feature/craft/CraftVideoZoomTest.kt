package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoZoomTest {
    private val trim = CraftVideoTrimContext("7", "9", "V1", 1000, 4000, 1000)
    private val source = CraftVideoSlipContext(trim, 12, 3000, 10_000)
    private val context = CraftVideoGradeContext("7", "9", "V1", 1000, 4000, listOf("motion"), zoom = CraftVideoZoomContext(source, 100.0))
    private val clip = CraftClip("9", "clip", "V1", 1000, 4000, selected = true, speed = 1.0, reverse = false,
        scaleSnapshot = CraftVideoScaleSnapshot(100f, false, true), enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun zoomUsesTwoOrderedLinearNativeScaleKeyframesAndPreservesPeers() {
        val draft = CraftVideoGradeDraft("9", brightness = 10, zoom = CraftVideoZoom.IN, zoomAmount = 15)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft)!!
        val keys = plan.filter { it.parameters["effect"]?.jsonPrimitive?.content == "motion" }
        assertEquals(listOf(1000L, 4000L), keys.map { it.parameters.getValue("time").jsonPrimitive.long })
        assertEquals(listOf(100f, 115f), keys.map { it.parameters.getValue("value").jsonPrimitive.float })
        assertTrue(keys.all { it.parameters["param"]!!.jsonPrimitive.content == "scale" && it.parameters["keyframe"]!!.jsonPrimitive.boolean })
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "brightness_contrast" })
        val out = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft.copy(zoom = CraftVideoZoom.OUT))!!
        assertEquals(listOf(100f, 85f), out.filter { it.parameters["effect"]?.jsonPrimitive?.content == "motion" }.map { it.parameters.getValue("value").jsonPrimitive.float })
    }

    @Test fun neutralAndUnsafeMotionCannotCreateAKeyframe() {
        val neutral = CraftVideoGradeDraft("9", zoom = CraftVideoZoom.IN, zoomAmount = 0)
        assertEquals(emptyList(), craftVideoGradePlan(context, "7", listOf(clip), 2000, neutral))
        val state = CraftWorkspaceState(photo = false, revision = "7", clips = listOf(clip), time = 2000,
            videoGradeContext = context, videoGradeDraft = neutral, previewReady = true)
        assertFalse(craftGradeAllowsApply(state))
        assertFalse(craftVideoZoomValid(context, "8", listOf(clip), 2000))
        assertFalse(craftVideoZoomValid(context, "7", listOf(clip), 1000))
        assertFalse(craftVideoZoomValid(context, "7", listOf(clip.copy(scaleSnapshot = CraftVideoScaleSnapshot(100f, true, true))), 2000))
        assertFalse(craftVideoZoomValid(context, "7", listOf(clip.copy(scaleSnapshot = CraftVideoScaleSnapshot(100f, false, false))), 2000))
        assertFalse(craftVideoZoomValid(context, "7", listOf(clip.copy(reverse = true)), 2000))
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, neutral.copy(zoomAmount = 51)))
    }

    @Test fun inspectionRefusesMaskedOrAnimatedMotion() {
        fun sequence(masks: Int, keys: Int) = Json.parseToJsonElement("""{
          "selection":[9],"transitionSelection":[],"gapSelection":null,
          "video":[{"locked":false,"enabled":true,"items":[{"clip":9,"start":1000,"duration":4000,
            "enabled":true,"effects":[{"effect":"motion","enabled":true,"masks":$masks,
            "params":{"scale":{"value":"Float(100.0)","keyframes":$keys},
            "uniform_scale":{"value":"Bool(true)","keyframes":0}}}]}]}],"audio":[]
        }""").jsonObject
        assertNotNull(craftVideoGradeContext(sequence(0, 0), "7", source)?.zoom)
        assertNull(craftVideoGradeContext(sequence(1, 0), "7", source)?.zoom)
        assertNull(craftVideoGradeContext(sequence(0, 1), "7", source)?.zoom)
        assertNull(craftVideoGradeContext(sequence(0, 0), "7", null)?.zoom)
    }
}
