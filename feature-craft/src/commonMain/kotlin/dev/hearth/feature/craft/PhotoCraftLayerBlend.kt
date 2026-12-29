package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// PhotoCraft's blend.rs labels are also accepted by layer_params.rs's blend_from_str.
private val photoBlendGroups = listOf(
    listOf("Normal", "Dissolve"),
    listOf("Darken", "Multiply", "Color Burn", "Linear Burn", "Darker Color"),
    listOf("Lighten", "Screen", "Color Dodge", "Linear Dodge (Add)", "Lighter Color"),
    listOf("Overlay", "Soft Light", "Hard Light", "Vivid Light", "Linear Light", "Pin Light", "Hard Mix"),
    listOf("Difference", "Exclusion", "Subtract", "Divide"),
    listOf("Hue", "Saturation", "Color", "Luminosity"),
    listOf("Reflect", "Glow", "Negation", "XOR", "Color Burn (Paint.NET)", "Color Dodge (Paint.NET)"),
)
private val photoBlendModes = photoBlendGroups.flatten().toSet() + "Pass Through"

data class PhotoCraftLayerBlendTarget(
    val layer: PhotoCraftLayerTarget,
    val isGroup: Boolean,
    val blend: String,
    val kind: String = "",
)

/** Requires the same unique, selected active layer as the regular layer-properties inspector. */
fun photoCraftLayerBlendTarget(snapshot: JsonObject): PhotoCraftLayerBlendTarget? {
    val target = photoCraftLayerTarget(snapshot) ?: return null
    fun find(layers: JsonArray): List<JsonObject> = layers.flatMap { item ->
        val layer = item as? JsonObject ?: return@flatMap emptyList()
        val id = layer["id"] as? JsonPrimitive
        val self = if (id != null && !id.isString && id.content == target.id) listOf(layer) else emptyList()
        self + ((layer["children"] as? JsonArray)?.let(::find) ?: emptyList())
    }
    val layer = (snapshot["layers"] as? JsonArray)?.let(::find)?.singleOrNull() ?: return null
    val kind = (layer["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (kind !in setOf("Pixel", "Group", "Adjustment", "Fill", "Type", "Shape", "Smart Object")) return null
    val blend = (layer["blend"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (blend !in photoBlendModes || (blend == "Pass Through" && kind != "Group")) return null
    return PhotoCraftLayerBlendTarget(target, kind == "Group", blend, kind)
}

/** Fail closed for unknown properties or another target, while retaining visibility and opacity. */
internal fun photoLayerBlendValue(target: PhotoCraftLayerBlendTarget, params: JsonObject, pending: Boolean): String? {
    if (params.keys.any { it !in setOf("layer", "visible", "opacity", "blend") }) return null
    val properties = JsonObject(params.filterKeys { it != "blend" })
    if (photoLayerDraft(target.layer, properties, pending) == null) return null
    val value = params["blend"]
    val blend = if (value == null) target.blend else (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return blend.takeIf { it in photoBlendModes && (it != "Pass Through" || target.isGroup) }
}

internal fun photoLayerBlendUpdate(target: PhotoCraftLayerBlendTarget, params: JsonObject, pending: Boolean, blend: String): JsonObject? {
    if (photoLayerBlendValue(target, params, pending) == null || blend !in photoBlendModes || (blend == "Pass Through" && !target.isGroup)) return null
    val layer = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("layer", layer)
        put("blend", blend)
    }
}

/** Validate an explicit single-layer command against the latest inspected target before execution. */
fun photoLayerBlendPropsAreValid(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean =
    photoLayerBlendValue(target, params, pending = true) != null

/** True only when all represented properties equal the inspected committed layer. */
fun photoLayerBlendPropsAreUnchanged(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean =
    photoLayerBlendValue(target, params, pending = true) == target.blend &&
        photoLayerPropsAreUnchanged(target.layer, JsonObject(params.filterKeys { it != "blend" }))

@Composable
internal fun PhotoCraftLayerBlend(state: CraftWorkspaceState, target: PhotoCraftLayerBlendTarget?, onAction: (CraftAction) -> Unit) {
    val id = "layer.setProps"
    val pending = id in state.stagedTools
    val params = parseCraftParameters(state.parameters[id] ?: "{}")
    val value = if (target != null && params != null) photoLayerBlendValue(target, params, pending) else null
    val conflict = state.stagedTools.any { it != id && !it.startsWith("layer.layerStyle.") }
    val tool = state.tools.firstOrNull { it.id == id }
    val enabled = state.photo && !state.busy && !conflict && value != null && tool?.enabled == true && tool.previewable
    if (target == null || params == null || value == null) return
    var groupIndex by rememberSaveable(target.layer.id) {
        mutableIntStateOf(photoBlendGroups.indexOfFirst { value in it }.coerceAtLeast(0))
    }
    val quickBlends = listOf("Normal", "Multiply", "Screen", "Overlay", "Soft Light", "Hard Light", "Color", "Luminosity")
    val labels = listOf("Basic", "Darken", "Lighten", "Contrast", "Difference", "Color", "More")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("Blend · $value", "المزج · $value", "混合 · $value"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (target.isGroup) {
                HearthChoiceChip("Pass Through", value == "Pass Through", {
                    photoLayerBlendUpdate(target, params, pending, "Pass Through")?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                }, enabled = enabled)
            }
            quickBlends.forEach { blend ->
                HearthChoiceChip(blend, value == blend, {
                    photoLayerBlendUpdate(target, params, pending, blend)?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                }, enabled = enabled)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { index, label ->
                HearthChoiceChip(label, groupIndex == index, { groupIndex = index }, enabled = enabled)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            photoBlendGroups[groupIndex.coerceIn(photoBlendGroups.indices)].forEach { blend ->
                HearthChoiceChip(blend, value == blend, {
                    photoLayerBlendUpdate(target, params, pending, blend)?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                }, enabled = enabled)
            }
        }
        Text(state.text("Blend previews with the current layer opacity. Apply saves all staged changes.", "تُعاين طريقة المزج مع عتامة الطبقة الحالية. يحفظ التطبيق جميع التغييرات المؤقتة.", "混合模式与当前图层不透明度一起预览。应用会保存所有暂存更改。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
