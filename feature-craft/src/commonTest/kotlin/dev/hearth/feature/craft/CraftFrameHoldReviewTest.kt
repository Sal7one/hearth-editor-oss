package dev.hearth.feature.craft

import kotlin.test.*

class CraftFrameHoldReviewTest {
    private val hold = CraftFrameHoldDraft.Hold(7, 120)
    private val remove = CraftFrameHoldDraft.Remove(7)

    @Test
    fun holdChoosesNextFrameThenPreviousAtTheClipEnd() {
        assertEquals(130L, craftFrameHoldReviewTime(100, 40, 120, 10, hold))
        assertEquals(120L, craftFrameHoldReviewTime(100, 40, 130, 10, hold))
        assertEquals(110L, craftFrameHoldReviewTime(100, 40, 100, 10, hold))
        assertNull(craftFrameHoldReviewTime(100, 10, 100, 10, hold))
    }

    @Test
    fun removalUsesCurrentFrameWithoutRequiringAFrameRate() {
        assertEquals(100L, craftFrameHoldReviewTime(100, 10, 100, null, remove))
        assertEquals(109L, craftFrameHoldReviewTime(100, 10, 109, 0, remove))
        assertNull(craftFrameHoldReviewTime(100, 10, 110, null, remove))
    }

    @Test
    fun invalidOrOverflowingClipAndMissingFrameRateFailClosed() {
        assertNull(craftFrameHoldReviewTime(-1, 10, 0, 1, hold))
        assertNull(craftFrameHoldReviewTime(100, 0, 100, 1, hold))
        assertNull(craftFrameHoldReviewTime(Long.MAX_VALUE - 5, 6, Long.MAX_VALUE - 4, 1, hold))
        assertNull(craftFrameHoldReviewTime(100, 40, 99, 10, hold))
        assertNull(craftFrameHoldReviewTime(100, 40, 140, 10, hold))
        assertNull(craftFrameHoldReviewTime(100, 40, 120, null, hold))
        assertNull(craftFrameHoldReviewTime(100, 40, 120, 0, hold))
        assertNull(craftFrameHoldReviewTime(100, 40, 120, -1, hold))
        assertEquals(Long.MAX_VALUE - 4,
            craftFrameHoldReviewTime(Long.MAX_VALUE - 10, 10, Long.MAX_VALUE - 5, 1, hold))
    }
}
