package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.craft.craftAgentContextJson
import dev.hearth.feature.craft.craftAgentContextSnapshot
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkshopDeliveryTest {
    private val video = CraftWorkspaceState(photo = false, duration = 3 * WORKSHOP_TICKS_PER_SECOND.toLong())
    private val target = "session-revision-selection"

    private fun offer(text: String, state: CraftWorkspaceState): WorkshopCard = checkNotNull(
        WorkshopShortcut.offer(text, state.photo, buildJsonObject {
            putJsonObject("_tools") { put("handoffTarget", target) }
            put("nativeReady", true)
            put("pendingReview", false)
            put("durationSeconds", state.duration / WORKSHOP_TICKS_PER_SECOND)
            craftAgentContextJson(craftAgentContextSnapshot(state)).forEach { (k, v) -> put(k, v) }
        })
    )

    @Test fun actualContextAndCardsRejectStaleOrUnsafeDelivery() {
        val card = offer("/export 1080p", video) as WorkshopCard.Export
        assertEquals("full_hd", card.format)
        assertTrue(video.allowsHandoff(card, target))
        assertFalse(video.allowsHandoff(card, "reopened"))
        for (blocked in listOf(video.copy(playing = true), video.copy(busy = true), video.copy(previewBusy = true),
            video.copy(draftCount = 1), video.copy(exportRetryAvailable = true), video.copy(exportActive = true),
            video.copy(exportSaving = true), video.copy(timelineSeekReady = false), video.copy(photo = true))) {
            assertFalse(blocked.allowsHandoff(card, target))
        }
    }

    @Test fun playbackRespectsExclusiveEndAndSessionBinding() {
        val card = offer("/play 00:02.5", video) as WorkshopCard.Playback
        assertTrue(card.play)
        assertTrue(video.allowsHandoff(card, target))
        assertFalse(video.allowsHandoff(card.copy(seconds = 3.0), target))
        assertFalse(video.allowsHandoff(card.copy(seconds = Double.NaN), target))
        assertFalse(video.allowsHandoff(card, "another-session"))
    }

    @Test fun photoExportDoesNotRequireTimeline() {
        val photo = CraftWorkspaceState(photo = true)
        val card = offer("/export psd", photo) as WorkshopCard.Export
        assertTrue(photo.allowsHandoff(card, target))
        assertFalse(video.allowsHandoff(card, target))
        assertFalse(photo.allowsHandoff(card.copy(format = "not-a-format"), target))
    }
}
