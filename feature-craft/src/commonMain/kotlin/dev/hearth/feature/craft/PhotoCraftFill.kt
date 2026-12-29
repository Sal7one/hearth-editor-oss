package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val fillKeys = setOf("layer", "contents", "color", "mode", "opacity", "preserveTransparency", "target")
private val fillColors = listOf("#000000", "#ffffff", "#ff3333", "#ffbc42", "#52c97f", "#4e8cff", "#d55fbc")

/** Restrict this panel to an exact, single pixel layer with explicit opaque RGB paint. */
fun photoFillIsValid(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean {
    if (target.kind != "Pixel" || params.keys.any { it !in fillKeys }) return false
    val id = target.layer.id
    if (id.isEmpty() || id.any { it !in '0'..'9' } || (id.length > 1 && id[0] == '0') || id.toULongOrNull() == null) return false
    val layer = params["layer"] as? JsonPrimitive ?: return false
    if (layer.isString || layer.content != id) return false
    fun text(key: String) = (params[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (text("contents") != "color" || text("target") != "pixels" || text("mode") != "normal") return false
    if (text("color")?.matches(Regex("#[0-9a-fA-F]{6}")) != true) return false
    val opacity = (params["opacity"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return false
    if (!opacity.isFinite() || opacity !in 0.0..100.0) return false
    if ((params["preserveTransparency"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == null) return false
    return true
}

fun photoFillIsNeutral(target: PhotoCraftLayerBlendTarget, params: JsonObject): Boolean =
    photoFillIsValid(target, params) && (params["opacity"] as JsonPrimitive).doubleOrNull == 0.0

internal fun photoFillDefaults(target: PhotoCraftLayerBlendTarget): JsonObject? {
    val id = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    val params = buildJsonObject {
        put("layer", id)
        put("contents", "color")
        put("color", "#ffffff")
        put("mode", "normal")
        put("opacity", 0)
        put("preserveTransparency", false)
        put("target", "pixels")
    }
    return params.takeIf { photoFillIsValid(target, it) }
}

internal fun photoFillUpdate(target: PhotoCraftLayerBlendTarget, params: JsonObject, key: String, value: JsonElement): JsonObject? {
    if (!photoFillIsValid(target, params) || key !in setOf("color", "opacity", "preserveTransparency")) return null
    val updated = buildJsonObject {
        params.forEach { (name, old) -> if (name != key) put(name, old) }
        put(key, value)
    }
    return updated.takeIf { photoFillIsValid(target, it) }
}

/** A zero-effect configuration may follow a newly selected pixel layer without losing its color. */
internal fun photoFillRebaseNeutral(target: PhotoCraftLayerBlendTarget, params: JsonObject): JsonObject? {
    val previousId = (params["layer"] as? JsonPrimitive)?.takeUnless { it.isString }?.content ?: return null
    val previous = target.copy(layer = target.layer.copy(id = previousId))
    if (!photoFillIsNeutral(previous, params)) return null
    val nextId = runCatching { Json.parseToJsonElement(target.layer.id) }.getOrNull() ?: return null
    val next = buildJsonObject {
        params.forEach { (key, value) -> if (key != "layer") put(key, value) }
        put("layer", nextId)
    }
    return next.takeIf { photoFillIsValid(target, it) }
}

internal fun photoFillCanStage(state: CraftWorkspaceState): Boolean =
    state.photo && !state.busy && state.canvasGeometryStable && state.photoLayerBlendTarget?.kind == "Pixel" &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() || state.draftCount == 1 && state.stagedTools == setOf("edit.fill"))

/** Zero opacity starts as no change; any nonzero change previews until Apply or Cancel. */
@Composable
internal fun PhotoCraftFill(state: CraftWorkspaceState, tool: CraftTool, onAction: (CraftAction) -> Unit) {
    if (!state.photo || tool.id != "edit.fill") return
    val target = state.photoLayerBlendTarget
    val raw = state.parameters[tool.id]
    val parsed = if (raw == null && target != null) photoFillDefaults(target) else raw?.let(::parseCraftParameters)
    val params = if (target != null && parsed != null && state.draftCount == 0 && state.stagedTools.isEmpty())
        photoFillRebaseNeutral(target, parsed) ?: parsed else parsed
    val valid = target != null && params != null && photoFillIsValid(target, params)
    val enabled = photoFillCanStage(state) && tool.enabled && tool.previewable && valid
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!valid || target == null || params == null) {
            Text(state.text("Select one pixel layer and review custom fill settings in Exact parameters.", "اختر طبقة بكسلات واحدة وراجع إعدادات التعبئة المخصصة في المعاملات الدقيقة.", "请选择一个像素图层，并在精确参数中检查自定义填充设置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        if (!photoFillCanStage(state))
            Text(state.text("Apply or cancel other changes before using Fill.", "طبّق التغييرات الأخرى أو ألغِها قبل استخدام التعبئة.", "使用填充之前，请先应用或取消其他更改。"), style = HearthType.caption, color = HearthColors.textSecondary)
        fun update(key: String, value: JsonElement) {
            photoFillUpdate(target, params, key, value)?.let { onAction(CraftAction.Parameters(tool.id, it.toString())) }
        }
        val color = (params["color"] as JsonPrimitive).content
        Text(state.text("Fill color", "لون التعبئة", "填充颜色"), style = HearthType.label, color = HearthColors.textPrimary)
        PhotoColorSwatchRow(
            selectedHex = color,
            enabled = enabled,
            onSelect = { value -> update("color", JsonPrimitive(value)) },
        )
        val opacity = (params["opacity"] as JsonPrimitive).doubleOrNull!!.toFloat()
        HearthRulerSlider(opacity, { update("opacity", JsonPrimitive(it.toDouble())) }, state.text("Opacity", "العتامة", "不透明度"), "${opacity.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled)
        val preserve = (params["preserveTransparency"] as JsonPrimitive).booleanOrNull == true
        HearthChoiceChip(state.text("Preserve transparency", "الحفاظ على الشفافية", "保留透明度"), preserve, { update("preserveTransparency", JsonPrimitive(!preserve)) }, enabled = enabled)
        Text(state.text("The current selection limits the fill. Drag opacity to preview; Apply saves it and Cancel discards it.", "يحد التحديد الحالي مساحة التعبئة. اسحب العتامة للمعاينة؛ يحفظ التطبيق التغيير وتلغيه الإلغاء.", "当前选区限制填充区域。拖动不透明度预览，应用保存，取消放弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
