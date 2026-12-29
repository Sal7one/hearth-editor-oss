package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopAuthor
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopNativeChoice
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.workshop.WorkshopUiState
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class WorkshopFollowThroughTest {
    private val target = "session-revision-selection"
    private val video = CraftWorkspaceState(
        projectId = "project", photo = false, duration = 3 * WORKSHOP_TICKS_PER_SECOND.toLong(),
    )
    private val look = WorkshopCard.Native(
        "Teal and orange", false, "menu-receipt", listOf(WorkshopNativeChoice("look", "Teal and orange")),
    )
    private val curve = WorkshopCard.TimelineOp("Pulse", target, "retime", "pulse", 75)
    private val play = WorkshopCard.Playback("Review from two seconds", target, 2.0, true)
    private val export = WorkshopCard.Export("Open 1080p settings", target, false, "full_hd")
    private val answer = WorkshopMessage(5L, WorkshopAuthor.DEEPSEEK, "")

    private fun preview(edit: WorkshopCard, handoff: WorkshopCard) =
        WorkshopUiState(
            projectId = video.projectId,
            messages = listOf(answer.withOffers(listOf(edit, handoff))),
            pairedMessageId = answer.id,
            liveReviewId = answer.id,
            liveCardIndex = 0,
            liveRecipe = (edit as? WorkshopCard.Workflow)?.recipe,
        )

    @Test fun freshOffersStartOnlyTheFirstApprovedControl() {
        assertEquals(look, listOf(look, play).initialOffer())
        assertEquals(curve, listOf(curve, export).initialOffer())
        assertEquals(curve, listOf(curve).initialOffer())
        assertEquals(play, listOf(play).initialOffer())
        assertEquals(export, listOf(export).initialOffer())
        assertNull(listOf(play, look).initialOffer())
        assertNull(listOf(look, curve).initialOffer())
        assertNull(listOf(look, play, export).initialOffer())
        assertNull(listOf(WorkshopCard.Workflow("Choose", false), export).initialOffer())
    }

    @Test fun pairedActionCannotRunBeforeApplyOrFromOldMessages() {
        val live = preview(look, play)
        assertEquals(look, live.offeredCard(answer.id, 0))
        assertNull(live.offeredCard(answer.id, 1))
        assertEquals(play, live.reviewHandoff(video, target))
        val next = live.copy(messages = live.messages + WorkshopMessage(6L, WorkshopAuthor.HEARTH, "Applied"))
        assertNull(next.offeredCard(answer.id, 0))
        assertNull(next.reviewHandoff(video, target))
        val reopened = live.copy(pairedMessageId = null)
        assertNull(reopened.offeredCard(answer.id, 0))
        assertNull(reopened.offeredCard(answer.id, 1))
        assertNull(reopened.reviewHandoff(video, target))
        val standalone = reopened.copy(messages = listOf(answer.withOffers(listOf(play))))
        assertEquals(play, standalone.offeredCard(answer.id, 0))
    }

    @Test fun nativeReviewRequiresMatchingProjectSessionAndPreview() {
        val live = preview(look, export)
        assertEquals(export, live.reviewHandoff(video, target))
        assertNull(live.reviewHandoff(video, "session-changed"))
        assertNull(live.reviewHandoff(video.copy(projectId = "other"), target))
        assertNull(live.reviewHandoff(video.copy(exportRetryAvailable = true), target))
        assertNull(live.copy(liveReviewId = 4L).reviewHandoff(video, target))
        assertNull(live.copy(liveCardIndex = 1).reviewHandoff(video, target))
        assertNull(live.copy(cloudWorking = true).reviewHandoff(video, target))
        assertNull(live.copy(loading = true).reviewHandoff(video, target))
        assertNull(live.copyHandoff(answer.id, 0, video, target))
    }

    @Test fun timelineCopyRequiresFreshSelectionAndSeparateApproval() {
        val live = preview(curve, play).copy(liveReviewId = null, liveCardIndex = null)
        assertEquals(play, live.copyHandoff(answer.id, 0, video, target))
        assertNull(live.copyHandoff(answer.id, 1, video, target))
        assertNull(live.copyHandoff(answer.id, 0, video, "reopened"))
        assertNull(live.copyHandoff(answer.id, 0, video.copy(draftCount = 1), target))
        assertNull(live.copy(pairedMessageId = null).copyHandoff(answer.id, 0, video, target))
        val changedEdit = live.copy(messages = listOf(answer.withOffers(listOf(curve.copy(target = "old"), play))))
        assertNull(changedEdit.copyHandoff(answer.id, 0, video, target))
        assertNull(preview(curve, play).reviewHandoff(video, target))
    }

    @Test fun savedWorkflowKeepsCardOrderAndModifiedRecipeDoesNotInheritDelivery() {
        val edit = WorkshopCard.Workflow("Enhance", true, CraftStarterTemplate.AUTO_ENHANCE.recipe)
        val deliver = WorkshopCard.Export("Prepare PNG", target, true, "png")
        val state = preview(edit, deliver)
        val saved = Json.encodeToString(WorkshopMessage.serializer(), state.messages.single())
        val restored = Json.decodeFromString(WorkshopMessage.serializer(), saved)
        assertEquals(listOf(edit, deliver), restored.interactiveCards)
        assertEquals(listOf(edit), answer.withOffers(listOf(edit)).workflows)
        val photo = video.copy(photo = true, duration = 0L)
        assertEquals(deliver, state.reviewHandoff(photo, target))
        val changed = state.copy(liveRecipe = CraftStarterTemplate.REMOVE_BACKGROUND.recipe)
        assertNull(changed.liveHandoff())
        assertNull(changed.reviewHandoff(photo, target))
    }

    @Test fun acceptedCopyKeepsOnlyItsOwnRequestAndANonInteractiveReceipt() {
        val provider = WorkshopProvider.DEEPSEEK
        val request = WorkshopMessage(4L, WorkshopAuthor.USER, "Speed up in the middle", provider, modelName = "private")
        val reply = answer.copy(text = "private", provider = provider, modelName = "private")
            .withOffers(listOf(curve.copy(title = "private"), export))
        val history = listOf(request.copy(id = 1, text = "private"), request, reply)
        val saved = checkNotNull(history.editedCopyHistory(answer.id, 123L))
        assertEquals(listOf(1L, 2L), saved.map { it.id })
        assertEquals(request.text, saved.first().text)
        assertTrue(saved.all { it.provider == provider && it.modelName == null && it.interactiveCards.isEmpty() })
        assertEquals(WorkshopAuthor.HEARTH, saved.last().author)
        assertEquals("Continuous speed ramp · 75%", saved.last().applied?.steps?.single()?.label)
        assertNull(saved.last().applied?.cardMessageId)
        assertFalse(saved.toString().contains("private"))
        assertFalse(saved.toString().contains(target))
        assertNull(listOf(request.copy(provider = WorkshopProvider.OPENROUTER), reply).editedCopyHistory(answer.id, 123L))
        assertNull(listOf(request, reply.withOffers(listOf(look))).editedCopyHistory(answer.id, 123L))
        assertNull(listOf(reply).editedCopyHistory(answer.id, 123L))
    }

    @Test fun offlineCopyNeverEntersProviderHistory() {
        val request = WorkshopMessage(4L, WorkshopAuthor.USER, "Move effect 2 to 1", WorkshopProvider.LOCAL)
        val reorder = WorkshopCard.TimelineOp("Move", target, "reorder", from = 1, to = 0,
            fromEffect = "rgb_split", toEffect = "edge_glow")
        val reply = answer.copy(author = WorkshopAuthor.HEARTH, cards = listOf(reorder))
        val history = checkNotNull(listOf(request, reply).editedCopyHistory(answer.id, 123L))
        assertTrue(history.all { it.provider == WorkshopProvider.LOCAL })
        assertEquals("Reordered effects", history.last().applied?.steps?.single()?.label)
        assertFalse(history.toString().contains("rgb_split"))
    }

    @Test fun approvedHandoffRechecksOutputConditionsAfterTheEdit() {
        val updated = video.copy(revision = "updated")
        assertTrue(updated.allowsReviewedHandoff(play))
        assertFalse(updated.copy(duration = 2 * WORKSHOP_TICKS_PER_SECOND.toLong()).allowsReviewedHandoff(play))
        assertFalse(updated.copy(playing = true).allowsReviewedHandoff(play))
        assertFalse(updated.copy(previewBusy = true).allowsReviewedHandoff(play))
        assertFalse(updated.copy(exportActive = true).allowsReviewedHandoff(export))
        assertFalse(updated.copy(exportSaving = true).allowsReviewedHandoff(export))
        assertFalse(updated.copy(exportRetryAvailable = true).allowsReviewedHandoff(export))
        assertFalse(updated.allowsReviewedHandoff(export.copy(format = "unknown")))
        assertFalse(updated.allowsReviewedHandoff(look))
    }
}
