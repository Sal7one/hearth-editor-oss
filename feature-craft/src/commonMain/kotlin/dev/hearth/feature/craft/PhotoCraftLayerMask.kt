package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.*

const val PHOTO_MASK_REVEAL_ALL = "layer.layerMask.revealAll"
const val PHOTO_MASK_HIDE_ALL = "layer.layerMask.hideAll"
val photoMaskCommands = setOf(PHOTO_MASK_REVEAL_ALL, PHOTO_MASK_HIDE_ALL)
data class PhotoCraftLayerMaskContext(val target: PhotoCraftLayerBlendTarget)

/** Reject existing masks; PhotoCraft's add-mask command replaces them. */
fun photoCraftLayerMaskContext(snapshot: JsonObject): PhotoCraftLayerMaskContext? {
    if (photoCraftSelectionContext(snapshot) == null) return null
    val target = photoCraftLayerBlendTarget(snapshot)?.takeIf { it.kind == "Pixel" && !it.isGroup } ?: return null
    fun find(layers: JsonArray): List<JsonObject> = layers.flatMap { entry ->
        val layer = entry as? JsonObject ?: return@flatMap emptyList()
        val id = layer["id"] as? JsonPrimitive
        val matches = if (id != null && !id.isString && id.content == target.layer.id) listOf(layer) else emptyList()
        matches + ((layer["children"] as? JsonArray)?.let(::find) ?: emptyList())
    }
    val layer = (snapshot["layers"] as? JsonArray)?.let(::find)?.singleOrNull() ?: return null
    fun flag(key: String) = (layer[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    if (flag("hasMask") != false || flag("hearthAllLocked") != false) return null
    return PhotoCraftLayerMaskContext(target)
}

fun photoLayerMaskParametersValid(context: PhotoCraftLayerMaskContext, params: JsonObject): Boolean {
    val id = context.target.layer.id
    val value = params["layer"] as? JsonPrimitive ?: return false
    return params.keys == setOf("layer") && id.isNotEmpty() && id.all { it in '0'..'9' } &&
        (id.length == 1 || id.first() != '0') && id.toULongOrNull() != null && !value.isString && value.content == id
}

internal fun photoLayerMaskParameters(context: PhotoCraftLayerMaskContext): JsonObject? {
    val value = runCatching { Json.parseToJsonElement(context.target.layer.id) }.getOrNull() ?: return null
    return buildJsonObject { put("layer", value) }.takeIf { photoLayerMaskParametersValid(context, it) }
}

@Composable
internal fun PhotoCraftLayerMask(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    val context = state.photoLayerMaskContext
    if (!state.photo) return
    val staged = state.stagedTools.singleOrNull()?.takeIf { it in photoMaskCommands }
    val canStart = context != null && !state.busy && state.draftCount == 0 && state.stagedTools.isEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Layer mask", "قناع الطبقة", "图层蒙版"), style = HearthType.label, color = HearthColors.textPrimary)
        if (context == null) {
            Text(state.text("Select one unlocked pixel layer without a mask in composite view.", "اختر طبقة بكسل واحدة غير مقفلة وبدون قناع في العرض المركب.", "请在复合视图中选择一个未锁定且没有蒙版的像素图层。"), style = HearthType.caption, color = HearthColors.textSecondary)
        } else if (staged != null) {
            HearthButton(state.text("Remove mask preview", "إزالة معاينة القناع", "移除蒙版预览"), { onAction(CraftAction.RemoveDraft(staged)) }, enabled = !state.busy, variant = HearthButtonVariant.Quiet, compact = true)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in listOf(PHOTO_MASK_REVEAL_ALL to state.text("Reveal all", "إظهار الكل", "显示全部"), PHOTO_MASK_HIDE_ALL to state.text("Hide all", "إخفاء الكل", "隐藏全部"))) {
                    val tool = state.tools.singleOrNull { it.id == id }
                    HearthButton(label, { photoLayerMaskParameters(context)?.let { onAction(CraftAction.Parameters(id, it.toString())) } }, enabled = canStart && tool?.enabled == true && tool.previewable, variant = HearthButtonVariant.Quiet, compact = true)
                }
            }
        }
        Text(state.text("Preview a new mask on this layer. Apply saves it; Cancel keeps the layer unchanged. Existing masks are never replaced here.", "عاين قناعاً جديداً لهذه الطبقة. يحفظه التطبيق وتبقيه الإلغاء دون تغيير. لا تُستبدل الأقنعة الموجودة هنا.", "在此图层预览新蒙版。应用会保存，取消保持原状；这里不会替换已有蒙版。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
