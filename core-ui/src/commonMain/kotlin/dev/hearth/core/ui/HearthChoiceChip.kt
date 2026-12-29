package dev.hearth.core.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A compact, labelled choice whose border, motion, haptics, and semantics show selection. */
@Composable
fun HearthChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by hearthPressScale(pressed && enabled, pressedScale = 0.955f)
    val bgColor by animateColorAsState(
        when {
            selected -> HearthColors.ember.copy(alpha = if (pressed) .24f else .16f)
            pressed -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "chip bg",
    )
    val borderColor by animateColorAsState(
        when {
            focused -> HearthColors.selection
            selected -> HearthColors.ember
            else -> HearthColors.line.copy(alpha = .7f)
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "chip border",
    )
    val textColor by animateColorAsState(
        (if (selected) HearthColors.textPrimary else HearthColors.textSecondary).copy(
            alpha = if (enabled) 1f else .55f
        ),
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "chip label",
    )
    Surface(
        onClick = {
            haptic.hearthTick()
            onClick()
        },
        enabled = enabled,
        interactionSource = interaction,
        shape = HearthShapes.pill,
        color = bgColor,
        border = BorderStroke(if (focused) 2.dp else 1.dp, borderColor),
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .heightIn(min = 40.dp)
                .semantics { this.selected = selected }
                .onFocusChanged {
                    focused = it.isFocused
                },
    ) {
        Row(
            Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)) +
                    scaleIn(hearthSnappySpring(), initialScale = 0.6f) +
                    expandHorizontally(hearthMotionSpec(HearthMotion.standardMillis)),
                exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) +
                    scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.6f) +
                    shrinkHorizontally(hearthMotionSpec(HearthMotion.standardMillis)),
            ) {
                HearthIcon(HearthIconName.Check, null, Modifier.size(15.dp), HearthColors.ember)
            }
            Text(
                label,
                color = textColor,
                style = HearthType.label,
            )
        }
    }
}
