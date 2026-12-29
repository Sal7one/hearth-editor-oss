package dev.hearth.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One labelled, accessible hit target for editor tool rails and compact action rows. */
@Composable
fun HearthToolItem(
    icon: HearthIconName,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    minWidth: Dp = 68.dp,
    iconSize: Dp = 52.dp,
) {
    var focused by remember { mutableStateOf(false) }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val ink =
        (if (selected) HearthColors.ember else HearthColors.textSecondary).copy(
            alpha = if (enabled) 1f else .62f
        )
    val itemModifier =
        modifier
            .widthIn(min = minWidth)
            .heightIn(min = if (largeText) 48.dp else 82.dp)
            .semantics {
                this.selected = selected
                contentDescription = label
                if (!enabled) disabled()
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(
                if (largeText)
                    Modifier.background(
                            if (selected) HearthColors.ember.copy(alpha = .18f)
                            else HearthColors.surface2,
                            HearthShapes.pill,
                        )
                        .then(
                            if (focused)
                                Modifier.border(2.dp, HearthColors.selection, HearthShapes.pill)
                            else Modifier
                        )
                else Modifier
            )
            .padding(horizontal = if (largeText) 12.dp else 4.dp, vertical = 4.dp)

    @Composable
    fun IconMark() {
        Box(
            Modifier.size(if (largeText) 36.dp else iconSize)
                .background(
                    if (selected) HearthColors.ember.copy(alpha = .18f) else HearthColors.surface2,
                    CircleShape,
                )
                .then(
                    if (focused && !largeText)
                        Modifier.border(2.dp, HearthColors.selection, CircleShape)
                    else Modifier
                ),
            contentAlignment = Alignment.Center,
        ) {
            HearthIcon(icon, null, tint = ink)
        }
    }
    if (largeText) {
        Row(
            itemModifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconMark()
            Text(
                label,
                color = if (selected) HearthColors.textPrimary else ink,
                style = HearthType.label,
            )
        }
    } else {
        Column(
            itemModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconMark()
            Text(
                label,
                color = if (selected) HearthColors.textPrimary else ink,
                style = HearthType.caption,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
