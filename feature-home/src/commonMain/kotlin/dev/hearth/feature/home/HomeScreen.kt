package dev.hearth.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
fun HomeScreen(
    state: HomeState,
    onAction: (HomeAction) -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: @Composable (String, Modifier) -> Unit,
) {
    if (state.projects.isEmpty()) {
        FirstLaunchScreen(state, onAction, modifier, showNavigation = true)
        return
    }
    val copy = HomeCopy.forLanguage(state.language)
    val columns = if (LocalDensity.current.fontScale > 1.35f) 1 else 2
    val recentProjects = androidx.compose.runtime.remember(state.projects) { homeRecentProjects(state.projects) }
    var blankCanvasOpen by rememberSaveable { mutableStateOf(false) }
    HearthScaffold(modifier, bottomBar = { HomeBottomBar(0, copy, onAction) }) {
        LazyColumn(
            Modifier.fillMaxSize().hearthTag("home.content"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                HomeHeader(
                    copy,
                    { onAction(HomeAction.Settings) },
                    { onAction(HomeAction.Library) },
                )
            }
            item(key = "quick_actions") {
                HomeQuickActions(copy, onAction, onOpenBlankCanvas = { blankCanvasOpen = true })
            }
            item(key = "agentic_studio") {
                AgenticStudioBannerCard(
                    copy = copy,
                    onClick = { onAction(HomeAction.Agents) },
                )
            }
            if (state.recoveryCount > 0)
                item(key = "recovery") {
                    ProjectAttentionCard(state.recoveryCount, copy) {
                        onAction(HomeAction.Recovery)
                    }
                }
            item(key = "continue") {
                ContinueProjectCard(
                    state.projects.first(),
                    copy,
                    { onAction(HomeAction.Open(state.projects.first().id)) },
                    thumbnail,
                )
            }
            if (recentProjects.isNotEmpty()) {
                item(key = "recent_heading") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            copy.recent,
                            style = HearthType.title,
                            color = HearthColors.textPrimary,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        Text(
                            copy.all,
                            style = HearthType.label,
                            color = HearthColors.ember,
                            modifier =
                                Modifier.heightIn(min = 48.dp)
                                    .hearthTag("home.all_projects")
                                    .clickable(role = Role.Button) { onAction(HomeAction.Library) }
                                    .padding(vertical = 12.dp),
                        )
                    }
                }
                items(recentProjects.chunked(columns), key = { it.first().id }) { row ->
                    Row(
                        Modifier.fillMaxWidth().animateItem(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { project ->
                            RecentProjectCard(
                                project,
                                copy,
                                { onAction(HomeAction.Open(project.id)) },
                                Modifier.weight(1f),
                                thumbnail,
                            )
                        }
                        if (row.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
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

@Composable
internal fun AgenticStudioBannerCard(
    copy: HomeCopy,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.98f)
    val glowBrush =
        Brush.horizontalGradient(
            listOf(
                HearthColors.ember.copy(alpha = if (pressed) 0.22f else 0.14f),
                HearthColors.emberDeep.copy(alpha = if (pressed) 0.10f else 0.05f),
                Color.Transparent,
            )
        )
    val borderBrush =
        Brush.horizontalGradient(
            listOf(
                HearthColors.ember.copy(alpha = if (pressed) 0.85f else 0.58f),
                HearthColors.photo.copy(alpha = if (pressed) 0.48f else 0.30f),
                HearthColors.emberDeep.copy(alpha = if (pressed) 0.42f else 0.22f),
            )
        )
    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .hearthTag("home.agentic_studio")
            .clip(HearthShapes.card)
            .background(HearthColors.surface2)
            .background(glowBrush)
            .border(1.dp, borderBrush, HearthShapes.card)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
            ) {
                haptic.hearthTick()
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(40.dp)
                .clip(HearthShapes.field)
                .background(
                    Brush.linearGradient(
                        listOf(
                            HearthColors.ember.copy(alpha = 0.28f),
                            HearthColors.emberDeep.copy(alpha = 0.12f),
                        )
                    )
                )
                .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.field),
            contentAlignment = Alignment.Center,
        ) {
            HearthIcon(HearthIconName.Sparkles, null, Modifier.size(20.dp), tint = HearthColors.ember)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                copy.agentsStudioTitle,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            Text(
                copy.agentsStudioSubtitle,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        HearthIcon(
            HearthIconName.Forward,
            null,
            Modifier.size(18.dp),
            tint = HearthColors.ember.copy(alpha = 0.85f),
        )
    }
}
