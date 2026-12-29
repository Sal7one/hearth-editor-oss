package dev.hearth.feature.video

import kotlin.test.Test
import kotlin.test.assertEquals

class VideoTrimInputFeedbackTest {
    private val durationUs = 3_000_000L

    @Test
    fun acceptsExactMicrosecondsAtSourceBoundary() {
        assertEquals(
            VideoTrimInputIssues(),
            videoTrimInputIssues(" 0.000001 ", "3.000000", durationUs),
        )
    }

    @Test
    fun identifiesEachFieldWithoutRounding() {
        assertEquals(
            VideoTrimInputIssues(start = VideoTrimInputIssue.FORMAT),
            videoTrimInputIssues("0.1234567", "2", durationUs),
        )
        assertEquals(
            VideoTrimInputIssues(end = VideoTrimInputIssue.END_BEFORE_START),
            videoTrimInputIssues("1.000001", "1", durationUs),
        )
        assertEquals(
            VideoTrimInputIssues(end = VideoTrimInputIssue.END_AFTER_SOURCE),
            videoTrimInputIssues("0", "3.000001", durationUs),
        )
    }

    @Test
    fun rejectsOverflowAndNonAsciiDigitsLikeTheRenderer() {
        assertEquals(
            VideoTrimInputIssue.FORMAT,
            videoTrimInputIssues("9223372036854.775808", "1", durationUs).start,
        )
        assertEquals(
            VideoTrimInputIssue.FORMAT,
            videoTrimInputIssues("٠", "1", durationUs).start,
        )
        assertEquals(
            VideoTrimInputIssue.START_AT_SOURCE_END,
            videoTrimInputIssues("3", "3", durationUs).start,
        )
    }
}
