package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftAgentStep
import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.core.automation.CraftTimeline
import dev.hearth.core.automation.CraftTimelineChoices
import dev.hearth.core.automation.CraftTimelineReviewRange
import dev.hearth.core.automation.CraftVideoTools
import dev.hearth.core.automation.CraftVideoPalette
import dev.hearth.core.automation.CraftVideoTransitions
import dev.hearth.core.automation.CraftVideoSpeedTools
import dev.hearth.core.automation.CraftAudioDecisions
import dev.hearth.core.automation.CraftStyledTitles
import dev.hearth.core.automation.CraftCreativeEffects
import dev.hearth.core.model.CraftEditRecipe

/** The captured native timeline and the review decisions for this one editor session. */
internal data class CraftTimelineAssistantPlan(
    val projectId: String,
    val sessionId: String,
    val documentHash: String,
    val timeline: CraftTimeline,
    val steps: List<CraftAgentStep>,
    val notes: List<String>,
    val focusedStep: Int? = null,
    val recipe: CraftEditRecipe? = null,
    val launch: CraftLaunchReview? = null,
    val strict: Boolean = recipe != null || launch != null,
) {
    fun commands(enabled: List<Int>): List<CraftProposedEdit> =
        CraftVideoTools.commands(enabled.map { steps[it] }, timeline)

    fun ranges(enabled: List<Int>): Map<Int, CraftTimelineReviewRange> = buildMap {
        steps.forEachIndexed { index, step ->
            val peers = (enabled + index).distinct().sorted().map { steps[it] }
            CraftVideoTools.reviewRange(step, timeline, peers)?.let { put(index, it) }
        }
    }

    fun trimTicks(enabled: List<Int>): Pair<Long, Long>? =
        CraftVideoPalette.trimTicks(enabled.map { steps[it] }, timeline)

    fun previewTick(enabled: List<Int>): Long {
        if (launch != null && 0 in enabled) return launch.tick
        val selected = enabled.map { steps[it] }
        CraftVideoPalette.trimTicks(selected, timeline)?.let { return it.second }
        CraftStyledTitles.previewTick(selected, timeline)?.let { return it }
        CraftCreativeEffects.previewTick(selected, timeline)?.let { return it }
        CraftAudioDecisions.previewTick(timeline, selected)?.let { return it }
        CraftVideoTransitions.previewTick(timeline, selected)?.let { return it }
        CraftVideoSpeedTools.reviewTick(selected, timeline)?.let { return it }
        CraftTimelineChoices.reviewTick(selected, timeline)?.let { return it }
        if (enabled.any { steps[it].toolId == "camera_move" }) timeline.motion?.let { return it.previewTick }
        val ranges = ranges(enabled)
        val range = focusedStep?.takeIf { it in enabled }?.let(ranges::get)
            ?: enabled.firstNotNullOfOrNull(ranges::get)
            ?: return timeline.reviewTick
        val frames = (range.toExclusiveTicks - range.fromTicks) / range.ticksPerFrame
        return range.fromTicks + ((frames - 1) / 2) * range.ticksPerFrame
    }
}

internal data class CraftTimelineAssistantReceipt(
    val plan: CraftTimelineAssistantPlan,
    val enabled: List<Int>,
    val commands: List<CraftProposedEdit>,
    val review: CraftSavedAssistantReview,
)
