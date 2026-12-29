package dev.hearth.core.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthProgressRing(
    progress: Float?,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = HearthColors.ember,
) {
    val rotation =
        if (progress == null && !LocalHearthReducedMotion.current) {
            val transition = rememberInfiniteTransition(label = "progress")
            val angle by
                transition.animateFloat(
                    0f,
                    360f,
                    infiniteRepeatable(tween(1000, easing = LinearEasing)),
                    label = "rotation",
                )
            angle
        } else 0f
    Canvas(
        modifier.size(32.dp).semantics {
            contentDescription = label
            progressBarRangeInfo =
                progress?.let { ProgressBarRangeInfo(it.coerceIn(0f, 1f), 0f..1f) }
                    ?: ProgressBarRangeInfo.Indeterminate
        }
    ) {
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(
            tint.copy(alpha = .18f),
            radius = size.minDimension / 2 - stroke.width,
            style = stroke,
        )
        drawArc(
            tint,
            -90f + rotation,
            (progress?.coerceIn(0f, 1f) ?: .7f) * 360,
            false,
            topLeft = androidx.compose.ui.geometry.Offset(stroke.width, stroke.width),
            size =
                androidx.compose.ui.geometry.Size(
                    size.width - 2 * stroke.width,
                    size.height - 2 * stroke.width,
                ),
            style = stroke,
        )
    }
}
