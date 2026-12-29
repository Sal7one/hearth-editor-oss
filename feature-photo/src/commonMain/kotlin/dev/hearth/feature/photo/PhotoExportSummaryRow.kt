package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoExportSummaryRow(
    state: PhotoState,
    settings: PhotoExportSettings,
    target: PhotoExportTarget,
    image: @Composable (Modifier) -> Unit,
) {
    val pixels = target as? PhotoExportTarget.Pixels
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(64.dp).clip(HearthShapes.image), contentAlignment = Alignment.Center) {
            image(Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                state.project.title,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${state.text("Base photo", "صورة أساسية", "底图")} · ${photoEditCount(state.project.photoEdits.size, state.language)} · ${state.width} × ${state.height}",
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            if (pixels != null)
                Text(
                    "${state.text("Exports", "يُصدَّر", "导出")} ${pixels.width} × ${pixels.height} · ${settings.format.label}",
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.hearthTag("photo.export.output-size"),
                )
        }
        val estimate =
            state.exportEstimate?.takeIf { pixels != null && it.matches(settings, pixels) }
        if (estimate != null)
            Text(
                estimate.bytes?.let {
                    "≈ " +
                        formatPhotoExportBytes(
                            it,
                            mb = state.text("MB", "ميغابايت", "MB"),
                            kb = state.text("KB", "كيلوبايت", "KB"),
                            b = state.text("B", "بايت", "B"),
                        )
                } ?: state.text("Estimating size…", "جارٍ تقدير الحجم…", "正在估算大小…"),
                style = if (estimate.bytes != null) HearthType.numeric else HearthType.caption,
                color = HearthColors.textPrimary,
                modifier = Modifier.widthIn(max = 120.dp).hearthTag("photo.export.estimate"),
            )
    }
}
