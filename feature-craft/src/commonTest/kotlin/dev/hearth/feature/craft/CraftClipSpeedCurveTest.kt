package dev.hearth.feature.craft

import kotlin.test.*

class CraftClipSpeedCurveTest {
    private val frame = 8_467_200_000L

    private fun state(
        duration: Long = frame * 90,
        sourceDuration: Long = duration,
        type: String = "Movie",
        paired: Boolean = false,
    ): CraftWorkspaceState {
        val link = if (paired) 7L else null
        val video = CraftClip("100", "clip", "V1", 0, duration, selected = true, speed = 1.0, reverse = false,
            enabled = true, trackLocked = false, trackEnabled = true, linkId = link)
        val audio = video.copy(id = "101", track = "A1", selected = false)
        fun track(id: String) = """{"enabled":true,"locked":false,"transitions":[],"items":[
            {"clip":$id,"item":5,"link":$link,"start":0,"duration":$duration,"sourceIn":0,"sourceOut":$duration,
            "frameHold":false,"speed":1.0,"reverse":false,"enabled":true}]}"""
        val raw = """{
            "revision":4,"activeSequence":23,
            "root":{"children":[{"children":[{"item":5,"type":"$type","duration":$sourceDuration}]}]},
            "sequence":{"id":23,"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[100],"transitionSelection":[],"gapSelection":null,
            "video":[${track(video.id)}],"audio":[${if (paired) track(audio.id) else ""}]}
        }"""
        return CraftWorkspaceState(photo = false, revision = "4", activeVideoSequenceId = "23",
            clips = if (paired) listOf(video, audio) else listOf(video),
            videoSpeedImpact = assertNotNull(craftVideoSpeedImpactSnapshot(raw, video.id)))
    }

    @Test fun graphLabelsMatchTheNativeCurveAndPercentBounds() {
        val rates = CraftSpeedCurve.entries.associate { it.id to it.speeds(75) }
        assertEquals(mapOf(
            "slow_fast" to listOf(25, 175), "fast_slow" to listOf(175, 25),
            "pulse" to listOf(25, 175, 25), "dip" to listOf(175, 25, 175),
        ), rates)
        assertEquals(listOf(5, 195), CraftSpeedCurve.RISE.speeds(95))
        assertEquals(listOf(101, 99), CraftSpeedCurve.FALL.speeds(1))
        assertFailsWith<IllegalArgumentException> { CraftSpeedCurve.RISE.speeds(0) }
        assertFailsWith<IllegalArgumentException> { CraftSpeedCurve.DIP.speeds(96) }
    }

    @Test fun rangeUsesSequenceFramesAndAllowsFilmCraftPlacementRounding() {
        assertFalse(state(frame * 2).curveEligible())
        assertTrue(state(frame * 2 + frame / 2).curveEligible())
        assertTrue(state(frame * 3600).curveEligible())
        assertFalse(state(frame * 3600 + 1).curveEligible())
        assertTrue(state(frame * 90, sourceDuration = frame * 90 - frame / 2).curveEligible())
        assertFalse(state(frame * 90, sourceDuration = frame * 90 - frame / 2 - 1).curveEligible())
    }

    @Test fun stillsNestsStaleSelectionAndNonNeutralSpeedAreIneligible() {
        val current = state()
        val clip = current.clips.single()
        assertTrue(current.curveEligible())
        assertFalse(state(type = "Image").curveEligible())
        assertFalse(state(type = "Sequence").curveEligible())
        assertFalse(current.copy(revision = "5").curveEligible())
        assertFalse(current.copy(clips = listOf(clip.copy(selected = false))).curveEligible())
        assertFalse(current.copy(clips = listOf(clip.copy(speed = 2.0))).curveEligible())
        assertFalse(current.copy(clips = listOf(clip.copy(reverse = true))).curveEligible())
        assertFalse(current.copy(clips = listOf(clip.copy(trackLocked = true))).curveEligible())
    }

    @Test fun reviewWaitsForAnIdleCommittedSequence() {
        val current = state()
        assertTrue(current.acceptsVideoEdit())
        assertFalse(current.copy(activeVideoSequenceId = null).acceptsVideoEdit())
        assertFalse(current.copy(playing = true).acceptsVideoEdit())
        assertFalse(current.copy(previewBusy = true).acceptsVideoEdit())
        assertFalse(current.copy(exportActive = true).acceptsVideoEdit())
        assertFalse(current.copy(exportSaving = true).acceptsVideoEdit())
        assertFalse(current.copy(gainAuditionActive = true).acceptsVideoEdit())
        assertFalse(current.copy(draftCount = 1).acceptsVideoEdit())
        assertFalse(current.copy(stagedTools = setOf(CRAFT_CLIP_SPEED_COMMAND)).acceptsVideoEdit())
    }

    @Test fun matchingAudioCanFollowTheRampButNeverLeaveAnUnmatchedPartner() {
        val linked = state(paired = true)
        val (video, audio) = linked.clips
        assertTrue(linked.curveEligible())
        assertFalse(linked.copy(clips = listOf(video)).curveEligible())
        assertFalse(linked.copy(clips = listOf(video, audio.copy(linkId = 8))).curveEligible())
        assertFalse(linked.copy(clips = listOf(video, audio.copy(start = frame))).curveEligible())
        assertFalse(linked.copy(clips = listOf(video, audio.copy(trackLocked = true))).curveEligible())
    }
}
