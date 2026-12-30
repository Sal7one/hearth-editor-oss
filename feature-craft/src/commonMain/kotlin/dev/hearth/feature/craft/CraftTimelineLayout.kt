package dev.hearth.feature.craft

import kotlin.math.roundToInt

/** One whole lane must fit even when the inspector leaves less than the normal touch height. */
internal fun timelineLaneHeightPx(viewport: Int, tracks: Int, minimum: Int, maximum: Int): Int {
    val available = viewport.coerceAtLeast(1)
    return minOf(available, (available / tracks.coerceAtLeast(1)).coerceIn(minimum, maximum))
}

/** Reveal only the clipped edge of the selection. Leave a fully visible track where the user put it. */
internal fun timelineTrackScroll(selected: Int, scroll: Int, rowHeight: Int, viewport: Int): Int {
    if (selected < 0 || viewport <= 0 || rowHeight <= 0) return scroll
    val start = selected * rowHeight
    return scroll.coerceIn((start + rowHeight - viewport).coerceIn(0, start), start)
}

/**
 * FilmCraft samples the start, middle and end of each clip. Repeat the nearest sample in
 * time order when zooming in. Compute tile positions against the full clip, so crossing a
 * render-window boundary never shifts a frame or restarts the sequence of samples.
 */
internal inline fun timelineVideoFrames(
    width: Int, height: Int, frameWidth: Int, frameHeight: Int,
    clip: CraftTimelineInterval, window: CraftTimelineInterval,
    draw: (sample: Int, x: Int, y: Int, width: Int, height: Int) -> Unit,
) {
    if (width <= 0 || height <= 0 || frameWidth <= 0 || frameHeight <= 0 ||
        clip.end <= clip.start || clip.end <= window.start || clip.start >= window.end) return

    val aspect = frameWidth.toDouble() / frameHeight
    val fittedWidth = (height * aspect).roundToInt().coerceAtLeast(1)
    // Bound repeats for unusually tall media. Never stretch a portrait frame to fill its slot.
    val spacing = maxOf(fittedWidth, height / 4)
    val count = (width.toDouble() / spacing).roundToInt().coerceAtLeast(1)
    val tileWidth = minOf(fittedWidth, width / count)
    val tileHeight = (tileWidth / aspect).roundToInt().coerceIn(1, height)
    val y = (height - tileHeight) / 2

    // The window already includes the adjacent pages. Allow one tile crossing either edge.
    val span = clip.end - clip.start
    val first = ((window.start - clip.start) / span).coerceIn(0.0, 1.0) * count
    val end = ((window.end - clip.start) / span).coerceIn(0.0, 1.0) * count
    for (i in maxOf(0, first.toInt() - 1)..minOf(count - 1, end.toInt() + 1)) {
        val position = if (count == 1) 0.0 else i.toDouble() / (count - 1)
        val x = if (count == 1) (width - tileWidth) / 2 else ((width - tileWidth) * position).roundToInt()
        draw((position * 2).roundToInt(), x, y, tileWidth, tileHeight)
    }
}
