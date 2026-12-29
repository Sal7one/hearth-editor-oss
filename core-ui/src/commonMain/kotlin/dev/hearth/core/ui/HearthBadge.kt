package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun HearthBadge(
    label: String,
    modifier: Modifier = Modifier,
    icon: HearthIconName? = null,
    tint: Color = HearthColors.textSecondary,
) {
    Row(
        modifier
            .background(HearthColors.background.copy(alpha = .82f), HearthShapes.pill)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { HearthIcon(it, null, Modifier.size(14.dp), tint) }
        Text(label, color = tint, style = HearthType.caption)
    }
}
