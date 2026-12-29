package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** A single native key layer, separate from PhotoCraft's potentially multi-layer selection. */
data class PhotoCraftLayerTarget(
    val id: String,
    val name: String,
    val visible: Boolean,
    val opacity: Double,
)

private fun nativeLayerId(value: JsonElement?): String? {
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    val id = primitive.content
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0')) return null
    return id.takeIf { it.toULongOrNull() != null }
}

private fun nativeBoolean(value: JsonElement?): Boolean? =
    (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun nativeOpacity(value: JsonElement?): Double? =
    (value as? JsonPrimitive)
        ?.takeUnless { it.isString }
        ?.doubleOrNull
        ?.takeIf { it.isFinite() && it in 0.0..1.0 }

/** Parse `document.inspect` without assuming that `selected` means the active key layer. */
fun photoCraftLayerTarget(snapshot: JsonObject): PhotoCraftLayerTarget? {
    val active = nativeLayerId(snapshot["activeLayer"]) ?: return null
    val selected = snapshot["selectedLayers"] as? JsonArray ?: return null
    if (selected.size != 1 || nativeLayerId(selected.single()) != active) return null
    fun find(items: JsonArray): List<JsonObject> = items.flatMap { item ->
        val layer = item as? JsonObject ?: return@flatMap emptyList()
        val self = if (nativeLayerId(layer["id"]) == active) listOf(layer) else emptyList()
        self + ((layer["children"] as? JsonArray)?.let(::find) ?: emptyList())
    }
    val matches = (snapshot["layers"] as? JsonArray)?.let(::find) ?: return null
    val layer = matches.singleOrNull() ?: return null
    val name = (layer["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val visible = nativeBoolean(layer["visible"]) ?: return null
    val opacity = nativeOpacity(layer["opacity"]) ?: return null
    return PhotoCraftLayerTarget(active, name, visible, opacity)
}

internal data class PhotoLayerDraft(val visible: Boolean, val opacity: Double)

/** Unknown, multi-layer, malformed or stale-target drafts cannot be edited by these controls. */
internal fun photoLayerDraft(
    target: PhotoCraftLayerTarget,
    params: JsonObject,
    pending: Boolean,
    blendTarget: PhotoCraftLayerBlendTarget? = null,
): PhotoLayerDraft? {
    if (params.keys.any { it !in setOf("layer", "visible", "opacity", "blend") }) return null
    if ("blend" in params &&
        (blendTarget == null || blendTarget.layer != target ||
            photoLayerBlendValue(blendTarget, params, pending) == null)) return null
    val layer = params["layer"]
    if (layer != null && nativeLayerId(layer) != target.id) return null
    if (pending && layer == null) return null
    val visible =
        if (params.containsKey("visible")) nativeBoolean(params["visible"]) ?: return null
        else target.visible
    val opacity =
        if (params.containsKey("opacity")) nativeOpacity(params["opacity"]) ?: return null
        else target.opacity
    return PhotoLayerDraft(visible, opacity)
}

/** A no-op must match both committed properties and must have a valid, exact target. */
fun photoLayerPropsAreUnchanged(target: PhotoCraftLayerTarget, params: JsonObject): Boolean =
    photoLayerDraft(target, params, pending = true)?.let {
        it.visible == target.visible && it.opacity == target.opacity
    } == true

internal fun photoLayerPropertyUpdate(
    target: PhotoCraftLayerTarget,
    params: JsonObject,
    pending: Boolean,
    visible: Boolean? = null,
    opacityPercent: Int? = null,
    blendTarget: PhotoCraftLayerBlendTarget? = null,
): JsonObject? {
    if (photoLayerDraft(target, params, pending, blendTarget) == null) return null
    val id = runCatching { Json.parseToJsonElement(target.id) }.getOrNull() ?: return null
    if (nativeLayerId(id) != target.id) return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("layer", id)
        visible?.let { put("visible", it) }
        opacityPercent?.let { put("opacity", it.coerceIn(0, 100) / 100.0) }
    }
}

/** Draft-only; committing and canceling use the existing PhotoCraft workspace transaction. */
@Composable
internal fun PhotoCraftLayerProperties(
    state: CraftWorkspaceState,
    target: PhotoCraftLayerTarget?,
    onAction: (CraftAction) -> Unit,
    blendTarget: PhotoCraftLayerBlendTarget? = null,
) {
    val id = "layer.setProps"
    val tool = state.tools.firstOrNull { it.id == id }
    val pending = id in state.stagedTools
    val params = parseCraftParameters(state.parameters[id] ?: "{}")
    val conflicting =
        state.stagedTools.any { it != id && !it.startsWith("layer.layerStyle.") }
    val candidate =
        if (target != null && params != null) photoLayerDraft(target, params, pending, blendTarget) else null
    val enabled =
        state.photo &&
            !state.busy &&
            !conflicting &&
            target != null &&
            blendTarget != null &&
            candidate != null &&
            tool?.enabled == true &&
            tool?.previewable == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (target == null) {
            Text(
                state.text(
                    "Select one layer to edit its properties.",
                    "اختر طبقة واحدة لتعديل خصائصها.",
                    "选择一个图层以编辑属性。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            return@Column
        }
        if (conflicting || candidate == null || tool?.enabled != true || tool?.previewable != true) {
            Text(
                tool?.reason?.takeIf { it.isNotBlank() }
                    ?: state.text(
                        "Apply or cancel other layer changes, then review this layer.",
                        "طبّق تغييرات الطبقات الأخرى أو ألغِها ثم راجع هذه الطبقة.",
                        "应用或取消其他图层更改后，再检查此图层。",
                    ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        if (candidate != null && params != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Visible", "مرئية", "可见"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    candidate.visible,
                    { value ->
                        photoLayerPropertyUpdate(target, params, pending, visible = value, blendTarget = blendTarget)?.let {
                            onAction(CraftAction.Parameters(id, it.toString()))
                        }
                    },
                    enabled = enabled,
                )
            }
            HearthRulerSlider(
                (candidate.opacity * 100).toFloat(),
                { value ->
                    photoLayerPropertyUpdate(
                            target,
                            params,
                            pending,
                            opacityPercent = value.roundToInt(),
                            blendTarget = blendTarget,
                        )
                        ?.let { onAction(CraftAction.Parameters(id, it.toString())) }
                },
                state.text("Opacity", "العتامة", "不透明度"),
                "${(candidate.opacity * 100).roundToInt()}%",
                range = 0f..100f,
                step = 1f,
                enabled = enabled,
            )
        }
    }
}
