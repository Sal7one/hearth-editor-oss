package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class HearthNavItem(val id: String, val label: String, val icon: HearthIconName)

@Composable
fun HearthBottomNav(
    items: List<HearthNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    val shape = if (fontScale >= 1.5f) HearthShapes.card else HearthShapes.pill
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(HearthColors.surface1)
            .border(1.dp, HearthColors.line.copy(alpha = .55f), shape)
            .selectableGroup()
            .padding(5.dp)
    ) {
        val compact = fontScale <= 1.2f && maxWidth < (items.size * 104).dp &&
            maxWidth >= (items.size * 72 * fontScale).dp
        val distribute = items.isNotEmpty() && fontScale < 1.5f && (compact || maxWidth >= (items.size * 104).dp)
        Row(
            Modifier.then(if (distribute) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEach { item ->
                val chosen = item.id == selectedId
                BottomNavItem(
                    item,
                    chosen,
                    { onSelect(item.id) },
                    (if (distribute) Modifier.weight(1f) else Modifier).revealWhenSelected(item.id, chosen, fontScale),
                    large = fontScale >= 1.5f,
                    compact = compact,
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    item: HearthNavItem,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    large: Boolean = false,
    compact: Boolean,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by hearthPressScale(pressed, pressedScale = 0.95f)
    val bgColor by animateColorAsState(
        if (chosen) HearthColors.ember.copy(alpha = .16f) else Color.Transparent,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "nav bg",
    )
    val borderColor by animateColorAsState(
        when {
            focused -> HearthColors.selection
            chosen -> HearthColors.ember.copy(alpha = .65f)
            else -> Color.Transparent
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "nav border",
    )
    val iconColor by animateColorAsState(
        if (chosen) HearthColors.ember else HearthColors.textSecondary,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "nav icon",
    )
    val labelColor by animateColorAsState(
        if (chosen) HearthColors.textPrimary else HearthColors.textSecondary,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "nav label",
    )
    Surface(
        onClick = {
            haptic.hearthTick()
            onClick()
        },
        interactionSource = interaction,
        shape = if (large) HearthShapes.field else HearthShapes.pill,
        color = bgColor,
        border = if (focused || chosen) BorderStroke(if (focused) 2.dp else 1.dp, borderColor) else null,
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .heightIn(min = 46.dp)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    selected = chosen
                    role = Role.Tab
                },
    ) {
        if (compact) {
            Column(
                Modifier.padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HearthIcon(item.icon, null, Modifier.size(19.dp), iconColor)
                Text(item.label, style = HearthType.clipLabel, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else Row(
            Modifier.padding(horizontal = 14.dp, vertical = if (large) 6.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(
                item.icon,
                null,
                Modifier.size(19.dp),
                iconColor,
            )
            Text(
                item.label,
                style = HearthType.label,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Visible,
            )
        }
    }
}
