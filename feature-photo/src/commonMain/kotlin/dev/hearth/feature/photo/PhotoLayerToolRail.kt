package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayerKind

/**
 * Move, Brush, Erase and Select are canvas tools (selected until tapped again). Mask previews a
 * mask choice or, when the saved layer has one, switches Brush/Erase to editing it. Adjust opens
 * the base photo's adjustments. A tool that cannot act on the selection is disabled rather than
 * accepting input it would ignore.
 */
@Composable
internal fun PhotoLayerToolRail(
    state: PhotoState,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    val layer = session.selected
    val idle = !state.busy
    fun toggle(tool: LayerTool) =
        session.setTool(if (session.tool == tool) LayerTool.NONE else tool)
    val canStroke =
        layer != null &&
            session.draftKind != LayerDraftKind.MASK &&
            strokeTarget(layer, session.maskEditing) != null
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HearthToolItem(
            HearthIconName.Move,
            state.text("Move", "تحريك", "移动"),
            { toggle(LayerTool.MOVE) },
            Modifier.hearthTag("photo.layer.tool.move"),
            selected = session.tool == LayerTool.MOVE,
            enabled = idle && layer != null && layer.kind != PhotoLayerKind.PAINT,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
        HearthToolItem(
            HearthIconName.Brush,
            state.text("Brush", "فرشاة", "画笔"),
            { toggle(LayerTool.BRUSH) },
            Modifier.hearthTag("photo.layer.tool.brush"),
            selected = session.tool == LayerTool.BRUSH,
            enabled = idle && canStroke,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
        HearthToolItem(
            HearthIconName.Erase,
            state.text("Erase", "ممحاة", "擦除"),
            { toggle(LayerTool.ERASE) },
            Modifier.hearthTag("photo.layer.tool.erase"),
            selected = session.tool == LayerTool.ERASE,
            enabled = idle && canStroke,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
        HearthToolItem(
            HearthIconName.Select,
            state.text("Select", "تحديد", "选择"),
            { toggle(LayerTool.SELECT) },
            Modifier.hearthTag("photo.layer.tool.select"),
            selected = session.tool == LayerTool.SELECT,
            enabled = idle && layer != null,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
        HearthToolItem(
            HearthIconName.Mask,
            state.text("Mask", "قناع", "蒙版"),
            {
                val current = session.selected ?: return@HearthToolItem
                if (current.masked) session.setMaskEditing(!session.maskEditing)
                else {
                    session.setMaskEditing(true)
                    onAction(PhotoAction.ChangeLayer(maskCommand(current)))
                }
            },
            Modifier.hearthTag("photo.layer.tool.mask"),
            selected = session.maskEditing,
            enabled = idle && layer != null,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
        HearthToolItem(
            HearthIconName.Adjust,
            state.text("Adjust", "ضبط", "调整"),
            { onAction(PhotoAction.Page(PhotoPage.EDITOR)) },
            Modifier.hearthTag("photo.layer.tool.adjust"),
            enabled = idle,
            minWidth = 56.dp,
            iconSize = 44.dp,
        )
    }
}
