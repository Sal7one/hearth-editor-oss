package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: HearthIconName? = null,
    enabled: Boolean = true,
    revealSelected: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val fontScale = LocalDensity.current.fontScale
    val fill by
        animateColorAsState(
            if (selected) HearthColors.ember.copy(alpha = .15f) else HearthColors.surface3,
            animationSpec = hearthMotionSpec(),
            label = "chip selection",
        )
    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = HearthShapes.pill,
        modifier =
            (if (revealSelected) modifier.revealWhenSelected(label, selected, fontScale)
                else modifier)
                .heightIn(min = 44.dp)
                .onFocusChanged { focused = it.isFocused }
                .semantics { role = Role.RadioButton },
        color = fill,
        border =
            BorderStroke(
                if (focused) 2.dp else 1.dp,
                when {
                    focused -> HearthColors.selection
                    selected -> HearthColors.ember
                    else -> HearthColors.line
                },
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color =
                (if (selected) HearthColors.textPrimary else HearthColors.textSecondary).copy(
                    alpha = if (enabled) 1f else .38f
                )
            if (selected)
                HearthIcon(
                    HearthIconName.Check,
                    null,
                    Modifier.size(16.dp),
                    HearthColors.ember.copy(alpha = if (enabled) 1f else .38f),
                )
            icon?.let { HearthIcon(it, null, Modifier.size(18.dp), color) }
            Text(label, color = color, style = HearthType.label)
        }
    }
}
