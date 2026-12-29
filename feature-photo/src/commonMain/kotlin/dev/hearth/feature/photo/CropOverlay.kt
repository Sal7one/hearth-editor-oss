package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
internal fun CropOverlay(
    selection: CropSelection,
    onChange: (CropSelection) -> CropSelection,
    onCancel: (CropSelection) -> Unit,
    modifier: Modifier = Modifier,
    freeResize: Boolean = false,
    minWidth: Float = .01f,
    minHeight: Float = .01f,
) {
    val current by rememberUpdatedState(selection)
    val applyChange by rememberUpdatedState(onChange)
    val restoreOnCancel by rememberUpdatedState(onCancel)
    val hitRadius = with(androidx.compose.ui.platform.LocalDensity.current) { 22.dp.toPx() }
    Canvas(
        modifier.pointerInput(freeResize, minWidth, minHeight) {
            var session: CropDragSession? = null
            try {
                detectDragGestures(
                    onDragStart = { point ->
                        val corners =
                            listOf(
                                CropHandle.TOP_LEFT to
                                    Offset(current.left * size.width, current.top * size.height),
                                CropHandle.TOP to
                                    Offset(
                                        (current.left + current.right) * size.width / 2,
                                        current.top * size.height,
                                    ),
                                CropHandle.TOP_RIGHT to
                                    Offset(current.right * size.width, current.top * size.height),
                                CropHandle.RIGHT to
                                    Offset(
                                        current.right * size.width,
                                        (current.top + current.bottom) * size.height / 2,
                                    ),
                                CropHandle.BOTTOM_LEFT to
                                    Offset(current.left * size.width, current.bottom * size.height),
                                CropHandle.BOTTOM to
                                    Offset(
                                        (current.left + current.right) * size.width / 2,
                                        current.bottom * size.height,
                                    ),
                                CropHandle.BOTTOM_RIGHT to
                                    Offset(
                                        current.right * size.width,
                                        current.bottom * size.height,
                                    ),
                                CropHandle.LEFT to
                                    Offset(
                                        current.left * size.width,
                                        (current.top + current.bottom) * size.height / 2,
                                    ),
                            )
                        val handle =
                            if (freeResize)
                                corners
                                    .minBy { (it.second - point).getDistance() }
                                    .takeIf { (it.second - point).getDistance() <= hitRadius }
                                    ?.first ?: CropHandle.MOVE
                            else CropHandle.MOVE
                        session = CropDragSession(current, handle, minWidth, minHeight)
                    },
                    onDragCancel = {
                        session?.let { restoreOnCancel(it.cancel()) }
                        session = null
                    },
                    onDragEnd = { session = null },
                ) { change, drag ->
                    change.consume()
                    if (size.width > 0 && size.height > 0)
                        session?.drag(drag.x / size.width, drag.y / size.height, applyChange)
                }
            } finally {
                // A modifier-key change or route disposal can cancel the detector mid-drag.
                session?.let { restoreOnCancel(it.cancel()) }
            }
        }
    ) {
        val l = selection.left * size.width
        val t = selection.top * size.height
        val r = selection.right * size.width
        val b = selection.bottom * size.height
        drawRect(Color.Black.copy(alpha = .5f), size = Size(size.width, t))
        drawRect(
            Color.Black.copy(alpha = .5f),
            topLeft = Offset(0f, b),
            size = Size(size.width, size.height - b),
        )
        drawRect(Color.Black.copy(alpha = .5f), topLeft = Offset(0f, t), size = Size(l, b - t))
        drawRect(
            Color.Black.copy(alpha = .5f),
            topLeft = Offset(r, t),
            size = Size(size.width - r, b - t),
        )
        drawRect(
            HearthColors.selection,
            Offset(l, t),
            Size(r - l, b - t),
            style = Stroke(1.dp.toPx()),
        )
        for (i in 1..2) {
            drawLine(
                HearthColors.selection.copy(alpha = .5f),
                Offset(l + (r - l) * i / 3, t),
                Offset(l + (r - l) * i / 3, b),
            )
            drawLine(
                HearthColors.selection.copy(alpha = .5f),
                Offset(l, t + (b - t) * i / 3),
                Offset(r, t + (b - t) * i / 3),
            )
        }
        val corner = minOf(22.dp.toPx(), (r - l) / 4, (b - t) / 4)
        val midX = (l + r) / 2
        val midY = (t + b) / 2
        val stroke = 4.dp.toPx()
        listOf(
                Offset(l, t + corner) to Offset(l, t),
                Offset(l, t) to Offset(l + corner, t),
                Offset(r - corner, t) to Offset(r, t),
                Offset(r, t) to Offset(r, t + corner),
                Offset(l, b - corner) to Offset(l, b),
                Offset(l, b) to Offset(l + corner, b),
                Offset(r - corner, b) to Offset(r, b),
                Offset(r, b) to Offset(r, b - corner),
            )
            .forEach { (start, end) ->
                drawLine(
                    HearthColors.selection,
                    start,
                    end,
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        val edge = minOf(12.dp.toPx(), (r - l) / 5, (b - t) / 5)
        listOf(
                Offset(midX - edge, t) to Offset(midX + edge, t),
                Offset(midX - edge, b) to Offset(midX + edge, b),
                Offset(l, midY - edge) to Offset(l, midY + edge),
                Offset(r, midY - edge) to Offset(r, midY + edge),
            )
            .forEach { (start, end) ->
                drawLine(
                    HearthColors.selection,
                    start,
                    end,
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
    }
}
