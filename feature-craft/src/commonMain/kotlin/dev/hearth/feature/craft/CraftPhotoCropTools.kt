package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthIconName

@Composable
internal fun CraftPhotoCropTools(
    state: CraftWorkspaceState,
    selected: String?,
    onAction: (CraftAction) -> Unit,
) {
    val resizeCommand = "image.imageSize"
    val canvasSizeCommand = "image.canvasSize"
    val perspectiveCommand = "image.perspectiveCrop"
    val warpCommand = "edit.transform.warp"
    val hasResize = state.tools.any { it.id == resizeCommand }
    val hasCanvasSize = state.tools.any { it.id == canvasSizeCommand && it.enabled }
    val hasPerspective = state.tools.any { it.id == perspectiveCommand && it.enabled }
    val hasWarp = state.tools.any { it.id == warpCommand && it.enabled }
    if (selected == PHOTO_CROP_COMMAND || selected == null) {
        PhotoCropPanel(
            state,
            onAction,
            onOpenResize = if (hasResize) ({ onAction(CraftAction.SelectTool(resizeCommand)) }) else null,
            onOpenCanvasSize = if (hasCanvasSize) ({ onAction(CraftAction.SelectTool(canvasSizeCommand)) }) else null,
            onOpenPerspective = if (hasPerspective) ({ onAction(CraftAction.SelectTool(perspectiveCommand)) }) else null,
            onOpenWarp = if (hasWarp) ({ onAction(CraftAction.SelectTool(warpCommand)) }) else null,
        )
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthButton(
                state.text("Back to crop", "العودة إلى القص", "返回裁剪"),
                { onAction(CraftAction.SelectTool(PHOTO_CROP_COMMAND)) },
                icon = HearthIconName.Back,
                variant = HearthButtonVariant.Quiet,
                compact = true,
                enabled = !state.busy,
            )
        }
        CraftCommandForm(state, onAction, showTitle = false)
    }
}
