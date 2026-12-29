package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import kotlin.math.roundToInt

/**
 * One saved layer. Tapping selects it for the controls and canvas tools; the handle drags it to a
 * new preview position; Show/Hide previews a choice. Remove requires an explicit confirmation.
 */
@Composable
internal fun PhotoLayerRow(
    state: PhotoState,
    layer: PhotoLayer,
    topFirstIndex: Int,
    count: Int,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    val name = state.layerName(layer)
    val kind = state.layerKindLabel(layer)
    val blend = state.blendLabel(layer.blend)
    val opacity = "${layer.opacityPercent}%"
    val masked = if (layer.masked) state.text("masked", "بقناع", "有蒙版") else null
    val visibility =
        if (layer.visible) state.text("visible", "مرئية", "可见")
        else state.text("hidden", "مخفية", "已隐藏")
    val chosen = session.selected?.id == layer.id
    var rowHeight by remember { mutableIntStateOf(1) }
    var drag by remember { mutableFloatStateOf(0f) }
    var confirmRemoval by remember(layer.id) { mutableStateOf(false) }
    val latestState by rememberUpdatedState(state)
    val latestLayer by rememberUpdatedState(layer)
    fun reorderTo(target: Int) {
        latestState.reorderCommand(latestLayer, target)?.let {
            onAction(PhotoAction.ChangeLayer(it))
        }
    }
    val up = state.text("Move layer up", "نقل الطبقة للأعلى", "上移图层")
    val down = state.text("Move layer down", "نقل الطبقة للأسفل", "下移图层")
    Surface(
        color = if (chosen) HearthColors.surface4 else HearthColors.surface3,
        shape = HearthShapes.field,
        border =
            BorderStroke(
                if (chosen) 2.dp else 1.dp,
                if (chosen) HearthColors.ember else HearthColors.line,
            ),
        modifier =
            Modifier.fillMaxWidth()
                .onSizeChanged { rowHeight = maxOf(1, it.height) }
                .graphicsLayer { translationY = drag }
                .semantics {
                    selected = chosen
                    customActions =
                        listOfNotNull(
                            CustomAccessibilityAction(up) {
                                    reorderTo(topFirstIndex - 1)
                                    true
                                }
                                .takeIf { topFirstIndex > 0 && !state.busy },
                            CustomAccessibilityAction(down) {
                                    reorderTo(topFirstIndex + 1)
                                    true
                                }
                                .takeIf { topFirstIndex < count - 1 && !state.busy },
                        )
                }
                .clickable(enabled = !state.busy) { session.select(layer.id) },
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(44.dp)
                    .clip(HearthShapes.image)
                    .background(HearthColors.surface4)
                    .semantics {
                        contentDescription =
                            state.text("Drag to reorder", "اسحب لإعادة الترتيب", "拖动以重新排序")
                    }
                    .pointerInput(layer.id, topFirstIndex, state.busy) {
                        if (state.busy) return@pointerInput
                        detectVerticalDragGestures(
                            onDragEnd = {
                                val steps = (drag / rowHeight).roundToInt()
                                drag = 0f
                                if (steps != 0) reorderTo(topFirstIndex + steps)
                            },
                            onDragCancel = { drag = 0f },
                        ) { change, amount ->
                            change.consume()
                            drag += amount
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                HearthIcon(
                    when (layer.kind) {
                        PhotoLayerKind.IMAGE -> HearthIconName.Photo
                        PhotoLayerKind.TEXT -> HearthIconName.Text
                        PhotoLayerKind.PAINT -> HearthIconName.Brush
                    },
                    null,
                    tint = HearthColors.textSecondary,
                )
            }
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) {
                    contentDescription =
                        listOfNotNull(name, kind, blend, opacity, masked, visibility)
                            .joinToString(", ")
                }
            ) {
                Text(
                    name,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                            kind,
                            blend,
                            opacity,
                            masked,
                            visibility.takeUnless { layer.visible },
                        )
                        .joinToString(" · "),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            HearthIconButton(
                if (layer.visible) HearthIconName.Visible else HearthIconName.Hidden,
                if (layer.visible) state.text("Hide layer", "إخفاء الطبقة", "隐藏图层")
                else state.text("Show layer", "إظهار الطبقة", "显示图层"),
                { onAction(PhotoAction.ChangeLayer(visibilityCommand(layer))) },
                Modifier.hearthTag("photo.layer.visibility"),
                enabled = !state.busy,
                selected = !layer.visible,
            )
            HearthIconButton(
                HearthIconName.Delete,
                state.text("Remove layer", "إزالة الطبقة", "移除图层"),
                { confirmRemoval = true },
                Modifier.hearthTag("photo.layer.remove"),
                enabled = !state.busy && !session.draftDirty,
            )
        }
    }
    if (confirmRemoval && !session.draftDirty)
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            containerColor = HearthColors.surface2,
            titleContentColor = HearthColors.textPrimary,
            textContentColor = HearthColors.textSecondary,
            title = {
                Text(state.text("Delete layer?", "حذف الطبقة؟", "删除图层？"), style = HearthType.title)
            },
            text = {
                Text(
                    state.text(
                        "Preview this photo without $name. Apply saves the removal; Cancel restores the layer.",
                        "عاين الصورة بدون $name. التطبيق يحفظ الإزالة والإلغاء يعيد الطبقة.",
                        "预览移除 $name 后的照片。应用才会保存移除，取消可恢复图层。",
                    )
                )
            },
            confirmButton = {
                HearthButton(
                    state.text("Preview removal", "معاينة الإزالة", "预览移除"),
                    {
                        confirmRemoval = false
                        onAction(PhotoAction.ChangeLayer(removeCommand(layer)))
                    },
                    Modifier.hearthTag("photo.layer.remove.confirm"),
                    enabled = !state.busy,
                    compact = true,
                )
            },
            dismissButton = {
                HearthButton(
                    state.text("Cancel", "إلغاء", "取消"),
                    { confirmRemoval = false },
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            },
        )
}
