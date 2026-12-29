package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthIconButton(
    icon: HearthIconName,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    emphasized: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by hearthPressScale(pressed && enabled, pressedScale = 0.90f)
    val bgColor by animateColorAsState(
        when {
            !enabled -> HearthColors.surface2
            emphasized -> if (pressed) HearthColors.emberDeep else HearthColors.ember
            selected -> HearthColors.ember.copy(alpha = if (pressed) .28f else .18f)
            pressed -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "icon button bg",
    )
    val iconTint by animateColorAsState(
        (if (emphasized) HearthColors.onEmber
            else if (selected) HearthColors.ember else HearthColors.textSecondary)
            .copy(alpha = if (enabled) 1f else .38f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "icon button tint",
    )
    Surface(
        onClick = {
            haptic.hearthTick()
            onClick()
        },
        enabled = enabled,
        interactionSource = interaction,
        shape = HearthShapes.pill,
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                .semantics { this.selected = selected }
                .onFocusChanged { focused = it.isFocused },
        color = bgColor,
        border = if (focused) BorderStroke(2.dp, HearthColors.selection) else null,
    ) {
        Box(contentAlignment = Alignment.Center) {
            HearthIcon(
                icon,
                label,
                tint = iconTint,
            )
        }
    }
}
