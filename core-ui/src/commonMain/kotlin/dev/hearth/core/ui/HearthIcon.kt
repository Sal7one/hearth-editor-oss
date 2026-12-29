package dev.hearth.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun HearthIcon(
    icon: HearthIconName,
    label: String?,
    modifier: Modifier = Modifier,
    tint: Color = HearthColors.textPrimary,
) {
    Icon(
        HearthIcons[icon],
        contentDescription = label,
        modifier = modifier.size(24.dp),
        tint = tint,
    )
}
