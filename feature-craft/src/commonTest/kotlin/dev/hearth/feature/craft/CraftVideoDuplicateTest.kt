package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoDuplicateTest {
    private val frame = 8_467_200_000L
    private val clip get() = CraftClip("9", "clip", "V1", frame * 4, frame * 10,
        selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true)
    private fun sequence(nextStart: Long) = Json.parseToJsonElement("""{
        "settings":{"frame_rate":{"num":30,"den":1}},"selection":[9],"transitionSelection":[],"gapSelection":null,
        "video":[{"locked":false,"enabled":true,"transitions":[],"items":[
          {"clip":9,"start":${frame * 4},"duration":${frame * 10},"enabled":true,"link":null,"speed":1.0,"reverse":false},
          {"clip":10,"start":$nextStart,"duration":$frame,"enabled":true}]}],"audio":[]}""").jsonObject

    @Test fun copyTouchesOriginalButNeverOverwritesTheNextClip() {
        val context = craftVideoMoveContext(sequence(frame * 24), "7")!!
        val plan = craftVideoDuplicatePlan(context, "7", listOf(clip), frame * 5)!!
        assertEquals(frame * 14, plan.start)
        assertEquals(frame * 10, plan.duration)
        assertEquals(frame * 15, plan.reviewTime)
        val params = craftVideoDuplicateParams(context, plan)
        assertTrue(params["copy"]!!.jsonPrimitive.boolean)
        assertFalse(params["insert"]!!.jsonPrimitive.boolean)
        assertFalse(params["linked"]!!.jsonPrimitive.boolean)
        val overlapping = craftVideoMoveContext(sequence(frame * 23), "7")!!
        assertNull(craftVideoDuplicatePlan(overlapping, "7", listOf(clip), frame * 5))
        assertNull(craftVideoDuplicatePlan(context, "8", listOf(clip), frame * 5))
        assertNull(craftVideoDuplicatePlan(context, "7", listOf(clip.copy(trackLocked = true)), frame * 5))
    }

    @Test fun longerClipsAreNotLimitedByTheMoveSliderRange() {
        val trim = CraftVideoTrimContext("7", "9", "V1", frame, frame * 500, frame)
        val selected = clip.copy(start = frame, duration = frame * 500)
        val context = CraftVideoMoveContext(trim, emptyList())
        val plan = craftVideoDuplicatePlan(context, "7", listOf(selected), frame * 2)!!
        assertEquals(frame * 501, plan.start)
        assertEquals(frame * 500, plan.duration)
    }
}
