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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val brushRanges = mapOf("size" to (0.5..5000.0), "hardness" to (0.0..1.0), "opacity" to (0.0..1.0), "flow" to (0.0..1.0))
private val brushOverrideKeys = brushRanges.keys + setOf("color", "erase")
private val brushKeys = brushOverrideKeys + setOf("fill", "mode", "zoom")
private val brushColors = listOf("#000000", "#ffffff", "#ff3333", "#ffbc42", "#52c97f", "#4e8cff", "#d55fbc")

/** Null overrides deliberately mean PhotoCraft's current brush setting, not a guessed default. */
internal fun photoBrushParametersAreSimple(params: JsonObject): Boolean {
    if (params.keys.any { it !in brushKeys }) return false
    for ((key, range) in brushRanges) {
        val item = params[key] ?: continue
        val value = (item as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return false
        if (!value.isFinite() || value !in range) return false
    }
    params["erase"]?.let { if ((it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull == null) return false }
    params["fill"]?.let { if ((it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull != false) return false }
    params["mode"]?.let { if ((it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content != "normal") return false }
    params["zoom"]?.let {
        val zoom = (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: return false
        if (!zoom.isFinite() || zoom <= 0.0) return false
    }
    params["color"]?.let {
        val color = (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return false
        if (color !in brushColors) return false
    }
    return true
}

internal fun photoBrushOverride(params: JsonObject, key: String, value: JsonPrimitive?): JsonObject? {
    if (!photoBrushParametersAreSimple(params) || key !in brushOverrideKeys) return null
    val result = buildJsonObject {
        params.forEach { (name, old) -> if (name != key) put(name, old) }
        if (value != null) put(key, value)
    }
    return result.takeIf(::photoBrushParametersAreSimple)
}

/** Changes configure future strokes only; existing staged strokes keep their captured settings. */
@Composable
internal fun PhotoCraftBrush(state: CraftWorkspaceState, tool: CraftTool, onAction: (CraftAction) -> Unit) {
    if (!state.photo || tool.id != "paint.stroke") return
    val params = parseCraftParameters(state.parameters[tool.id] ?: craftDefaultParameters(tool.parameters))
    val simple = params != null && photoBrushParametersAreSimple(params)
    val enabled = !state.busy && state.canvasGeometryStable && tool.enabled && tool.previewable && simple &&
        "type.create" !in state.stagedTools && "layer.setProps" !in state.stagedTools
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!simple || params == null) {
            Text(state.text("This brush has advanced settings. Review them in Exact parameters.", "تحتوي هذه الفرشاة على إعدادات متقدمة. راجعها في المعاملات الدقيقة.", "画笔包含高级设置，请在精确参数中检查。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun set(key: String, value: JsonPrimitive?) {
            photoBrushOverride(params, key, value)?.let { onAction(CraftAction.Parameters(tool.id, it.toString())) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val erasing = (params["erase"] as? JsonPrimitive)?.booleanOrNull == true
            HearthChoiceChip(state.text("Brush", "فرشاة", "画笔"), !erasing, { set("erase", JsonPrimitive(false)) }, enabled = enabled)
            HearthChoiceChip(state.text("Eraser", "ممحاة", "橡皮擦"), erasing, { set("erase", JsonPrimitive(true)) }, enabled = enabled)
        }
        val labels = listOf(
            "size" to state.text("Size", "الحجم", "大小"),
            "hardness" to state.text("Hardness", "الصلابة", "硬度"),
            "opacity" to state.text("Opacity", "العتامة", "不透明度"),
            "flow" to state.text("Flow", "التدفق", "流量"),
        )
        labels.forEach { (key, label) ->
            val value = (params[key] as? JsonPrimitive)?.doubleOrNull
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, style = HearthType.label, color = HearthColors.textPrimary, modifier = Modifier.weight(1f))
                HearthChoiceChip(state.text("Brush default", "إعداد الفرشاة", "画笔默认"), value == null, { set(key, null) }, enabled = enabled)
                HearthChoiceChip(state.text("Custom", "مخصص", "自定义"), value != null, { set(key, JsonPrimitive(if (key == "size") 40.0 else 1.0)) }, enabled = enabled)
            }
            if (value != null) {
                val scale = if (key == "size") 1.0 else 100.0
                val max = if (key == "size") if (value > 500.0) 5000f else 500f else 100f
                HearthRulerSlider((value * scale).toFloat(), { next -> set(key, JsonPrimitive(if (key == "size") next.toDouble().coerceAtLeast(0.5) else next.toDouble() / 100.0)) }, label,
                    if (key == "size") "${if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()} px" else "${(value * 100).roundToInt()}%", range = (if (key == "size") 0.5f else 0f)..max, step = if (key == "size") 0.5f else 1f, enabled = enabled)
            }
        }
        Text(state.text("Color", "اللون", "颜色"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val color = (params["color"] as? JsonPrimitive)?.content
            HearthChoiceChip(state.text("Foreground", "اللون الأمامي", "前景色"), color == null, { set("color", null) }, enabled = enabled)
            brushColors.forEach { option -> HearthChoiceChip(option, option == color, { set("color", JsonPrimitive(option)) }, enabled = enabled) }
        }
        Text(state.text("Settings affect new strokes. Draw on the image to preview; Apply saves the staged strokes.", "تسري الإعدادات على الخطوط الجديدة. ارسم للمعاينة؛ يحفظ التطبيق الخطوط المؤقتة.", "设置影响新笔画。请在图像上绘制预览；应用会保存暂存笔画。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
