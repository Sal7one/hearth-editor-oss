package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.json.*

/** Null means the native channel/mask state is unsupported or incomplete. */
data class PhotoCraftSelectionContext(val hasSelection: Boolean)

fun photoCraftSelectionContext(snapshot: JsonObject): PhotoCraftSelectionContext? {
    fun flag(obj: JsonObject, key: String) =
        (obj[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    val selected = flag(snapshot, "hasSelection") ?: return null
    if (flag(snapshot, "quickMask") != false || snapshot["layerMaskView"] !is JsonNull) return null
    val channels = snapshot["channels"] as? JsonObject ?: return null
    if (flag(channels, "compositeVisible") != true) return null
    val target = channels["target"] as? JsonObject ?: return null
    if (target.keys != setOf("kind") || (target["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content != "composite") return null
    return PhotoCraftSelectionContext(selected)
}

internal fun photoSelectionActionAllowed(state: CraftWorkspaceState, id: String): Boolean {
    val context = state.photoSelectionContext ?: return false
    if (!state.photo || state.busy || state.previewBusy || state.draftCount != 0 || !state.canvasGeometryStable) return false
    if (id !in setOf("select.all", "select.deselect") || (id == "select.deselect" && !context.hasSelection)) return false
    return state.tools.singleOrNull { it.id == id }?.let { it.enabled && it.previewable } == true
}

@Composable
internal fun PhotoCraftSelectionActions(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Selection", "التحديد", "选区"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(state.text("Select all", "تحديد الكل", "全选"), { onAction(CraftAction.Stage("select.all")) },
                enabled = photoSelectionActionAllowed(state, "select.all"), compact = true)
            HearthButton(state.text("Deselect", "إلغاء التحديد", "取消选区"), { onAction(CraftAction.Stage("select.deselect")) },
                enabled = photoSelectionActionAllowed(state, "select.deselect"), compact = true)
        }
        Text(state.text("Review the selection state, then Apply or Cancel. Pixel appearance does not change.",
            "راجع حالة التحديد ثم طبّق أو ألغِ. لا يتغير مظهر الصورة.", "检查选区状态后应用或取消；像素外观不会改变。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        if (state.photoSelectionContext == null)
            Text(state.text("Selection actions require the composite view with quick mask off.", "تتطلب إجراءات التحديد العرض المركب وإيقاف القناع السريع.", "选区操作需要复合视图且关闭快速蒙版。"),
                style = HearthType.caption, color = HearthColors.textSecondary)
    }
}

/** Full-canvas outline indicates the known selection result, not changed image pixels. */
@Composable
internal fun PhotoCraftSelectionActionPreview(state: CraftWorkspaceState, modifier: Modifier = Modifier) {
    val staged = state.stagedTools.singleOrNull()
    if (!state.photo || !state.previewReady || state.previewBusy || state.draftCount != 1 ||
        !state.canvasGeometryStable || staged !in setOf("select.all", "select.deselect")) return
    val image = state.image ?: return
    if (state.width <= 0 || state.height <= 0 || abs(image.width.toFloat() / image.height - state.width.toFloat() / state.height) >= .01f) return
    Box(modifier) {
        if (staged == "select.all") Canvas(Modifier.fillMaxSize()) {
            val scale = min(size.width / state.width, size.height / state.height)
            val size = Size(state.width * scale, state.height * scale)
            val origin = Offset((this.size.width - size.width) / 2, (this.size.height - size.height) / 2)
            drawRect(Color.Black, origin, size, style = Stroke(width = 4.dp.toPx()))
            drawRect(Color.White, origin, size, style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))))
        }
        Text(if (staged == "select.all") state.text("Full canvas selected · preview", "تحديد كامل اللوحة · معاينة", "全画布已选中 · 预览")
            else state.text("Selection cleared · preview", "أُلغي التحديد · معاينة", "选区已清除 · 预览"),
            Modifier.align(Alignment.TopStart).padding(8.dp).background(HearthColors.background.copy(alpha = .8f), HearthShapes.field).padding(horizontal = 6.dp, vertical = 2.dp),
            style = HearthType.caption, color = HearthColors.textPrimary)
    }
}
