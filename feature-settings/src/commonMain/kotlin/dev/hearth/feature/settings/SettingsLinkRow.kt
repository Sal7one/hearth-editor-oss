package dev.hearth.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Label and supporting text share a column, keeping every navigation icon aligned. */
@Composable
internal fun SettingsLinkRow(
    label: String,
    supportingText: String,
    icon: HearthIconName,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIcon(icon, null, Modifier.size(24.dp), HearthColors.ember)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(supportingText, style = HearthType.caption, color = HearthColors.textSecondary)
        }
        HearthIcon(HearthIconName.Forward, null, Modifier.size(20.dp), HearthColors.textTertiary)
    }
}
