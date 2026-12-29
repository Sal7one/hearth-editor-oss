package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoCropSizeChip(
    state: PhotoState,
    ratio: CropRatio,
    selection: CropSelection,
    modifier: Modifier = Modifier,
) {
    val pixel = selection.toEdit(state.width, state.height)
    Text(
        "${ratio.label(state)} · ${pixel.width} × ${pixel.height}",
        modifier
            .background(HearthColors.background.copy(alpha = .9f), HearthShapes.pill)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = HearthType.numeric,
        color = HearthColors.textPrimary,
    )
}
