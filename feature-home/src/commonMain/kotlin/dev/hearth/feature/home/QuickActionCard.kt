package dev.hearth.feature.home

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

@Composable
internal fun QuickActionCard(
    label: String,
    icon: HearthIconName,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.96f)
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(20.dp))
            .background(HearthColors.surface2)
            .border(1.dp, accent.copy(alpha = if (pressed) .48f else .24f), RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
            ) {
                haptic.hearthTick()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(36.dp)
                .background(accent.copy(alpha = .15f), RoundedCornerShape(36.dp))
                .border(1.dp, accent.copy(alpha = .32f), RoundedCornerShape(36.dp)),
            contentAlignment = Alignment.Center,
        ) {
            HearthIcon(icon, null, Modifier.size(19.dp), tint = accent)
        }
        Text(label, style = HearthType.label, color = HearthColors.textPrimary, minLines = 1)
    }
}
