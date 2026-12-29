package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** A labelled, responsive group for inspector controls and settings forms. */
@Composable
fun HearthFormSection(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: HearthIconName? = null,
    accent: Color = HearthColors.ember,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = HearthShapes.card,
        color = HearthColors.surface2,
        border = BorderStroke(1.dp, HearthColors.line),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) HearthIcon(icon, null, Modifier.size(20.dp), accent)
                Column(Modifier.weight(1f)) {
                    Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
                    subtitle?.let {
                        Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
                    }
                }
            }
            content()
        }
    }
}
