package dev.hearth.core.automation

/** A half-open FilmCraft interval bound to one picture clip and one timeline revision. */
@ConsistentCopyVisibility
data class CraftTimelineReviewRange internal constructor(
    val revision: ULong,
    val clipId: Long,
    val clipLabel: String,
    val clipStartTicks: Long,
    val clipEndExclusiveTicks: Long,
    val ticksPerFrame: Long,
    val fromTicks: Long,
    val toExclusiveTicks: Long,
    val minimumFrames: Int,
    internal val sequenceId: ULong?,
    internal val source: CraftProposedEdit,
)

enum class CraftTimelineReviewRangeBlock(val message: String) {
    STALE("The timeline or this step changed. Review it again."),
    OUTSIDE_CLIP("Keep both handles within the same clip."),
    FRAME_ALIGNMENT("Place both handles on whole timeline frames."),
    TOO_SHORT("Keep at least two frames in the range."),
    CUT_MARGIN("Leave at least two frames between cuts from the selected steps."),
    CONFLICTING_STEPS("The selected timing or transition steps cannot share this range review."),
    COMMAND_LIMIT("The selected steps exceed the video engine's draft limit."),
}

sealed interface CraftTimelineReviewRangeEdit {
    data class Ready(val step: CraftAgentStep, val range: CraftTimelineReviewRange) : CraftTimelineReviewRangeEdit
    data class Blocked(val reason: CraftTimelineReviewRangeBlock) : CraftTimelineReviewRangeEdit
}
