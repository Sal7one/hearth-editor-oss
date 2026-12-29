package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.hearth.core.ui.*

@Composable
internal fun CraftPhotoDraftReview(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    onClose: () -> Unit,
) {
    val geometryGroup = state.photoLaneA != null && state.stagedTools.any { it in photoGeometryCommandIds }
    val geometryId = state.stagedTools.firstOrNull { it in photoGeometryCommandIds }
    val visibleItems = state.stagedTools.filter { id -> !(geometryGroup && id in photoGeometryCommandIds && id != geometryId) }
    Dialog(onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth(.94f).fillMaxHeight(.84f)
                .clip(HearthShapes.card)
                .background(HearthColors.surface1)
                .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.card)
                .padding(14.dp)
                .hearthTag("craft.photo.review"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.text("Review edits", "مراجعة التعديلات", "检查编辑"),
                    Modifier.weight(1f),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                Text(
                    "${visibleItems.size}",
                    Modifier
                        .clip(HearthShapes.pill)
                        .background(HearthColors.ember.copy(alpha = 0.18f))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                    style = HearthType.numeric,
                    color = HearthColors.ember,
                )
                HearthIconButton(HearthIconName.Close, state.text("Close review", "إغلاق المراجعة", "关闭检查"), onClose)
            }
            CraftPreviewPane(
                state.copy(selectedTool = null),
                onAction,
                Modifier.weight(.44f).fillMaxWidth().clip(HearthShapes.image),
            )
            Column(
                Modifier.weight(.56f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                visibleItems.forEachIndexed { idx, id ->
                    val geometry = geometryGroup && id in photoGeometryCommandIds
                    val label = when {
                        geometry -> state.text("Crop and orientation", "القص والاتجاه", "裁剪和方向")
                        id == "hearth.place" -> state.text("Place image", "وضع الصورة", "放置图像")
                        else -> state.tools.firstOrNull { it.id == id }?.title?.removeSuffix("…") ?: id
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(HearthShapes.image)
                            .background(HearthColors.surface2)
                            .border(1.dp, HearthColors.line.copy(alpha = 0.45f), HearthShapes.image)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(HearthColors.ember.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${idx + 1}", style = HearthType.numeric, color = HearthColors.ember)
                        }
                        Text(
                            label,
                            Modifier.weight(1f),
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        HearthIconButton(
                            HearthIconName.Remove,
                            state.text("Remove $label from the preview", "إزالة $label من المعاينة", "从预览中移除 $label"),
                            {
                                onAction(if (geometry) PhotoLaneAAction.ResetGeometry else CraftAction.RemoveDraft(id))
                            },
                            Modifier.size(34.dp),
                            enabled = !state.busy,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthButton(
                    state.text("Cancel all", "إلغاء الكل", "全部取消"),
                    {
                        onClose()
                        onAction(CraftAction.Cancel)
                    },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !state.busy,
                    compact = true,
                )
                HearthButton(
                    state.text("Apply", "تطبيق", "应用"),
                    {
                        onClose()
                        onAction(CraftAction.Apply)
                    },
                    enabled = craftCanApply(state),
                    compact = true,
                )
            }
        }
    }
}
