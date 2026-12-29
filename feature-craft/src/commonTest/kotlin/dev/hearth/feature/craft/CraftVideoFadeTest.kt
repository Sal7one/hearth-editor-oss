package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoFadeTest {
    private val trim = CraftVideoTrimContext("7", "9", "V1", 1000, 4000, 1000)
    private val source = CraftVideoSlipContext(trim, 12, 3000, 10_000)
    private val context = CraftVideoGradeContext("7", "9", "V1", 1000, 4000, listOf("motion", "opacity"), CraftVideoFadeContext(source, 80f))
    private val clip = CraftClip("9", "clip", "V1", 1000, 4000, selected = true, speed = 1.0, reverse = false,
        opacitySnapshot = CraftVideoOpacitySnapshot(80f, false), enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun keyframesAreOrderedAndTheRampDoesNotReplaceColorPeers() {
        val draft = CraftVideoGradeDraft("9", brightness = 10, fade = CraftVideoFade.IN)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft)!!
        val frames = plan.filter { it.parameters["keyframe"]?.jsonPrimitive?.booleanOrNull == true }
        assertEquals(2, frames.size)
        assertEquals(listOf(1000L, 4000L), frames.map { it.parameters.getValue("time").jsonPrimitive.long })
        assertEquals(listOf(0f, 80f), frames.map { it.parameters.getValue("value").jsonPrimitive.float })
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "brightness_contrast" })
        val out = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft.copy(fade = CraftVideoFade.OUT))!!
        assertEquals(listOf(80f, 0f), out.filter { it.parameters["keyframe"]?.jsonPrimitive?.booleanOrNull == true }.map { it.parameters.getValue("value").jsonPrimitive.float })
        assertEquals(10, draft.copy(fade = CraftVideoFade.NONE).brightness)
    }

    @Test fun unsafeTimingStaleSourceAndAnimatedOpacityAreRejected() {
        assertTrue(craftVideoFadeValid(context, "7", listOf(clip), 2000))
        assertFalse(craftVideoFadeValid(context, "8", listOf(clip), 2000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip), 1000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip), 4000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip), 2500))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip.copy(speed = 2.0)), 2000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip.copy(reverse = true)), 2000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip.copy(opacitySnapshot = CraftVideoOpacitySnapshot(80f, true))), 2000))
        assertFalse(craftVideoFadeValid(context, "7", listOf(clip.copy(opacitySnapshot = CraftVideoOpacitySnapshot(70f, false))), 2000))
        assertFalse(craftVideoFadeValid(context.copy(fade = CraftVideoFadeContext(source.copy(sourceDuration = 6000), 80f)), "7", listOf(clip), 2000))
        assertNull(craftVideoGradePlan(context.copy(fade = null), "7", listOf(clip), 2000, CraftVideoGradeDraft("9", fade = CraftVideoFade.IN)))
    }

    @Test fun inspectionRequiresStaticUnmaskedOpacityBeforeOfferingFade() {
        fun sequence(mask: Int, keys: Int) = Json.parseToJsonElement("""{
          "selection":[9],"transitionSelection":[],"gapSelection":null,
          "video":[{"locked":false,"enabled":true,"items":[{"clip":9,"start":1000,"duration":4000,
            "enabled":true,"effects":[{"effect":"opacity","enabled":true,"masks":$mask,
            "params":{"opacity":{"value":"Float(80.0)","keyframes":$keys}}}]}]}],"audio":[]
        }""").jsonObject
        assertNotNull(craftVideoGradeContext(sequence(0, 0), "7", source)?.fade)
        assertNull(craftVideoGradeContext(sequence(1, 0), "7", source)?.fade)
        assertNull(craftVideoGradeContext(sequence(0, 1), "7", source)?.fade)
        assertNull(craftVideoGradeContext(sequence(0, 0), "7", null)?.fade)
    }

    @Test fun boundedFadeLengthsKeepOrderedKeysAndRequireAVisibleReviewFrame() {
        val draft = CraftVideoGradeDraft("9", brightness = 10, fade = CraftVideoFade.IN, fadeIntervals = 2)
        val fadeIn = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft)!!
        assertEquals(listOf(1000L, 3000L), fadeIn.filter { it.parameters["keyframe"]?.jsonPrimitive?.booleanOrNull == true }
            .map { it.parameters.getValue("time").jsonPrimitive.long })
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 3000, draft))
        val out = draft.copy(fade = CraftVideoFade.OUT)
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, out))
        val fadeOut = craftVideoGradePlan(context, "7", listOf(clip), 3000, out)!!
        assertEquals(listOf(2000L, 4000L), fadeOut.filter { it.parameters["keyframe"]?.jsonPrimitive?.booleanOrNull == true }
            .map { it.parameters.getValue("time").jsonPrimitive.long })
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, draft.copy(fadeIntervals = 4)))
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, draft.copy(fadeIntervals = 301)))
        assertEquals(10, draft.copy(fadeIntervals = 0).brightness)
    }
}
