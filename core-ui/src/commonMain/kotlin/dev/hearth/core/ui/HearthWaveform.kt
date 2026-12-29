package dev.hearth.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** Draws caller-provided normalized peaks. Empty samples render empty, never simulated audio. */
@Composable
fun HearthWaveform(peaks: List<Float>, label: String, modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = label }) {
        if (peaks.isEmpty()) return@Canvas
        val bars = min(peaks.size, (size.width / 3.dp.toPx()).toInt().coerceAtLeast(1))
        for (index in 0 until bars) {
            val peak = peaks[(index.toLong() * peaks.size / bars).toInt()]
            val height = if (peak.isFinite()) abs(peak).coerceIn(0f, 1f) * size.height / 2 else 0f
            val x = (index + .5f) * size.width / bars
            drawLine(
                HearthColors.audio,
                Offset(x, size.height / 2 - height),
                Offset(x, size.height / 2 + height),
                2.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}
