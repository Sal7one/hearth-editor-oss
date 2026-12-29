package dev.hearth.feature.craft

/** The displayed track list represents the committed document, not a draft timeline. */
internal fun craftTimelineCanEdit(busy: Boolean, playing: Boolean, draftCount: Int): Boolean =
    !busy && !playing && draftCount == 0

/** The host stops playback on Seek. Draft previews may only be scrubbed while paused. */
internal fun craftTimelineCanSeek(busy: Boolean, playing: Boolean, draftCount: Int): Boolean =
    !busy && (!playing || draftCount == 0)

/** Move only between exact FilmCraft frame boundaries within the visible sequence. */
internal fun craftTimelineFrameStep(time: Long, duration: Long, frame: Long?, forward: Boolean): Long? {
    if (frame == null || frame <= 0 || duration <= 0 || time < 0 || time % frame != 0L) return null
    val last = (duration - 1) / frame * frame
    return if (forward) {
        if (time >= last) null else time + frame
    } else {
        when {
            time > last -> last
            time >= frame -> time - frame
            else -> null
        }
    }
}

/** A split must use a settled playhead strictly inside the committed clip. */
internal fun craftTimelineCanSplit(
    editable: Boolean,
    previewBusy: Boolean,
    seekReady: Boolean,
    start: Long,
    duration: Long,
    time: Long,
): Boolean {
    if (!editable || previewBusy || !seekReady || duration <= 0 || time <= start) return false
    val end = if (start > Long.MAX_VALUE - duration) Long.MAX_VALUE else start + duration
    return time < end
}

/** FilmCraft's mobile split requires a snapped cut and two full frames on each side. */
internal fun craftTimelineCanSplitAtRate(
    editable: Boolean,
    previewBusy: Boolean,
    seekReady: Boolean,
    start: Long,
    duration: Long,
    time: Long,
    ticksPerFrame: Long?,
): Boolean {
    val frame = ticksPerFrame ?: return false
    if (frame <= 0 || frame > Long.MAX_VALUE / 2 || start < 0 || time < 0 || duration <= 0 ||
        start > Long.MAX_VALUE - duration || time % frame != 0L ||
        !craftTimelineCanSplit(editable, previewBusy, seekReady, start, duration, time)) return false
    val margin = frame * 2
    val end = start + duration
    return time - start >= margin && end - time >= margin
}

/** Visible interval in timeline fractions. Empty and out-of-range clips have no visible interval. */
internal data class CraftTimelineInterval(val start: Double, val end: Double)

internal fun craftTimelineInterval(
    start: Long,
    duration: Long,
    timelineDuration: Long,
): CraftTimelineInterval? {
    if (duration <= 0 || timelineDuration <= 0) return null
    val end = if (start > Long.MAX_VALUE - duration) Long.MAX_VALUE else start + duration
    val visibleStart = start.coerceIn(0, timelineDuration)
    val visibleEnd = end.coerceIn(0, timelineDuration)
    if (visibleEnd <= visibleStart) return null
    return CraftTimelineInterval(
        visibleStart.toDouble() / timelineDuration,
        visibleEnd.toDouble() / timelineDuration,
    )
}
