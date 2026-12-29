package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopAppliedEdit
import dev.hearth.core.automation.WorkshopAppliedStep
import dev.hearth.core.automation.WorkshopAuthor
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopCards
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopProvider

/**
 * A newly approved copy starts a fresh conversation with the request that made it.
 * Rebuild both lines without previous project bindings, actionable cards or model output.
 */
internal fun List<WorkshopMessage>.editedCopyHistory(id: Long, now: Long): List<WorkshopMessage>? {
    val index = indexOfFirst { it.id == id }
    if (index < 1 || now < 0) return null
    val request = this[index - 1]
    val answer = this[index]
    if (request.author != WorkshopAuthor.USER || request.text.isBlank() ||
        request.interactiveCards.isNotEmpty() || request.applied != null || answer.applied != null) return null
    val provider = when (answer.author) {
        WorkshopAuthor.DEEPSEEK -> WorkshopProvider.DEEPSEEK
        WorkshopAuthor.OPENROUTER -> WorkshopProvider.OPENROUTER
        WorkshopAuthor.HEARTH -> WorkshopProvider.LOCAL
        else -> return null
    }
    if (request.provider != provider || (answer.provider ?: WorkshopProvider.LOCAL) != provider) return null
    val card = answer.interactiveCards.initialOffer() as? WorkshopCard.TimelineOp ?: return null
    if (!WorkshopCards.accepts(card, photo = false)) return null
    val label = when (card.kind) {
        "retime" -> "Continuous speed ramp · ${card.strength}%"
        "reorder" -> "Reordered effects"
        else -> return null
    }
    return listOf(
        WorkshopMessage(1L, WorkshopAuthor.USER, request.text.take(WorkshopCards.MAX_PROMPT), provider),
        WorkshopMessage(
            2L, WorkshopAuthor.HEARTH, "", provider,
            applied = WorkshopAppliedEdit(now, listOf(WorkshopAppliedStep(label, enabled = true))),
        ),
    )
}
