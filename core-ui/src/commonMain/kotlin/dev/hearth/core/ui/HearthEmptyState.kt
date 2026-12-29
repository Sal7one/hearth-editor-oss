package dev.hearth.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun HearthEmptyState(
    title: String,
    message: String,
    icon: HearthIconName,
    modifier: Modifier = Modifier,
    action: HearthAction? = null,
) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HearthIcon(icon, null, Modifier.size(48.dp), HearthColors.ember)
        Text(title, style = HearthType.title, color = HearthColors.textPrimary)
        Text(message, style = HearthType.body, color = HearthColors.textSecondary)
        action?.let { HearthButton(it.label, it.onClick, icon = it.icon, enabled = it.enabled) }
    }
}
