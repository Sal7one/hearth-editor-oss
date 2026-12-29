package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt

/** Drag end is clamped to image edges; drag start must first pass craftImagePoint. */
internal fun photoRectangleEnd(point: Offset, viewport: IntSize, width: Int, height: Int): Offset? {
    if (
        width <= 0 ||
            height <= 0 ||
            viewport.width <= 0 ||
            viewport.height <= 0 ||
            !point.x.isFinite() ||
            !point.y.isFinite()
    )
        return null
    val scale = min(viewport.width.toFloat() / width, viewport.height.toFloat() / height)
    val left = (viewport.width - width * scale) / 2f
    val top = (viewport.height - height * scale) / 2f
    return Offset(
        ((point.x - left) / scale).coerceIn(0f, width.toFloat()),
        ((point.y - top) / scale).coerceIn(0f, height.toFloat()),
    )
}

internal data class PhotoRectangle(val x: Int, val y: Int, val width: Int, val height: Int)

/** Round both native boundaries before subtracting, so the intended end cannot move by a pixel. */
internal fun photoRectangle(first: Offset, last: Offset, width: Int, height: Int): PhotoRectangle? {
    if (
        width <= 0 ||
            height <= 0 ||
            !first.x.isFinite() ||
            !first.y.isFinite() ||
            !last.x.isFinite() ||
            !last.y.isFinite()
    )
        return null
    val x1 = first.x.roundToInt().coerceIn(0, width)
    val y1 = first.y.roundToInt().coerceIn(0, height)
    val x2 = last.x.roundToInt().coerceIn(0, width)
    val y2 = last.y.roundToInt().coerceIn(0, height)
    val left = min(x1, x2)
    val top = min(y1, y2)
    val w = maxOf(x1, x2) - left
    val h = maxOf(y1, y2) - top
    return if (w > 0 && h > 0) PhotoRectangle(left, top, w, h) else null
}
