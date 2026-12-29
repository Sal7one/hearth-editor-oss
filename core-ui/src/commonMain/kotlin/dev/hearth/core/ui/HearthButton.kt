package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

enum class HearthButtonVariant {
    Primary,
    Secondary,
    Quiet,
    Danger,
}

@Composable
fun HearthButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: HearthIconName? = null,
    variant: HearthButtonVariant = HearthButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by hearthPressScale(pressed && enabled && !loading, pressedScale = 0.965f)
    val fill =
        when (variant) {
            HearthButtonVariant.Primary ->
                if (pressed) HearthColors.emberDeep else HearthColors.ember
            HearthButtonVariant.Secondary ->
                if (pressed) HearthColors.surface4 else HearthColors.surface3
            else -> if (pressed) HearthColors.surface3.copy(alpha = .5f) else Color.Transparent
        }
    val ink =
        when (variant) {
            HearthButtonVariant.Primary -> HearthColors.onEmber
            HearthButtonVariant.Danger -> HearthColors.danger
            else -> HearthColors.textPrimary
        }
    val animatedFill by
        animateColorAsState(
            if (!enabled && variant == HearthButtonVariant.Primary) HearthColors.surface3
            else fill.copy(alpha = if (enabled) 1f else .38f),
            animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
            label = "button fill",
        )
    val animatedInk by
        animateColorAsState(
            if (!enabled && variant == HearthButtonVariant.Primary) HearthColors.textTertiary
            else ink.copy(alpha = if (enabled) 1f else .5f),
            animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
            label = "button ink",
        )
    Surface(
        onClick = {
            if (variant == HearthButtonVariant.Primary || variant == HearthButtonVariant.Danger) {
                haptic.hearthConfirm()
            } else {
                haptic.hearthTick()
            }
            onClick()
        },
        enabled = enabled && !loading,
        interactionSource = interaction,
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .heightIn(min = if (compact) 44.dp else HearthSpacing.primaryHeight)
                .onFocusChanged { focused = it.isFocused },
        shape = HearthShapes.pill,
        color = animatedFill,
        contentColor = animatedInk,
        border =
            when {
                focused -> BorderStroke(2.dp, HearthColors.selection)
                !enabled && variant == HearthButtonVariant.Primary ->
                    BorderStroke(1.dp, HearthColors.line)
                variant == HearthButtonVariant.Danger ->
                    BorderStroke(1.dp, HearthColors.danger.copy(alpha = .5f))
                variant == HearthButtonVariant.Quiet -> BorderStroke(1.dp, HearthColors.line)
                else -> null
            },
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) HearthProgressRing(null, label, Modifier.size(18.dp), ink)
            else
                icon?.let {
                    HearthIcon(
                        it,
                        null,
                        Modifier.size(20.dp),
                        animatedInk,
                    )
                }
            Text(label, style = HearthType.label)
        }
    }
}
