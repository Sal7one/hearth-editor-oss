package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CraftTimelineGeometryTest {
    @Test
    fun committedClipControlsAreDisabledForDraftsPlaybackAndBusyWork() {
        assertTrue(craftTimelineCanEdit(busy = false, playing = false, draftCount = 0))
        assertFalse(craftTimelineCanEdit(busy = false, playing = false, draftCount = 1))
        assertFalse(craftTimelineCanEdit(busy = true, playing = false, draftCount = 0))
        assertFalse(craftTimelineCanEdit(busy = false, playing = true, draftCount = 0))
    }

    @Test
    fun scrubCanInterruptCommittedPlaybackAndNeverBusyWork() {
        assertTrue(craftTimelineCanSeek(busy = false, playing = true, draftCount = 0))
        assertFalse(craftTimelineCanSeek(busy = true, playing = true, draftCount = 0))
        assertFalse(craftTimelineCanSeek(busy = true, playing = false, draftCount = 0))
        assertTrue(craftTimelineCanSeek(busy = false, playing = false, draftCount = 1))
        assertFalse(craftTimelineCanSeek(busy = false, playing = true, draftCount = 1))
    }

    @Test
    fun splitRequiresSettledPlayheadStrictlyInsideTheSelectedClip() {
        assertTrue(craftTimelineCanSplit(true, false, true, 100, 50, 125))
        assertFalse(craftTimelineCanSplit(true, true, true, 100, 50, 125))
        assertFalse(craftTimelineCanSplit(true, false, false, 100, 50, 125))
        assertFalse(craftTimelineCanSplit(false, false, true, 100, 50, 125))
        assertFalse(craftTimelineCanSplit(true, false, true, 100, 50, 100))
        assertFalse(craftTimelineCanSplit(true, false, true, 100, 50, 150))
        assertFalse(craftTimelineCanSplit(true, false, true, 100, 0, 101))
        assertTrue(
            craftTimelineCanSplit(true, false, true, Long.MAX_VALUE - 10, 100, Long.MAX_VALUE - 1)
        )
    }

    @Test
    fun clipPositionsReflectActualDurationWithoutOverlappingItsNeighbor() {
        assertEquals(CraftTimelineInterval(0.0, 0.01), craftTimelineInterval(0, 1, 100))
        assertEquals(CraftTimelineInterval(0.01, 0.5), craftTimelineInterval(1, 49, 100))
    }

    @Test
    fun clipsAreClippedToTheVisibleSequence() {
        assertEquals(CraftTimelineInterval(0.0, 0.1), craftTimelineInterval(-10, 20, 100))
        assertEquals(CraftTimelineInterval(0.9, 1.0), craftTimelineInterval(90, 20, 100))
        assertNull(craftTimelineInterval(-20, 10, 100))
        assertNull(craftTimelineInterval(100, 1, 100))
        assertNull(craftTimelineInterval(1, 0, 100))
        assertNull(craftTimelineInterval(1, 1, 0))
    }

    @Test
    fun overflowAtTheEndOfAnIntervalDoesNotWrap() {
        assertEquals(
            CraftTimelineInterval(0.9, 1.0),
            craftTimelineInterval(90, Long.MAX_VALUE, 100),
        )
    }
}
