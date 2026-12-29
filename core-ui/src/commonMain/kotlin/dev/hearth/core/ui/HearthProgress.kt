package dev.hearth.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Actual progress and detail are provided by the job owner; no invented completion estimates. */
@Composable
fun HearthProgress(
    label: String,
    progress: Float?,
    detail: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HearthProgressRing(progress, label)
            Text(
                label,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (progress != null)
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                drawRoundRect(HearthColors.surface4, cornerRadius = CornerRadius(3.dp.toPx()))
                drawRoundRect(
                    HearthColors.ember,
                    size = Size(size.width * progress.coerceIn(0f, 1f), size.height),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
            }
        detail?.let { Text(it, style = HearthType.numeric, color = HearthColors.textSecondary) }
    }
}
