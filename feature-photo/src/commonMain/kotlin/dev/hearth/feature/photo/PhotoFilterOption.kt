package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType

/** A temporary filter choice. The selected option has no click action; browsing never saves it. */
@Composable
internal fun PhotoFilterOption(
    label: String,
    selected: Boolean,
    busy: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        modifier =
            Modifier.heightIn(min = 44.dp)
                .selectable(
                    selected = selected,
                    enabled = !busy && !selected,
                    role = Role.RadioButton,
                    onClick = onSelect,
                ),
        shape = HearthShapes.pill,
        color = if (selected) HearthColors.ember.copy(alpha = .15f) else HearthColors.surface3,
        border = BorderStroke(1.dp, if (selected) HearthColors.ember else HearthColors.line),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) HearthIcon(HearthIconName.Check, null, tint = HearthColors.ember)
            Text(
                label,
                style = HearthType.label,
                color = if (selected) HearthColors.textPrimary else HearthColors.textSecondary,
            )
        }
    }
}
