package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftVideoAgentReview
import dev.hearth.core.automation.CraftVideoAgentSpan
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftVideoAssistantReviewTextTest {
    @Test fun displaysBothProposedSegmentsUsingFilmCraftTicks() {
        val second = 254_016_000_000L
        val text = videoAssistantTimelineReview(CraftVideoAgentReview(
            "video.split.playhead", CraftVideoAgentSpan(0, 4 * second),
            listOf(CraftVideoAgentSpan(0, 2 * second), CraftVideoAgentSpan(2 * second, 2 * second)),
        ))
        assertTrue(text.contains("duration 4.000 s"))
        assertTrue(text.contains("Proposed 2: start 2.000 s"))
        assertTrue(text.contains("508032000000 ticks"))
    }
}
