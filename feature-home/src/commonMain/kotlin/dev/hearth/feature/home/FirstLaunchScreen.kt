package dev.hearth.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun FirstLaunchScreen(
    state: HomeState,
    onAction: (HomeAction) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = false,
) {
    val copy = HomeCopy.forLanguage(state.language)
    var blankCanvasOpen by rememberSaveable { mutableStateOf(false) }
    HearthScaffold(modifier, bottomBar = { if (showNavigation) HomeBottomBar(0, copy, onAction) }) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .hearthTag("home.first_launch"),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            HomeHeader(copy, { onAction(HomeAction.Settings) }, languageLabel = copy.languageName)
            ProjectAttentionCard(state.recoveryCount, copy) { onAction(HomeAction.Recovery) }
            Text(
                copy.question,
                style = HearthType.displayXL,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(copy.intro, style = HearthType.body, color = HearthColors.textSecondary)
            HomeWorkspaceRow {
                WorkspaceCard(
                    true,
                    copy,
                    { onAction(HomeAction.Photo) },
                    Modifier.weight(1f).hearthTag("home.new_photo"),
                )
                WorkspaceCard(
                    false,
                    copy,
                    { onAction(HomeAction.Video) },
                    Modifier.weight(1f).hearthTag("home.new_video"),
                )
            }
            Row(
                Modifier.fillMaxWidth()
                    .hearthTag("home.blank_canvas")
                    .clip(HearthShapes.card)
                    .background(HearthColors.surface2)
                    .clickable(role = Role.Button) { blankCanvasOpen = true }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                HearthIcon(HearthIconName.Add, null, tint = HearthColors.photo)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(copy.blankCanvas, style = HearthType.headline, color = HearthColors.textPrimary)
                    Text(
                        copy.blankCanvasCaption,
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
                HearthIcon(HearthIconName.Forward, null, tint = HearthColors.textTertiary)
            }
            AgenticStudioBannerCard(
                copy = copy,
                onClick = { onAction(HomeAction.Agents) },
            )
            Row(
                Modifier.fillMaxWidth()
                    .hearthTag("home.link")
                    .clip(HearthShapes.card)
                    .background(HearthColors.surface2)
                    .clickable(role = Role.Button) { onAction(HomeAction.Link) }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                HearthIcon(HearthIconName.Link, null, tint = HearthColors.ember)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(copy.link, style = HearthType.headline, color = HearthColors.textPrimary)
                    Text(
                        copy.linkCaption,
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
                HearthIcon(HearthIconName.Forward, null, tint = HearthColors.textTertiary)
            }
            FirstLaunchFileActions(copy, state.editableProjectsAvailable, onAction)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIcon(
                    HearthIconName.Phone,
                    null,
                    Modifier.size(18.dp),
                    HearthColors.textTertiary,
                )
                Text(
                    copy.offline,
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    if (blankCanvasOpen) {
        PhotoNewCanvasSheet(
            language = state.language,
            onDismiss = { blankCanvasOpen = false },
            onCreate = { spec ->
                blankCanvasOpen = false
                onAction(HomeAction.CreateBlankCanvas(spec))
            },
        )
    }
}
