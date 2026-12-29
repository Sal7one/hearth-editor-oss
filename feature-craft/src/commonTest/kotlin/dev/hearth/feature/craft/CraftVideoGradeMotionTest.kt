package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoGradeMotionTest {
    private val frame = 8_467_200_000L
    private fun snapshot(audio: Long = 10, locked: Boolean = false, sourceIn: Long = frame * 20) =
        Json.parseToJsonElement("""{
            "root":{"children":[{"item":4,"type":"Movie","duration":${frame * 100}}]},
            "sequence":{"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[9],"transitionSelection":[],"gapSelection":null,"hearthTrimPair":{"video":9,"audio":$audio},
            "video":[{"locked":false,"enabled":true,"transitions":[],"items":[{"clip":9,"item":4,
            "start":${frame * 3},"duration":${frame * 60},"sourceIn":$sourceIn,"sourceOut":${sourceIn + frame * 60},
            "frameHold":false,"enabled":true,"link":1,"speed":1.0,"reverse":false,
            "effects":[{"effect":"motion","enabled":true,"masks":0,"params":{
                "rotation":{"value":"Float(10.5)","keyframes":0},
                "scale":{"value":"Float(100.0)","keyframes":0},"uniform_scale":{"value":"Bool(true)","keyframes":0},
                "position":{"value":"Vec2(Vec2 { x: 320.0, y: 180.0 })","keyframes":0}}},
                {"effect":"opacity","enabled":true,"masks":0,"params":{"opacity":{"value":"Float(90.0)","keyframes":0}}}]}]}],
            "audio":[{"locked":$locked,"enabled":true,"transitions":[],"items":[{"clip":10,"enabled":true,"link":1}]}]}}
        """).jsonObject
    private val clip = CraftClip("9", "clip", "V1", frame * 3, frame * 60, selected = true,
        speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true,
        scaleSnapshot = CraftVideoScaleSnapshot(100f, false, true),
        positionSnapshot = CraftVideoPositionSnapshot(CraftVideoPosition(320.0, 180.0), false),
        rotationSnapshot = CraftVideoRotationSnapshot(10.5f, false),
        opacitySnapshot = CraftVideoOpacitySnapshot(90f, false))

    @Test fun animationRequiresVerifiedPairAndDoesNotPermitSlip() {
        val source = assertNotNull(craftVideoAnimationSource(snapshot(), "7"))
        assertEquals("10", source.trim.audioPartnerId)
        assertNull(craftVideoSlipContext(snapshot(), "7"))
        assertFalse(craftVideoSlipPlan(source, "7", listOf(clip), frame * 33, CraftVideoSlipDraft("9", 1)))
        assertNull(craftVideoAnimationSource(snapshot(audio = 11), "7"))
        assertNull(craftVideoAnimationSource(snapshot(locked = true), "7"))
        assertNull(craftVideoAnimationSource(snapshot(sourceIn = frame * 41), "7"))
        assertNull(craftVideoAnimationSource(snapshot(sourceIn = 1), "7"))
    }

    @Test fun sampleIsAnInteriorFrameEvenOnShortOrOddLengthClips() {
        val trim = assertNotNull(craftVideoAnimationSource(snapshot(), "7")).trim
        assertEquals(frame * 33, trim.motionReviewTick())
        assertEquals(frame * 4, trim.copy(duration = frame * 3).motionReviewTick())
        assertNull(trim.copy(duration = frame * 2).motionReviewTick())
        assertNull(trim.copy(duration = frame * 3 + 1).motionReviewTick())
        assertNull(trim.copy(start = Long.MAX_VALUE).motionReviewTick())
    }

    @Test fun shortestFadesCanBePreviewedNearTheRespectiveEdges() {
        val view = snapshot()
        val source = assertNotNull(craftVideoAnimationSource(view, "7"))
        val grade = assertNotNull(craftVideoGradeContext(view.getValue("sequence").jsonObject, "7", source))
        fun preview(time: Long, fade: CraftVideoFade) = craftVideoFadeTiming(grade, "7", listOf(clip), time, fade, 2)
        assertEquals(CraftVideoFadeTiming(frame * 3, frame * 5), preview(clip.start + frame, CraftVideoFade.IN))
        assertEquals(CraftVideoFadeTiming(frame * 60, frame * 62), preview(clip.start + clip.duration - 2 * frame, CraftVideoFade.OUT))
        assertNull(preview(frame * 33, CraftVideoFade.OUT))
    }

    @Test fun combinedMoveAndFadeOnlyKeyframeTheVideoAndPreserveOtherAdjustments() {
        val view = snapshot()
        val source = assertNotNull(craftVideoAnimationSource(view, "7"))
        val grade = assertNotNull(craftVideoGradeContext(view.getValue("sequence").jsonObject, "7", source))
        val before = CraftVideoGradeDraft("9", brightness = 5, fade = CraftVideoFade.IN)
        val move = VideoCameraPreset.LEFT.applyTo(before, 640, 360)
        assertEquals(before, VideoCameraPreset.NONE.applyTo(move, 640, 360))
        val plan = assertNotNull(craftVideoGradePlan(grade, "7", listOf(clip), frame * 33, move))
        val keys = plan.map { it.parameters }.filter { it["keyframe"]?.jsonPrimitive?.booleanOrNull == true }
        assertEquals(listOf("opacity", "opacity", "scale", "scale", "position", "position"),
            keys.map { it.getValue("param").jsonPrimitive.content })
        assertTrue(keys.all { it.getValue("clip").jsonPrimitive.long == 9L })
        assertEquals(List(3) { listOf(frame * 3, frame * 62) }.flatten(), keys.map { it.getValue("time").jsonPrimitive.long })
        assertEquals(118.0, keys[3].getValue("value").jsonPrimitive.double)
        assertEquals(listOf(288.0, 180.0), keys[5].getValue("value").jsonArray.map { it.jsonPrimitive.double })
        assertTrue(plan.any { it.parameters["effect"]?.jsonPrimitive?.content == "brightness_contrast" })
    }
    private fun grade(): CraftVideoGradeContext {
        val view = snapshot()
        val source = assertNotNull(craftVideoAnimationSource(view, "7"))
        return assertNotNull(craftVideoGradeContext(view.getValue("sequence").jsonObject, "7", source))
    }

    private val threeKeys = CraftVideoGradeDraft(
        "9", keyframes = listOf(
            CraftVideoGradeKeyframe(0),
            CraftVideoGradeKeyframe(17, zoom = 14, x = -20, y = 7, opacity = 50),
            CraftVideoGradeKeyframe(59, zoom = -2, opacity = 0),
        ), reviewKey = 1,
    )

    @Test fun keysUseAbsoluteTicksAndSavedOffsetsWithNoAudioWrites() {
        val context = grade()
        fun plan(draft: CraftVideoGradeDraft) =
            assertNotNull(craftVideoGradePlan(context, "7", listOf(clip), frame * 33, draft))
        val edits = plan(threeKeys)
        assertEquals(9, edits.size)
        assertTrue(edits.all { it.command == "effects.setParam" && it.parameters.getValue("clip").jsonPrimitive.long == 9L &&
            it.parameters.getValue("keyframe").jsonPrimitive.boolean })
        val times = edits.map { it.parameters.getValue("time").jsonPrimitive.long }
        assertEquals(listOf(3L, 20L, 62L).flatMap { tick -> List(3) { frame * tick } }, times)
        assertEquals(114.0, edits[3].parameters.getValue("value").jsonPrimitive.double)
        assertEquals(listOf(300.0, 187.0), edits[4].parameters.getValue("value").jsonArray.map { it.jsonPrimitive.double })
        assertEquals(45.0, edits[5].parameters.getValue("value").jsonPrimitive.double)
        assertEquals(98.0, edits[6].parameters.getValue("value").jsonPrimitive.double)
        assertEquals(0.0, edits[8].parameters.getValue("value").jsonPrimitive.double)
        assertEquals(frame * 20, threeKeys.keyframeReviewTime(context))
        assertEquals(frame * 62, threeKeys.copy(reviewKey = 2).keyframeReviewTime(context))
        assertNull(threeKeys.copy(reviewKey = -1).keyframeReviewTime(context))
        assertEquals(edits, plan(threeKeys.copy(reviewKey = -1)))
    }

    @Test fun protectedOrStaleChannelsDoNotReceiveKeys() {
        val context = grade()
        fun plan(draft: CraftVideoGradeDraft, current: CraftClip = clip, base: CraftVideoGradeContext = context) =
            craftVideoGradePlan(base, "7", listOf(current), frame * 33, draft)
        val animated = clip.copy(scaleSnapshot = clip.scaleSnapshot!!.copy(animated = true))
        assertNull(plan(threeKeys, animated))
        assertNull(plan(threeKeys, clip.copy(trackLocked = true)))
        assertNull(plan(threeKeys, base = context.copy(revision = "8")))
        assertNull(plan(threeKeys, base = context.copy(pan = null)))
        assertNull(plan(threeKeys, base = context.copy(fade = null)))
        assertNull(plan(threeKeys.copy(zoom = CraftVideoZoom.IN, zoomAmount = 10)))
        assertNull(plan(threeKeys.copy(fade = CraftVideoFade.OUT)))
        val pan = threeKeys.copy(keyframes = threeKeys.keyframes.map { it.copy(zoom = 0, opacity = 100) })
        val edits = assertNotNull(plan(pan, animated, context.copy(zoom = null)))
        assertEquals(3, edits.size)
        assertTrue(edits.all { it.parameters.getValue("param").jsonPrimitive.content == "position" })
        assertTrue(assertNotNull(plan(CraftVideoGradeDraft("9").withEditableKeys(59))).isEmpty())
    }

    @Test fun invalidShapesAndRangesRejectTheEntireGrade() {
        val context = grade()
        fun reject(draft: CraftVideoGradeDraft) = assertNull(
            craftVideoGradePlan(context, "7", listOf(clip), frame * 33, draft.copy(brightness = 10)),
        )
        val keys = threeKeys.keyframes
        val mid = keys[1]
        reject(threeKeys.copy(reviewKey = 3))
        reject(threeKeys.copy(reviewKey = -2))
        reject(threeKeys.copy(keyframes = emptyList()))
        reject(threeKeys.copy(keyframes = keys.reversed()))
        reject(threeKeys.copy(keyframes = listOf(keys[0], mid)))
        reject(threeKeys.copy(keyframes = listOf(mid, keys.last())))
        reject(threeKeys.copy(keyframes = (0L..5L).map { CraftVideoGradeKeyframe(it) } + keys.last()))
        for (bad in listOf(mid.copy(frame = 0), mid.copy(frame = 59), mid.copy(frame = Long.MAX_VALUE),
            mid.copy(zoom = -51), mid.copy(x = 201), mid.copy(y = -201), mid.copy(opacity = 101))) {
            reject(threeKeys.copy(keyframes = listOf(keys[0], bad, keys.last())))
        }
    }

    @Test fun presetConversionInsertionAndResetPreserveTheGrade() {
        val original = CraftVideoGradeDraft("9", brightness = 20, hsl = CraftVideoHsl(shift = 8))
        val preset = VideoCameraPreset.LEFT.applyTo(original, 640, 360)
        val manual = preset.withEditableKeys(59)
        assertEquals(CraftVideoGradeKeyframe(59, zoom = 18, x = -32), manual.keyframes.last())
        assertEquals(original, manual.resetPage(VideoGradePage.KEYFRAMES))
        assertNull(manual.copy(reviewKey = 0).removeKey())
        assertNull(manual.copy(reviewKey = 1).removeKey())
        val withMiddle = assertNotNull(manual.insertKey(31))
        assertEquals(1, withMiddle.reviewKey)
        assertEquals(manual.keyframes.last().copy(frame = 31), withMiddle.keyframes[1])
        assertEquals(manual.keyframes, assertNotNull(withMiddle.removeKey()).keyframes)
        var current = withMiddle
        repeat(3) { current = assertNotNull(current.insertKey(31)) }
        assertEquals(6, current.keyframes.size)
        assertTrue(current.keyframes.zipWithNext().all { (left, right) -> left.frame < right.frame })
        assertNull(current.insertKey(1))
        val shortest = assertNotNull(original.withEditableKeys(2).insertKey(1))
        assertNull(shortest.insertKey(1))
    }

    @Test fun rotationUsesSavedDegreesAndRejectsAnimatedOrOutOfRangeTargets() {
        val context = grade()
        fun rotate(delta: Int, target: CraftClip = clip): List<CraftVideoGradeEdit>? {
            val keys = listOf(CraftVideoGradeKeyframe(0), CraftVideoGradeKeyframe(59, rotation = delta))
            return craftVideoGradePlan(context, "7", listOf(target), frame * 33, CraftVideoGradeDraft("9", keyframes = keys))
        }
        val edits = assertNotNull(rotate(169))
        assertEquals(listOf(10.5, 179.5), edits.map { it.parameters.getValue("value").jsonPrimitive.double })
        assertTrue(edits.all { it.parameters.getValue("param").jsonPrimitive.content == "rotation" })
        assertNull(rotate(170))
        assertNull(rotate(-181))
        assertNull(rotate(1, clip.copy(rotationSnapshot = CraftVideoRotationSnapshot(10.5f, true))))
        assertNull(rotate(1, clip.copy(rotationSnapshot = CraftVideoRotationSnapshot(1f, false))))
    }
}
