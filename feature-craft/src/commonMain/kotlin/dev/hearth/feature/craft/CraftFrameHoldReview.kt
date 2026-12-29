package dev.hearth.feature.craft

/**
 * Timeline tick at which to compare committed and drafted video frames. A new hold compares an
 * adjacent frame inside the clip; removing a hold compares at the current time. Unknown or
 * overflowed boundaries fail closed. The caller remains responsible for validating the target,
 * project/session identity, revision and the draft's held time.
 */
fun craftFrameHoldReviewTime(
    start: Long,
    duration: Long,
    time: Long,
    ticksPerFrame: Long?,
    draft: CraftFrameHoldDraft,
): Long? {
    if (start < 0 || duration <= 0 || start > Long.MAX_VALUE - duration) return null
    val end = start + duration
    if (time !in start until end) return null
    if (draft is CraftFrameHoldDraft.Remove) return time
    val frame = ticksPerFrame?.takeIf { it > 0 } ?: return null
    return when {
        time <= Long.MAX_VALUE - frame && time + frame < end -> time + frame
        time - start >= frame -> time - frame
        else -> null
    }
}
