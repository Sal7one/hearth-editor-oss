package dev.hearth.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .toggleable(
                checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = HearthType.body,
            color = HearthColors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked,
            null,
            enabled = enabled,
            modifier = Modifier.clearAndSetSemantics {},
            thumbContent =
                if (checked)
                    ({
                        HearthIcon(
                            HearthIconName.Check,
                            label,
                            Modifier.size(16.dp),
                            HearthColors.onEmber,
                        )
                    })
                else null,
            colors =
                SwitchDefaults.colors(
                    checkedTrackColor = HearthColors.ember,
                    checkedThumbColor = HearthColors.textPrimary,
                    uncheckedTrackColor = HearthColors.surface4,
                    uncheckedThumbColor = HearthColors.textSecondary,
                ),
        )
    }
}
