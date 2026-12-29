package dev.hearth.feature.craft

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Local to one ruler gesture. Releasing within the throttle interval must still seek. */
internal class TimelineScrub(downMillis: Long) {
    private var lastRequest = downMillis
    private var lastTick: Long? = null

    fun needsSeek(target: Long, nowMillis: Long, released: Boolean, previewBusy: Boolean = false): Boolean {
        // A seek cancels the in-flight native render. Let slow decoders finish a frame
        // during a continuous drag, but never hold back the final changed target.
        if (target == lastTick || (!released && (previewBusy || nowMillis - lastRequest < 60))) return false
        lastRequest = nowMillis
        lastTick = target
        return true
    }
}

/** Quantize only finger coordinates. Keep ticks as Long even beyond Double's exact range. */
internal fun timelineTouchTicks(x: Float, width: Int, duration: Long): Long {
    if (width <= 0 || duration <= 0 || !x.isFinite()) return 0
    val units = (width.toLong() * 64).coerceAtMost(Int.MAX_VALUE.toLong())
    val point = (x * 64).roundToInt().toLong().coerceIn(0, units)
    // Both factors of the remainder product fit in 31 bits.
    return duration / units * point + (duration % units * point + units / 2) / units
}

/** Index once per snapshot. A trim may also snap to the playhead, never to its own old edge. */
internal fun timelineMagnets(
    clips: List<CraftClip>, duration: Long, frame: Long?,
    trim: CraftVideoTrimContext? = null, playhead: Long? = null,
): List<Long> {
    val edges = mutableSetOf<Long>()
    fun add(time: Long) {
        if (time !in 0 until duration || (frame != null && (frame <= 0 || time % frame != 0L))) return
        if (trim != null && (time <= trim.start || time - trim.start >= trim.duration)) return
        edges.add(time)
    }
    playhead?.let(::add)
    for (clip in clips) {
        if (clip.id == trim?.clipId || clip.duration <= 0 || clip.start < 0 || clip.start > Long.MAX_VALUE - clip.duration) continue
        add(clip.start)
        add(clip.start + clip.duration)
    }
    return edges.sorted()
}

internal fun List<Long>.timelineMagnet(time: Long, radius: Long): Long? {
    val index = binarySearch(time)
    if (index >= 0) return time
    val left = getOrNull(-index - 2)
    val right = getOrNull(-index - 1)
    val nearest = when {
        left == null -> right
        right == null || time - left <= right - time -> left
        else -> right
    }
    return nearest?.takeIf { abs(it - time) <= radius }
}

/** A seek requests a visible frame. FilmCraft confirms the actual playhead after rendering. */
internal fun timelineSeekTick(time: Long, duration: Long, frame: Long?): Long {
    if (duration <= 0) return 0
    val tick = time.coerceIn(0, duration - 1)
    if (frame == null || frame <= 0) return tick
    val floor = tick - tick % frame
    return if (tick - floor >= frame - (tick - floor) && frame < duration - floor) floor + frame else floor
}

/** Translate an inward drag into the existing trim inspector's frame count. */
internal fun CraftVideoTrimContext.dragFrames(
    edge: CraftVideoTrimEdge, distance: Long, magnets: List<Long>, radius: Long,
): Int {
    val frame = ticksPerFrame
    if (distance <= 0 || frame <= 0 || duration <= frame || start < 0 || start > Long.MAX_VALUE - duration) return 0
    val limit = minOf(300L, duration / frame - 1)
    val inward = distance.coerceAtMost(limit * frame)
    val fromStart = edge == CraftVideoTrimEdge.START
    val end = start + duration
    val target = if (fromStart) start + inward else end - inward
    val snapped = magnets.timelineMagnet(target, radius)
    val delta = when {
        snapped == null -> inward
        fromStart -> snapped - start
        else -> end - snapped
    }
    if (delta in frame..limit * frame && delta % frame == 0L) return (delta / frame).toInt()
    val remainder = inward % frame
    return (inward / frame + if (remainder >= frame - remainder) 1 else 0).toInt()
}

internal val timelineZoomLevels = listOf(1, 2, 4, 8, 16, 32)

/** Reserve 16 bits for the rail width in Compose constraints, even on a wide tablet. */
internal fun timelineZoomLimit(viewportPx: Int): Int =
    if (viewportPx <= 0) 1 else timelineZoomLevels.lastOrNull { it <= 65_534 / viewportPx } ?: 1

