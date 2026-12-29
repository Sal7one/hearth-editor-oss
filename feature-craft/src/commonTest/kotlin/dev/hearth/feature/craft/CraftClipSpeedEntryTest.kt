package dev.hearth.feature.craft

import kotlin.test.*

class CraftClipSpeedEntryTest {
    private val frame = 8_467_200_000L
    private val base = CraftVideoSpeedImpactSnapshot("5", "1", frame * 20, frame * 90,
        frame * 90, frame, Long.MAX_VALUE / 4)

    @Test fun frameEntryAvoidsExtraFramesWhenNativePercentRoundsDown() {
        assertEquals(23L..360L, base.frameBounds())
        for (frames in 23L..360L) {
            val percent = assertNotNull(base.speedForFrames("5", frames), "frames=$frames")
            val impact = assertNotNull(craftVideoSpeedImpact(base, "5", percent, false))
            assertFalse(impact.clippedByNext)
            assertEquals(frames, impact.frameCount(frame))
        }
        assertEquals(200f, base.entryRate("5", SpeedEntry.FRAMES, "45"))
        assertEquals(25f, base.speedForFrames("5", 360))
    }

    @Test fun fitsToFirstCutAcrossBothLanesWithoutDroppingSourceFrames() {
        val next = base.start + frame * 120
        val audio = CraftVideoSpeedPair(2L, "A1", next, 3, 0L, 1.0, false)
        for (s in listOf(
            base.copy(pair = audio),
            base.copy(nextStart = next, pair = audio.copy(nextStart = Long.MAX_VALUE / 4)),
            base.copy(nextStart = next, pair = audio),
            base.copy(nextStart = next),
        )) {
            assertEquals(23L..120L, s.frameBounds())
            assertEquals(120L, s.nextCutFrames("5"))
            assertEquals(75f, s.speedForFrames("5", 120))
            assertNull(s.speedForFrames("5", 121))
            assertNull(s.entryRate("5", SpeedEntry.PERCENT, "50"))
        }
        assertNull(base.nextCutFrames("5"))
        assertNull(base.copy(nextStart = next + 1).nextCutFrames("5"))
        assertNull(base.copy(nextStart = next).nextCutFrames("old"))
    }

    @Test fun localizedEntryRejectsWrongUnitsAndUnsafeRates() {
        assertEquals(135.25f, base.entryRate("5", SpeedEntry.PERCENT, "١٣٥٫٢٥"))
        assertEquals(125.5f, base.entryRate("5", SpeedEntry.PERCENT, "125,5"))
        assertEquals(200f, base.entryRate("5", SpeedEntry.FRAMES, "۴۵"))
        assertEquals("125.5", speedEntryLabel(125.5f))
        assertEquals("100", speedEntryLabel(100f))
        for (bad in listOf("", "25px", "∞", "100.001", "1e2", "-25", "24.99", "400.01", "100..5"))
            assertNull(base.entryRate("5", SpeedEntry.PERCENT, bad), bad)
        for (bad in listOf("", "22", "361", "45ms", "45.5", "0", "1e2", "99999999999999999"))
            assertNull(base.entryRate("5", SpeedEntry.FRAMES, bad), bad)
    }

    @Test fun staleAndOverflowingFittingsAreRejected() {
        assertNull(base.copy(minDuration = 0).frameBounds())
        assertNull(base.copy(sourceLength = Long.MAX_VALUE).frameBounds())
        assertNull(base.speedForFrames("4", 90))
        assertNull(base.speedForFrames("5", Long.MAX_VALUE))
        assertNull(base.copy(minDuration = 0).speedForFrames("5", 90))
        assertNull(base.copy(start = Long.MAX_VALUE).nextCutFrames("5"))
        assertNull(base.copy(sourceLength = Long.MAX_VALUE).speedForFrames("5", 20))
    }

    @Test fun durationEntryReusesLinkedReviewAndKeepsReverse() {
        val s = base.copy(pair = CraftVideoSpeedPair(2L, "A1", Long.MAX_VALUE / 4, 3L, 0L, 1.0, true))
        val clip = CraftClip("1", "clip", "V1", s.start, s.duration, selected = true, speed = 1.0, reverse = true,
            enabled = true, trackEnabled = true, trackLocked = false)
        val audio = clip.copy(id = "2", track = "A1", selected = false)
        val draft = assertNotNull(craftClipSpeedDraft("1", clip.speed, clip.reverse, null, s.audioPartnerId))
        val parameters = draft.parameters(assertNotNull(s.entryRate("5", SpeedEntry.FRAMES, "45")))
        val review = assertNotNull(craftVideoSpeedReview(s, "5", listOf(clip, audio), s.start + frame * 80, parameters))
        assertEquals(s.start + frame * 44, review.reviewTime)
        assertEquals(2L, review.draft.audioPartnerId)
        assertTrue(review.draft.reverse)
        assertFalse(review.draft.ripple)
        assertNull(craftVideoSpeedReview(s, "5", listOf(clip), s.start, parameters))
    }
}
