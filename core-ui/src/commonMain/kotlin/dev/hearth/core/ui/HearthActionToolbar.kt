package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthActionToolbar(actions: List<HearthAction>, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale
    val large = fontScale >= 1.5f
    Row(
        modifier
            .fillMaxWidth()
            .background(HearthColors.background)
            .horizontalScroll(rememberScrollState())
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.forEach { action ->
            var focused by remember(action.id) { mutableStateOf(false) }
            Surface(
                onClick = action.onClick,
                enabled = action.enabled,
                shape = HearthShapes.field,
                color =
                    if (action.selected) HearthColors.ember.copy(alpha = .16f)
                    else HearthColors.background,
                border =
                    if (focused || action.selected) BorderStroke(2.dp, HearthColors.selection)
                    else null,
                modifier =
                    Modifier.revealWhenSelected(action.id, action.selected, fontScale)
                        .then(
                            action.focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
                        )
                        .sizeIn(minWidth = 64.dp, minHeight = 56.dp)
                        .semantics {
                            selected = action.selected
                        }
                        .onFocusChanged { focused = it.isFocused },
            ) {
                val tint =
                    (if (action.selected || action.emphasized) HearthColors.ember
                        else HearthColors.textSecondary)
                        .copy(alpha = if (action.enabled) 1f else .38f)
                if (large)
                    Row(
                        Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(action.icon, null, tint = tint)
                        Text(action.label, color = tint, style = HearthType.label)
                    }
                else
                    Column(
                        Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HearthIcon(action.icon, null, tint = tint)
                        Text(action.label, color = tint, style = HearthType.label)
                    }
            }
        }
    }
}
