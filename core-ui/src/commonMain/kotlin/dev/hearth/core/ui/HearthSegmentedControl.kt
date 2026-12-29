package dev.hearth.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HearthSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Disable automatic reveal inside a vertical inspector; keyboard focus still reveals. */
    revealSelection: Boolean = true,
) {
    require(selectedIndex in options.indices)
    val haptic = LocalHapticFeedback.current
    val fontScale = LocalDensity.current.fontScale
    Row(
        modifier
            .background(HearthColors.surface1, HearthShapes.pill)
            .selectableGroup()
            .horizontalScroll(rememberScrollState())
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val chosen = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            var focused by remember { mutableStateOf(false) }
            var placed by remember { mutableStateOf(false) }
            val requester = remember { BringIntoViewRequester() }
            val scale by hearthPressScale(pressed && enabled, pressedScale = 0.96f)
            val fill by animateColorAsState(
                if (chosen) HearthColors.textPrimary else HearthColors.surface1,
                animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
                label = "segment fill",
            )
            val ink by animateColorAsState(
                if (chosen) HearthColors.background else HearthColors.textSecondary,
                animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
                label = "segment ink",
            )
            LaunchedEffect(chosen, fontScale, placed, revealSelection) {
                if (revealSelection && chosen && placed) requester.bringIntoView()
            }
            LaunchedEffect(focused, placed) {
                if (focused && placed) requester.bringIntoView()
            }
            Surface(
                onClick = {
                    haptic.hearthTick()
                    onSelect(index)
                },
                enabled = enabled,
                interactionSource = interaction,
                shape = HearthShapes.pill,
                color = fill,
                border =
                    if (focused)
                        BorderStroke(
                            2.dp,
                            if (chosen) HearthColors.background else HearthColors.selection,
                        )
                    else null,
                modifier =
                    Modifier
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .heightIn(min = 44.dp)
                        .bringIntoViewRequester(requester)
                        .onPlaced { placed = true }
                        .onFocusChanged { focused = it.isFocused }
                        .semantics {
                            selected = chosen
                            role = Role.RadioButton
                        },
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Reserve the mark's width so changing selection does not move other options.
                    Box(Modifier.size(16.dp)) {
                        if (chosen)
                            HearthIcon(
                                HearthIconName.Check,
                                null,
                                Modifier.fillMaxSize(),
                                ink,
                            )
                    }
                    Text(
                        label,
                        style = HearthType.label,
                        color = ink,
                    )
                }
            }
        }
    }
}
