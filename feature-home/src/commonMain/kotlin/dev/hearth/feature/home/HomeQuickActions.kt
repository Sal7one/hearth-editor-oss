package dev.hearth.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun HomeQuickActions(
    copy: HomeCopy,
    onAction: (HomeAction) -> Unit,
    onOpenBlankCanvas: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeWorkspaceRow(10.dp) {
            QuickActionCard(
                copy.newPhoto,
                HearthIconName.Photo,
                HearthColors.photo,
                { onAction(HomeAction.Photo) },
                Modifier.weight(1f).hearthTag("home.new_photo"),
            )
            QuickActionCard(
                copy.newVideo,
                HearthIconName.Video,
                HearthColors.video,
                { onAction(HomeAction.Video) },
                Modifier.weight(1f).hearthTag("home.new_video"),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HearthButton(
                copy.blankCanvas,
                onOpenBlankCanvas,
                Modifier.weight(1f).hearthTag("home.blank_canvas"),
                icon = HearthIconName.Add,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
            HearthButton(
                copy.link,
                { onAction(HomeAction.Link) },
                Modifier.weight(1f).hearthTag("home.link"),
                icon = HearthIconName.Link,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
    }
}
