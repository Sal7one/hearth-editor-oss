package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A typed candidate always specifies one numeric layer, never an implicit multi-selection. */
internal fun photoLayerRenameName(target: PhotoCraftLayerBlendTarget, params: JsonObject): String? {
    if (params.keys != setOf("layer", "name")) return null
    val layer = params["layer"] as? JsonPrimitive ?: return null
    if (layer.isString || layer.content != target.layer.id) return null
    val id = target.layer.id
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0') || id.toULongOrNull() == null) return null
    val name = (params["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (name.encodeToByteArray().size > 256 || name.any { it.code < 0x20 || it.code == 0x7f }) return null
    return name
}

/** Blank is allowed while typing, but must invalidate the previous preview and cannot commit. */
fun photoLayerRenameIsValid(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean =
    photoLayerRenameName(target, params)?.isNotBlank() == true

fun photoLayerRenameIsNeutral(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean =
    photoLayerRenameIsValid(target, params) && photoLayerRenameName(target, params) == target.layer.name

internal fun photoLayerRenameParameters(target: PhotoCraftLayerBlendTarget, name: String): JsonObject? {
    val layer = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    val params = buildJsonObject { put("layer", layer); put("name", name) }
    return params.takeIf { photoLayerRenameName(target, it) != null }
}

internal fun photoLayerRenameCanStage(state: CraftWorkspaceState): Boolean =
    state.photo && !state.busy && state.photoLayerBlendTarget != null &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() ||
            state.draftCount == 1 && state.stagedTools == setOf("layer.renameLayer"))

/** Text is a draft until Apply; image pixels do not indicate a proposed name. */
@Composable
internal fun PhotoCraftLayerRename(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    if (!state.photo) return
    val id = "layer.renameLayer"
    val target = state.photoLayerBlendTarget
    val tool = state.tools.firstOrNull { it.id == id }
    val raw = state.parameters[id]
    val params = if (raw == null && target != null) photoLayerRenameParameters(target, target.layer.name)
        else raw?.let(::parseCraftParameters)
    val name = if (target != null && params != null) photoLayerRenameName(target, params) else null
    val enabled = photoLayerRenameCanStage(state) && tool?.enabled == true && tool.previewable && name != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (target == null || params == null || name == null) {
            Text(state.text("Select one layer and review any custom rename parameters.", "اختر طبقة واحدة وراجع معاملات إعادة التسمية المخصصة.", "请选择一个图层并检查自定义重命名参数。"), style = HearthType.caption, color = HearthColors.textSecondary)
            return@Column
        }
        HearthTextField(
            name,
            { text -> photoLayerRenameParameters(target, text)?.let { onAction(CraftAction.Parameters(id, it.toString())) } },
            state.text("Layer name", "اسم الطبقة", "图层名称"), Modifier.fillMaxWidth(),
            enabled = enabled,
            error = if (name.isBlank()) state.text("Enter a name", "أدخل اسماً", "请输入名称") else null,
        )
        Text(state.text("The proposed name is shown here; the layer list changes after Apply. Cancel discards it.", "يظهر الاسم المقترح هنا؛ تتغير قائمة الطبقات بعد التطبيق، وتلغيه الإلغاء.", "此处显示拟定名称；应用后图层列表才会更改。取消会放弃更改。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
