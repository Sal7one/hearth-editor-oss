package dev.hearth.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.*

/** Foreground content measures the card; the thumbnail/gradient never constrain large text. */
@Composable
internal fun ContinueProjectCard(
    project: HomeProject,
    copy: HomeCopy,
    onOpen: () -> Unit,
    thumbnail: @Composable (String, Modifier) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.985f)
    Box(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .hearthTag("home.continue")
            .semantics(mergeDescendants = true) {}
            .clip(RoundedCornerShape(24.dp))
            .background(HearthColors.surface2)
            .border(
                1.dp,
                if (pressed) HearthColors.ember.copy(alpha = .5f) else HearthColors.line.copy(alpha = .5f),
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
    ) {
        DecorativeProjectThumbnail(project.id, Modifier.matchParentSize(), thumbnail)
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = .08f), Color.Black.copy(alpha = .86f))
                    )
                )
        )
        Column(
            Modifier.fillMaxWidth().heightIn(min = 192.dp).padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            MediaTypeBadge(
                project.kind == MediaProjectKind.PHOTO,
                if (project.kind == MediaProjectKind.PHOTO) copy.photo else copy.video,
            )
            Spacer(Modifier.height(32.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(copy.continueLabel, style = HearthType.label, color = HearthColors.ember)
                    Text(
                        project.title,
                        style = HearthType.title.copy(textDirection = TextDirection.Content),
                        color = HearthColors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (project.detail.isNotBlank())
                        Text(
                            project.detail,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                }
                Box(
                    Modifier.size(48.dp).background(HearthColors.ember, RoundedCornerShape(48.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(HearthIconName.Forward, null, tint = HearthColors.onEmber)
                }
            }
        }
    }
}
