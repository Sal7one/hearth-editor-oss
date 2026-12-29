package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopCards
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.workshop.WorkshopUiState
import dev.hearth.feature.workshop.isPairedOffer

internal const val WORKSHOP_TICKS_PER_SECOND = 254_016_000_000.0

/** A recorded proposal can be reopened in chat. Only the current, clean document may act on it. */
internal fun CraftWorkspaceState.allowsHandoff(card: WorkshopCard, target: String): Boolean =
    when (card) {
        is WorkshopCard.Export -> card.target == target
        is WorkshopCard.Playback -> card.target == target
        else -> false
    } && allowsReviewedHandoff(card)

/**
 * Recheck the new duration, export state and media kind after the approved edit succeeds.
 * Its revision will have changed. Only the success callback may carry the validated action
 * across that change, never a restored transcript or a provider-supplied destination.
 */
internal fun CraftWorkspaceState.allowsReviewedHandoff(card: WorkshopCard): Boolean {
    if (busy || previewBusy || playing || draftCount != 0 || exportActive || exportSaving ||
        !WorkshopCards.accepts(card, photo)) return false
    if (!photo && (duration <= 0 || !timelineSeekReady)) return false
    return when (card) {
        is WorkshopCard.Export -> !exportRetryAvailable
        is WorkshopCard.Playback -> card.seconds < duration / WORKSHOP_TICKS_PER_SECOND
        else -> false
    }
}

internal fun List<WorkshopCard>.initialOffer(): WorkshopCard? {
    if (size != 1 && !isPairedOffer()) return null
    return when (val first = first()) {
        is WorkshopCard.Native, is WorkshopCard.TimelineOp,
        is WorkshopCard.Playback, is WorkshopCard.Export -> first
        is WorkshopCard.Workflow -> first.takeIf { it.recipe != null }
        else -> null
    }
}

/** A paired workflow stays at index zero even though older transcripts store workflows separately. */
internal fun WorkshopMessage.withOffers(offers: List<WorkshopCard>): WorkshopMessage =
    if (offers.isPairedOffer()) copy(cards = offers.toList(), workflows = emptyList())
    else copy(
        cards = offers.filterNot { it is WorkshopCard.Workflow },
        workflows = offers.filterIsInstance<WorkshopCard.Workflow>(),
    )

internal fun WorkshopUiState.offeredCard(message: Long, index: Int): WorkshopCard? {
    val cards = messages.singleOrNull { it.id == message }?.interactiveCards ?: return null
    // The second action belongs to this approval. Never run it alone against the unedited project.
    if (cards.isPairedOffer() && (index != 0 || pairedMessageId != message || messages.last().id != message))
        return null
    return cards.getOrNull(index)
}

internal fun WorkshopUiState.pairedHandoff(message: Long, index: Int): WorkshopCard? {
    if (index != 0 || message != pairedMessageId || cloudWorking || loading) return null
    val latest = messages.lastOrNull()?.takeIf { it.id == message && it.applied == null } ?: return null
    return latest.interactiveCards.takeIf { it.isPairedOffer() }?.last()
}

internal fun WorkshopUiState.liveHandoff(): WorkshopCard? {
    val handoff = pairedHandoff(liveReviewId ?: return null, liveCardIndex ?: return null) ?: return null
    val edit = messages.last().interactiveCards.first()
    if (edit is WorkshopCard.TimelineOp || (edit is WorkshopCard.Workflow && edit.recipe != liveRecipe)) return null
    return handoff
}

/** Match the exact live preview before taking an action into the one successful apply callback. */
internal fun WorkshopUiState.reviewHandoff(workspace: CraftWorkspaceState, target: String): WorkshopCard? {
    if (projectId != workspace.projectId) return null
    val handoff = liveHandoff() ?: return null
    val edit = messages.last().interactiveCards.first()
    if (!WorkshopCards.accepts(edit, workspace.photo)) return null
    return handoff.takeIf { workspace.allowsHandoff(it, target) }
}

/** Copy edits have their own review dialog and bind to the same selection as their follow-up. */
internal fun WorkshopUiState.copyHandoff(
    message: Long,
    index: Int,
    workspace: CraftWorkspaceState,
    target: String,
): WorkshopCard? {
    if (projectId != workspace.projectId || liveReviewId != null) return null
    val handoff = pairedHandoff(message, index) ?: return null
    val edit = messages.last().interactiveCards.first() as? WorkshopCard.TimelineOp ?: return null
    if (edit.target != target || !WorkshopCards.accepts(edit, workspace.photo)) return null
    return handoff.takeIf { workspace.allowsHandoff(it, target) }
}
