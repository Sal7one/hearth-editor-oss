package dev.hearth.core.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText

/** Keep labels attached to visible ticks without asking Compose to lay out text past the canvas. */
fun DrawScope.drawRulerTickLabel(
    measurer: TextMeasurer,
    label: String,
    tickX: Float,
    topPx: Float,
    gapPx: Float,
    style: TextStyle,
) {
    if (tickX !in 0f..size.width || !topPx.isFinite()) return
    val layout = measurer.measure(text = label, style = style, maxLines = 1, softWrap = false)
    val left = rulerLabelLeft(tickX + gapPx, layout.size.width.toFloat(), size.width) ?: return
    drawText(layout, topLeft = Offset(left, topPx))
}

internal fun rulerLabelLeft(anchorPx: Float, labelWidthPx: Float, canvasWidthPx: Float): Float? {
    if (
        !anchorPx.isFinite() ||
            !labelWidthPx.isFinite() ||
            !canvasWidthPx.isFinite() ||
            labelWidthPx < 0f ||
            labelWidthPx > canvasWidthPx
    )
        return null
    return anchorPx.coerceIn(0f, canvasWidthPx - labelWidthPx)
}
