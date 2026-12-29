package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftToolRow(
    tool: CraftTool,
    selected: Boolean,
    unavailableText: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(HearthShapes.image)
            .background(if (selected) HearthColors.ember.copy(alpha = .14f) else HearthColors.surface2)
            .border(
                1.dp,
                if (selected) HearthColors.ember else HearthColors.line.copy(alpha = .5f),
                HearthShapes.image,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            tool.title.removeSuffix("…"),
            style = HearthType.label,
            color = if (tool.enabled) HearthColors.textPrimary else HearthColors.textTertiary,
        )
        if (tool.path.isNotBlank())
            Text(tool.path, style = HearthType.caption, color = HearthColors.textTertiary)
        if (!tool.enabled)
            Text(
                tool.reason ?: unavailableText,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
    }
}
