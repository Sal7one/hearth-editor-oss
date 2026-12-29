package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun PhotoCropFooter(
    state: PhotoState,
    canApply: Boolean,
    onCancel: () -> Unit,
    onApply: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(HearthColors.background)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIconButton(
            HearthIconName.Close,
            state.text("Cancel changes", "إلغاء التغييرات", "取消更改"),
            onCancel,
            Modifier.size(56.dp),
            enabled = !state.busy,
        )
        Text(
            state.text("Crop", "قص", "裁剪"),
            style = HearthType.title,
            color = HearthColors.textPrimary,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        HearthIconButton(
            HearthIconName.Check,
            state.text("Apply changes", "تطبيق التغييرات", "应用更改"),
            onApply,
            Modifier.size(56.dp).hearthTag("photo.crop.apply"),
            enabled = canApply,
            emphasized = true,
        )
    }
}
