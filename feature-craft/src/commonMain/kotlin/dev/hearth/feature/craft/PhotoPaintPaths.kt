package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlinx.serialization.json.*

internal const val PHOTO_OUTLINE_FILL = "paint.outlineFill"
internal const val PHOTO_ADJUSTMENT_BRUSH = "paint.adjustmentBrush"
internal val photoPaintPathCommands = setOf(PHOTO_OUTLINE_FILL, PHOTO_ADJUSTMENT_BRUSH)

private val outlineKeys = listOf(
    "style", "color", "opacity", "source", "sampleLayer", "strokeWidth", "strokeLocation",
    "strokeColor", "feather", "antiAlias", "mode", "erase", "newLayer",
)
private val adjustmentBrushKeys = listOf("kind", "subtract", "size", "hardness", "opacity", "flow", "smoothing")

// Points belong to an individual gesture. Never replay old paths or conflicting object-selection inputs.
internal fun photoPaintPathSettings(id: String, input: JsonObject?): JsonObject {
    val adjustment = id == PHOTO_ADJUSTMENT_BRUSH
    val defaults = if (adjustment) buildJsonObject {
        put("kind", "light"); put("size", 80); put("hardness", 0.75); put("opacity", 1)
        put("flow", 1); put("smoothing", 0.1)
    } else buildJsonObject {
        put("color", "#ff6b35"); put("opacity", 100); put("style", "fill"); put("antiAlias", true)
        put("strokeColor", "#ffffff"); put("newLayer", true)
    }
    val keys = if (adjustment) adjustmentBrushKeys else outlineKeys
    val settings = (defaults + input.orEmpty().filterKeys { it in keys }).toMutableMap()
    if (!adjustment && ((settings["erase"] as? JsonPrimitive)?.booleanOrNull == true ||
            (settings["mode"] as? JsonPrimitive)?.content == "clear")) settings["newLayer"] = JsonPrimitive(false)
    return JsonObject(settings)
}

internal fun photoPaintPathPayload(id: String, input: JsonObject?, points: List<Offset>): JsonObject? {
    if (id !in photoPaintPathCommands || points.isEmpty() || (id == PHOTO_OUTLINE_FILL && points.size < 3)) return null
    return buildJsonObject {
        photoPaintPathSettings(id, input).forEach { (key, value) -> put(key, value) }
        putJsonArray("points") { points.forEach { addJsonArray { add(it.x); add(it.y) } } }
    }
}

@Composable
internal fun PhotoPaintPathActions(state: CraftWorkspaceState, available: Set<String>, onAction: (CraftAction) -> Unit) {
    if (photoPaintPathCommands.none { it in available }) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (id in photoPaintPathCommands) {
            if (id !in available) continue
            val title = if (id == PHOTO_OUTLINE_FILL) state.text("Outline fill", "تعبئة المسار", "轮廓填充")
            else state.text("Adjustment brush", "فرشاة الضبط", "调整画笔")
            HearthChoiceChip(title, false, { onAction(CraftAction.SelectTool(id)) },
                enabled = !state.busy && state.canvasGeometryStable)
        }
    }
}

@Composable
internal fun PhotoPaintPathControls(
    state: CraftWorkspaceState,
    id: String,
    raw: JsonObject,
    hints: List<CraftParameter>,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val adjustment = id == PHOTO_ADJUSTMENT_BRUSH
    val settings = remember(raw, id) { photoPaintPathSettings(id, raw) }
    val keys = if (adjustment) adjustmentBrushKeys else outlineKeys
    val style = (settings["style"] as? JsonPrimitive)?.content
    Text(
        if (adjustment) state.text("Paint an adjustment onto a mask. Select its layer to refine it.",
            "ارسم التعديل على قناع. حدد طبقته لتحسينه.", "在蒙版上绘制调整。选择相应图层以微调。")
        else state.text("Trace a shape on the photo. Lift to close the outline.",
            "ارسم شكلاً على الصورة وارفع إصبعك لإغلاق المسار.", "描绘形状，松手后自动闭合轮廓。"),
        style = HearthType.caption, color = HearthColors.textSecondary,
    )
    keys.forEach { key ->
        if (key.startsWith("stroke") && style == "fill") return@forEach
        if (key == "sampleLayer" && (settings["source"] as? JsonPrimitive)?.content != "average") return@forEach
        val hint = hints.firstOrNull { it.key == key } ?: return@forEach
        val field = when {
            adjustment && key == "size" -> hint.copy(kind = CraftParameterKind.NUMBER, min = 1.0, max = 5000.0, integral = true)
            adjustment && key in setOf("hardness", "opacity", "flow", "smoothing") -> hint.copy(integral = false)
            key == "mode" -> hint.copy(kind = CraftParameterKind.ENUM, options = listOf("normal", "multiply", "screen", "overlay", "behind"))
            else -> hint
        }
        val erasing = (settings["erase"] as? JsonPrimitive)?.booleanOrNull == true
        CraftParameterField(field, settings[key] ?: field.default, enabled && !(key == "newLayer" && erasing)) { value ->
            val next = parseCraftParameters(updateCraftParameter(settings.toString(), key, value))
            onAction(CraftAction.Parameters(id, photoPaintPathSettings(id, next).toString()))
        }
    }
}
