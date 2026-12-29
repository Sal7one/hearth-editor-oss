package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoCropActionRow(
    state: PhotoState,
    onRotate: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onReset: () -> Unit,
    dirty: Boolean,
) {
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        HearthToolItem(
            HearthIconName.Rotate,
            state.text("Rotate 90°", "تدوير ٩٠°", "旋转 90°"),
            onRotate,
            Modifier.widthIn(min = 76.dp),
            enabled = !state.busy,
        )
        HearthToolItem(
            HearthIconName.Flip,
            state.text("Flip", "قلب أفقي", "水平翻转"),
            onFlipHorizontal,
            Modifier.widthIn(min = 76.dp),
            enabled = !state.busy,
        )
        HearthToolItem(
            HearthIconName.FlipVertical,
            state.text("Flip vertical", "قلب عمودي", "垂直翻转"),
            onFlipVertical,
            Modifier.widthIn(min = 76.dp),
            enabled = !state.busy,
        )
        HearthToolItem(
            HearthIconName.Refresh,
            state.text("Reset draft", "إعادة ضبط المسودة", "重置草稿"),
            onReset,
            Modifier.widthIn(min = 76.dp),
            enabled = !state.busy && dirty,
        )
    }
}
