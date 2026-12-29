package dev.hearth.core.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

data class HearthButtonAction(
    val id: String,
    val label: String,
    val onClick: () -> Unit,
    val icon: HearthIconName? = null,
    val variant: HearthButtonVariant = HearthButtonVariant.Secondary,
    val enabled: Boolean = true,
)

/** Keep peer actions in one row normally, then show every full label at large text. */
@Composable
fun HearthAdaptiveButtonGroup(
    actions: List<HearthButtonAction>,
    modifier: Modifier = Modifier,
) {
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEach { action ->
                key(action.id) { GroupButton(action, Modifier.fillMaxWidth()) }
            }
        }
    } else {
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEach { action ->
                key(action.id) { GroupButton(action) }
            }
        }
    }
}

@Composable
private fun GroupButton(action: HearthButtonAction, modifier: Modifier = Modifier) {
    HearthButton(
        action.label,
        action.onClick,
        modifier = modifier,
        icon = action.icon,
        variant = action.variant,
        enabled = action.enabled,
        compact = true,
    )
}
