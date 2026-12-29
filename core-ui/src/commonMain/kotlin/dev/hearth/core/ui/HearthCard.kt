package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val borderColor by animateColorAsState(
        if (selected) HearthColors.selection else HearthColors.line,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "card border",
    )
    val border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
    val body: @Composable () -> Unit = { Column(Modifier.padding(16.dp), content = content) }
    if (onClick == null)
        Surface(
            modifier,
            shape = HearthShapes.card,
            color = HearthColors.surface2,
            border = border,
            content = body,
        )
    else {
        val haptic = LocalHapticFeedback.current
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by hearthPressScale(pressed, pressedScale = 0.975f)
        Surface(
            onClick = {
                haptic.hearthTick()
                onClick()
            },
            interactionSource = interaction,
            modifier = modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .semantics { this.selected = selected },
            shape = HearthShapes.card,
            color = HearthColors.surface2,
            border = border,
            content = body,
        )
    }
}
