package dev.hearth.feature.video

/** Advisory field feedback only. The Android trim pipeline still validates before rendering. */
internal enum class VideoTrimInputIssue {
    FORMAT,
    START_AT_SOURCE_END,
    END_BEFORE_START,
    END_AFTER_SOURCE,
}

internal data class VideoTrimInputIssues(
    val start: VideoTrimInputIssue? = null,
    val end: VideoTrimInputIssue? = null,
)

internal fun videoTrimInputIssues(
    startText: String,
    endText: String,
    sourceDurationUs: Long,
): VideoTrimInputIssues {
    val start = parseTrimSecondsForFeedback(startText)
    val end = parseTrimSecondsForFeedback(endText)
    return VideoTrimInputIssues(
        start =
            when {
                start == null -> VideoTrimInputIssue.FORMAT
                start >= sourceDurationUs -> VideoTrimInputIssue.START_AT_SOURCE_END
                else -> null
            },
        end =
            when {
                end == null -> VideoTrimInputIssue.FORMAT
                end > sourceDurationUs -> VideoTrimInputIssue.END_AFTER_SOURCE
                start != null && end <= start -> VideoTrimInputIssue.END_BEFORE_START
                else -> null
            },
    )
}

/** Matches the pipeline's ASCII decimal/microsecond bounds without Float rounding. */
private fun parseTrimSecondsForFeedback(input: String): Long? {
    val text = input.trim()
    if (text.length > 24 || !Regex("[0-9]+(?:\\.[0-9]{1,6})?").matches(text)) return null
    val parts = text.split('.', limit = 2)
    val seconds = parts[0].toLongOrNull() ?: return null
    val fraction = parts.getOrNull(1)?.padEnd(6, '0')?.toLongOrNull() ?: 0L
    val maxSeconds = Long.MAX_VALUE / 1_000_000L
    if (seconds > maxSeconds || seconds == maxSeconds && fraction > Long.MAX_VALUE % 1_000_000L)
        return null
    return seconds * 1_000_000L + fraction
}
