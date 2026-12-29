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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Only a same-document, in-place duplicate of the exact single selected native layer. */
fun photoLayerDuplicateIsValid(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean {
    if (params.keys != setOf("layer", "inPlace")) return false
    val id = target.layer.id
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0') || id.toULongOrNull() == null) return false
    val layer = params["layer"] as? JsonPrimitive ?: return false
    return !layer.isString && layer.content == id &&
        (params["inPlace"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
}

internal fun photoLayerDuplicateParameters(target: PhotoCraftLayerBlendTarget): JsonObject? {
    val layer = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    val result = buildJsonObject { put("layer", layer); put("inPlace", true) }
    return result.takeIf { photoLayerDuplicateIsValid(target, it) }
}

internal fun photoLayerDuplicateCanStage(state: CraftWorkspaceState): Boolean =
    state.photo && !state.busy && state.photoLayerBlendTarget != null &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() ||
            state.draftCount == 1 && state.stagedTools == setOf("layer.duplicate"))

@Composable
internal fun PhotoCraftLayerDuplicate(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    if (!state.photo) return
    val id = "layer.duplicate"
    val target = state.photoLayerBlendTarget
    val tool = state.tools.firstOrNull { it.id == id }
    val staged = id in state.stagedTools
    val enabled = photoLayerDuplicateCanStage(state) && tool?.enabled == true && tool.previewable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (target != null) {
            HearthButton(
                if (staged) state.text("Remove duplicate preview", "إزالة معاينة النسخة", "移除复制预览")
                else state.text("Duplicate layer", "نسخ الطبقة", "复制图层"),
                {
                    if (staged) onAction(CraftAction.RemoveDraft(id))
                    else photoLayerDuplicateParameters(target)?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                },
                enabled = if (staged) !state.busy else enabled,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
            Text(state.text("The duplicate appears in the layer list after Apply. Its preview may look unchanged.", "تظهر النسخة في قائمة الطبقات بعد التطبيق، وقد لا تبدو المعاينة مختلفة.", "应用后副本会显示在图层列表中；预览可能看起来没有变化。"), style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}
