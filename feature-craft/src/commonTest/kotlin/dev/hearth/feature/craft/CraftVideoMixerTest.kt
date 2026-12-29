package dev.hearth.feature.craft

import kotlinx.serialization.json.JsonObject
import kotlin.test.*

class CraftVideoMixerTest {
    private fun clip(id: Int, lane: String, start: Long, selected: Boolean = false) =
        CraftClip(id.toString(), "clip", lane, start, 10, selected, enabled = true, trackLocked = false, trackEnabled = true)

    private val state = CraftWorkspaceState(
        photo = false, revision = "3", time = 10, duration = 100, timelineSeekReady = true,
        clips = listOf(clip(1, "V1", 0, true), clip(4, "A10", 50), clip(2, "A1", 0), clip(3, "A1", 10), clip(5, "A2", 15)),
    )

    @Test fun oneChoicePerLaneUsesRightSideOfCutAndNumericTrackOrder() {
        val targets = mixerTargets(state)
        assertEquals(listOf("3", "5", "4"), targets.map { it.clip.id })
        assertEquals(listOf(true, false, false), targets.map { it.atPlayhead })
        assertFalse(targets.any { it.linked })
    }

    @Test fun currentPictureLinkBeatsPlayheadButStaleLinkIsIgnored() {
        val link = CraftClipUnlinkContext("3", "1", 15, listOf(
            CraftClipLinkMember("1", "camera", "V1", JsonObject(emptyMap())),
            CraftClipLinkMember("2", "sound", "A1", JsonObject(emptyMap())),
        ))
        val linked = state.copy(clipUnlinkContext = link)
        val target = mixerTargets(linked).first()
        assertEquals("2", target.clip.id)
        assertTrue(target.linked)
        assertFalse(target.atPlayhead)
        assertEquals("3", mixerTargets(linked.copy(revision = "4")).first().clip.id)
    }

    @Test fun invalidAudioCannotBecomeAnEditTarget() {
        val bad = listOf(clip(3, "A1", -1), clip(4, "A2", Long.MAX_VALUE), clip(5, "A0", 0))
        assertTrue(mixerTargets(state.copy(clips = bad)).isEmpty())
    }

    @Test fun movingPlayheadCannotAbandonAnAuditionOrDraft() {
        assertTrue(state.canSwitchMixerTarget())
        for (blocked in listOf(state.copy(gainAuditionActive = true), state.copy(draftCount = 1),
            state.copy(previewBusy = true), state.copy(playing = true), state.copy(stagedTools = setOf(CRAFT_CLIP_GAIN_COMMAND)))) {
            assertFalse(blocked.canSwitchMixerTarget())
        }
    }

    @Test fun navigationStaysInLaneAndDetectsSharedCutsInTimelineOrder() {
        val selected = clip(2, "A1", 10, true)
        val current = state.copy(clips = listOf(
            clip(3, "A1", 25), selected, clip(1, "A1", 0), clip(4, "A2", 20),
        ))
        val neighbors = assertNotNull(current.mixerNeighbors())
        assertEquals("1", neighbors.previous?.id)
        assertEquals("3", neighbors.next?.id)
        assertTrue(neighbors.sharedCut)
        val gap = current.copy(clips = current.clips.take(2)).mixerNeighbors()
        assertFalse(assertNotNull(gap).sharedCut)
        assertNull(current.copy(clips = listOf(selected, clip(1, "A1", 8))).mixerNeighbors())
        assertNull(current.copy(clips = listOf(selected, clip(1, "A1", 0).copy(enabled = false))).mixerNeighbors())
        assertNull(current.copy(clips = current.clips + selected).mixerNeighbors())
    }
}
