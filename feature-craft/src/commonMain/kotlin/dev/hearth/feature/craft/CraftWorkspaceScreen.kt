package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec

// A square inner display works well in either rotation. A tall phone or narrow split
// window keeps the bottom tray even when the header and keyboard make the canvas short.
internal fun craftUsesSideInspector(width: Dp, height: Dp): Boolean =
    width >= 600.dp && (width >= 840.dp || width >= height * .85f)

typealias CraftBackHandler = @Composable (back: () -> Unit) -> Unit

/** Separate editors over the same Craft session and publication actions. */
@Composable
fun CraftWorkspaceScreen(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier = Modifier,
    onAssistant: (() -> Unit)? = null,
    handleBack: CraftBackHandler = {},
    photoPanelRanking: CraftPhotoPanelRanking? = null,
    onRankPhotoPanels: ((CraftPhotoPanelOfferBasis) -> Unit)? = null,
    onPhotoPanelContextChanged: ((CraftPhotoPanelOfferBasis?) -> Unit)? = null,
    photoPanelSuggestionsEnabled: Boolean = true,
    timelinePanelRanking: CraftTimelinePanelRanking? = null,
    onRankTimelinePanels: ((CraftTimelinePanelOfferBasis) -> Unit)? = null,
    onTimelinePanelContextChanged: ((CraftTimelinePanelOfferBasis?) -> Unit)? = null,
    timelinePanelSuggestionsEnabled: Boolean = true,
) {
    key(state.projectId) {
        // Use the available window after host insets, before the editor's own controls.
        // Opening a draft or changing the dock must never switch layouts.
        BoxWithConstraints(modifier.fillMaxSize()) {
            if (state.photo) {
                CraftPhotoWorkspaceScreen(
                    state, onAction, Modifier, onAssistant, handleBack,
                    photoPanelRanking, onRankPhotoPanels, onPhotoPanelContextChanged, photoPanelSuggestionsEnabled,
                    windowWidth = maxWidth, windowHeight = maxHeight,
                )
            } else {
                CraftVideoWorkspaceScreen(
                    state, onAction, Modifier, onAssistant, handleBack,
                    timelinePanelRanking, onRankTimelinePanels, onTimelinePanelContextChanged, timelinePanelSuggestionsEnabled,
                    side = craftUsesSideInspector(maxWidth, maxHeight),
                )
            }
        }
    }
}

@Composable
internal fun CraftWorkspaceStatus(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    AnimatedVisibility(
        visible = state.error != null || state.notice != null,
        enter = expandVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
            fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) +
            fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            state.error?.let { CraftErrorCard(it, state, onAction) }
            if (state.error == null) {
                state.notice?.let { Text(it, style = HearthType.caption, color = HearthColors.textSecondary) }
            }
        }
    }
}