/** Change composed clips and ruler labels only at viewport boundaries. Keep extra
 * content on either side so a fling or direction change doesn't expose a blank edge. */
internal fun timelineRenderWindow(rail: Int, viewport: Int, offset: Int): CraftTimelineInterval {
    if (viewport <= 0 || rail <= viewport) return CraftTimelineInterval(0.0, 1.0)
    val page = offset.coerceIn(0, rail - viewport) / viewport
    val fraction = viewport.toDouble() / rail
    return CraftTimelineInterval(
        ((page - 1.0) * fraction).coerceAtLeast(0.0),
        ((page + 3.0) * fraction).coerceAtMost(1.0),
    )
}

/** Keep the gold marker on the first and last pixels of the rail at either end. */
internal fun timelineMarkerX(time: Long, duration: Long, rail: Int, offset: Int): Float {
    if (duration <= 0 || rail <= 0) return 0f
    val x = time.coerceIn(0, duration).toDouble() / duration * rail
    return x.coerceAtMost((rail - 1).toDouble()).toFloat() - offset
}

/** Map the time under the previous centroid to its new position, including pure two-finger pans. */
internal fun timelineZoomOffset(
    scroll: Float, focus: Float, width: Int, from: Float, to: Float, previousFocus: Float = focus,
): Float = ((scroll + previousFocus) * (to / from) - focus).coerceIn(0f, width * (to - 1f))

/** Strictly previous/next edit across populated tracks, with sequence endpoints as fallbacks. */
internal fun List<Long>.timelineJump(time: Long, duration: Long, frame: Long, forward: Boolean): Long? {
    if (duration <= 0 || frame <= 0 || time < 0) return null
    val last = (duration - 1) / frame * frame
    val index = binarySearch(time)
    val insertion = if (index < 0) -index - 1 else index
    return if (forward) {
        val next = if (index < 0) insertion else index + 1
        (getOrNull(next) ?: last).takeIf { it > time && it <= last }
    } else {
        (getOrNull(insertion - 1) ?: 0L).takeIf { it < time && it <= last }
    }
}

/** Compose accessibility progress is a Float. Clamp the frame index before converting to ticks. */
internal fun timelineProgressTarget(index: Float, duration: Long, frame: Long): Long? {
    if (duration <= 0 || frame <= 0 || !index.isFinite()) return null
    return index.roundToLong().coerceIn(0, (duration - 1) / frame) * frame
}

internal fun timelineFrameTarget(input: String, duration: Long, frame: Long): Long? {
    if (duration <= 0 || frame <= 0 || !input.all { it.isDigit() }) return null
    val index = input.toLongOrNull() ?: return null
    if (index !in 0..(duration - 1) / frame) return null
    return index * frame
}

/** Button zoom centers on the playhead. During playback, follow only when it leaves the viewport. */
internal fun timelinePlayheadOffset(
    time: Long, duration: Long, rail: Int, viewport: Int, scroll: Int? = null,
): Int {
    if (duration <= 0 || viewport <= 0 || rail <= viewport) return 0
    val x = (time.coerceIn(0, duration).toDouble() / duration * rail).roundToInt()
    if (scroll != null && x >= scroll && x - scroll < viewport) return scroll
    return (x - viewport / 2).coerceIn(0, rail - viewport)
}

/** Native razor skips locked lanes and members outside the cut. Avoid partial cuts in a link group. */
internal fun canSplitLinkedClips(clip: CraftClip, clips: List<CraftClip>, time: Long): Boolean {
    val group = clip.linkId ?: return true
    val members = clips.filter { it.linkId == group }
    return members.size >= 2 && members.all {
        it.trackLocked == false && it.start >= 0 && it.start < time && time - it.start < it.duration
    }
}

/** The old clip ID stays on the left of a razor cut. The playhead now belongs to the right side. */
fun craftClipAfterSplit(before: List<CraftClip>, after: List<CraftClip>, clipId: String, cut: Long): CraftClip? {
    val source = before.singleOrNull { it.selected && it.id == clipId } ?: return null
    if (source.start < 0 || cut <= source.start || cut - source.start >= source.duration) return null
    val remainder = source.duration - (cut - source.start)
    val right = after.singleOrNull { it.track == source.track && it.start == cut && it.duration == remainder }
        ?: return null
    return right.takeUnless { it.selected || before.any { prior -> prior.id == right.id } }
}
