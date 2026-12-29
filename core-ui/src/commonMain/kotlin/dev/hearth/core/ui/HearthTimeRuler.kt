package dev.hearth.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

data class HearthTimeTick(val fraction: Float, val label: String? = null, val major: Boolean = true)

@Composable
fun HearthTimeRuler(
    ticks: List<HearthTimeTick>,
    playheadFraction: Float,
    label: String,
    valueText: String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    keyboardStep: Float = .01f,
) {
    var width by remember { mutableFloatStateOf(1f) }
    val callback by rememberUpdatedState(onSeek)
    val measurer = rememberTextMeasurer()
    val style = HearthType.numeric
    HearthMediaLtr {
        Canvas(
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .onSizeChanged { width = it.width.toFloat() }
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(playheadFraction.coerceIn(0f, 1f), 0f..1f)
                    setProgress {
                        callback(it.coerceIn(0f, 1f))
                        true
                    }
                }
                .onKeyEvent {
                    if (it.type != KeyEventType.KeyDown) false
                    else
                        when (it.key) {
                            Key.DirectionLeft -> {
                                callback((playheadFraction - keyboardStep).coerceIn(0f, 1f))
                                true
                            }
                            Key.DirectionRight -> {
                                callback((playheadFraction + keyboardStep).coerceIn(0f, 1f))
                                true
                            }
                            else -> false
                        }
                }
                .focusable()
                .pointerInput(Unit) {
                    detectTapGestures { callback((it.x / width).coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        callback((change.position.x / width).coerceIn(0f, 1f))
                    }
                }
        ) {
            ticks.take(512).forEach { tick ->
                if (tick.fraction in 0f..1f) {
                    val x = size.width * tick.fraction
                    drawLine(
                        HearthColors.line,
                        Offset(x, size.height - (if (tick.major) 10.dp else 5.dp).toPx()),
                        Offset(x, size.height),
                        1.dp.toPx(),
                    )
                    tick.label?.let {
                        drawRulerTickLabel(
                            measurer = measurer,
                            label = it,
                            tickX = x,
                            topPx = 2.dp.toPx(),
                            gapPx = 2.dp.toPx(),
                            style = style.copy(color = HearthColors.textTertiary),
                        )
                    }
                }
            }
            val x = size.width * playheadFraction.coerceIn(0f, 1f)
            drawLine(
                HearthColors.ember,
                Offset(x, 24.dp.toPx()),
                Offset(x, size.height),
                2.dp.toPx(),
            )
        }
    }
}
