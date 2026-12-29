package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val deletableKinds = setOf("Pixel", "Group", "Adjustment", "Fill", "Type", "Shape", "Smart Object")

/** A single explicit layer or group; multi-target native commands are outside this panel. */
fun photoLayerDeleteIsValid(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean {
    val id = target.layer.id
    if (target.kind !in deletableKinds || params.keys != setOf("layer") ||
        id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0') || id.toULongOrNull() == null) return false
    val layer = params["layer"] as? JsonPrimitive ?: return false
    return !layer.isString && layer.content == id
}

internal fun photoLayerDeleteParameters(target: PhotoCraftLayerBlendTarget): JsonObject? {
    val layer = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    val result = buildJsonObject { put("layer", layer) }
    return result.takeIf { photoLayerDeleteIsValid(target, it) }
}

internal fun photoLayerDeleteCanStage(state: CraftWorkspaceState): Boolean =
    state.photo && !state.busy && state.layers.size > 1 && state.photoLayerBlendTarget?.let {
        it.kind in deletableKinds
    } == true && (state.draftCount == 0 && state.stagedTools.isEmpty() ||
        state.draftCount == 1 && state.stagedTools == setOf("layer.delete"))

/** The native preview renders without this layer; Apply commits and Cancel keeps it. */
@Composable
internal fun PhotoCraftLayerDelete(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    if (!state.photo) return
    val id = "layer.delete"
    val target = state.photoLayerBlendTarget
    val tool = state.tools.firstOrNull { it.id == id }
    val staged = id in state.stagedTools
    val enabled = photoLayerDeleteCanStage(state) && tool?.enabled == true && tool.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (target != null) {
            HearthButton(
                if (staged) state.text("Keep layer", "الإبقاء على الطبقة", "保留图层")
                else state.text("Preview removing layer", "معاينة إزالة الطبقة", "预览移除图层"),
                {
                    if (staged) onAction(CraftAction.RemoveDraft(id))
                    else photoLayerDeleteParameters(target)?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                },
                enabled = if (staged) !state.busy else enabled,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
            Text(state.text("Apply removes the layer; Cancel keeps it. Undo restores it, and original source assets stay in the project.", "يزيل التطبيق الطبقة ويحفظها الإلغاء. يعيد التراجع الطبقة وتبقى ملفات المصدر في المشروع.", "应用会移除图层，取消会保留；撤销可恢复，原始素材保留在项目中。"), style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}
