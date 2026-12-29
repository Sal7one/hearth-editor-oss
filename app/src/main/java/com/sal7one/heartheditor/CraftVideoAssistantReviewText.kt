package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftVideoAgentReview
import dev.hearth.core.automation.CraftVideoAgentSpan

private const val FILMCRAFT_TICKS_PER_SECOND = 254_016_000_000L

internal fun videoAssistantFrameTime(ticks: Long): String {
    val seconds = ticks / FILMCRAFT_TICKS_PER_SECOND
    val millis = (ticks % FILMCRAFT_TICKS_PER_SECOND) * 1000 / FILMCRAFT_TICKS_PER_SECOND
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}.${millis.toString().padStart(3, '0')}"
}

/** Display is truncated to milliseconds; exact native ticks remain visible for precise review. */
internal fun videoAssistantTimelineReview(review: CraftVideoAgentReview): String {
    fun time(ticks: Long): String {
        require(ticks >= 0)
        val seconds = ticks / FILMCRAFT_TICKS_PER_SECOND
        val millis = (ticks % FILMCRAFT_TICKS_PER_SECOND) * 1000 / FILMCRAFT_TICKS_PER_SECOND
        return "$seconds.${millis.toString().padStart(3, '0')} s ($ticks ticks)"
    }
    fun span(value: CraftVideoAgentSpan): String =
        "start ${time(value.start)}, duration ${time(value.duration)}"
    return buildString {
        append("Current: ").append(span(review.before))
        review.proposed.forEachIndexed { index, proposed ->
            append("\nProposed ").append(index + 1).append(": ").append(span(proposed))
        }
    }
}
