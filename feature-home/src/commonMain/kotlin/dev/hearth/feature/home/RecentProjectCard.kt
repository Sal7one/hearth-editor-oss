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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

@Composable
internal fun RecentProjectCard(
    project: HomeProject,
    copy: HomeCopy,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: @Composable (String, Modifier) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.97f)
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .testTag("project.open.${project.id}")
            .semantics(mergeDescendants = true) {}
            .clip(RoundedCornerShape(24.dp))
            .background(HearthColors.surface2)
            .border(
                1.dp,
                if (pressed) HearthColors.ember.copy(alpha = .45f) else HearthColors.line.copy(alpha = .6f),
                RoundedCornerShape(24.dp),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
            ) {
                haptic.hearthTick()
                onOpen()
            }
            .padding(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(if (LocalDensity.current.fontScale > 1.35f) 1.8f else 1.32f)
                .clip(RoundedCornerShape(19.dp))
        ) {
            DecorativeProjectThumbnail(project.id, Modifier.fillMaxSize(), thumbnail)
            MediaTypeBadge(
                project.kind == MediaProjectKind.PHOTO,
                if (project.kind == MediaProjectKind.PHOTO) copy.photo else copy.video,
                Modifier.padding(8.dp),
            )
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                project.title,
                style = HearthType.headline.copy(textDirection = TextDirection.Content),
                color = HearthColors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                project.detail,
                style = HearthType.caption,
                color = HearthColors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
