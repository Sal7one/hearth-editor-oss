package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoCropRatioRail(
    state: PhotoState,
    selected: CropRatio,
    onSelect: (CropRatio) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CropRatio.entries.forEach { ratio ->
            HearthChoiceChip(
                ratio.label(state),
                selected == ratio,
                { onSelect(ratio) },
                enabled = !state.busy,
            )
        }
    }
}
