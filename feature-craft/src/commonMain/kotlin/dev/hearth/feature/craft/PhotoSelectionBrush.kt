package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_SELECTION_BRUSH = "select.brush"

internal data class PhotoSelectionBrush(
    val size: Int = 200,
    val hardness: Int = 100,
    val opacity: Int = 100,
    val subtract: Boolean = false,
) {
    // Controls store only settings. Every gesture must send a fresh path, even a single dab.
    fun settings() = buildJsonObject {
        put("size", size)
        put("hardness", hardness)
        put("opacity", opacity)
        put("mode", if (subtract) "subtract" else "add")
    }

    fun withPoints(points: List<Offset>) = buildJsonObject {
        settings().forEach { (key, value) -> put(key, value) }
        putJsonArray("points") { points.forEach { addJsonArray { add(it.x); add(it.y) } } }
        if (points.size == 2) put("includeEndpoint", true)
    }
}

internal fun photoSelectionBrushSettings(raw: String?): PhotoSelectionBrush {
    val cfg = raw?.let(::parseCraftParameters) ?: return PhotoSelectionBrush()
    fun read(key: String, default: Int, range: IntRange) =
        (cfg[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }
            ?.roundToInt()?.coerceIn(range) ?: default
    return PhotoSelectionBrush(
        read("size", 200, 1..5000),
        read("hardness", 100, 0..100),
        read("opacity", 100, 1..100),
        (cfg["mode"] as? JsonPrimitive)?.content == "subtract",
    )
}

@Composable
internal fun PhotoSelectionBrushControls(
    state: CraftWorkspaceState,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val brush = photoSelectionBrushSettings(state.parameters[PHOTO_SELECTION_BRUSH])
    fun update(settings: PhotoSelectionBrush) {
        onAction(CraftAction.Parameters(PHOTO_SELECTION_BRUSH, settings.settings().toString()))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HearthChoiceChip(state.text("Add", "إضافة", "添加"), !brush.subtract,
            { update(brush.copy(subtract = false)) }, enabled = enabled)
        HearthChoiceChip(state.text("Subtract", "طرح", "减去"), brush.subtract,
            { update(brush.copy(subtract = true)) }, enabled = enabled)
    }
    Text(
        if (brush.subtract) state.text("Brush to erase from the selection.", "مرّر الفرشاة للمسح من التحديد.", "涂抹以从选区中减去。")
        else state.text("Paint a selection or close a loop to fill it.", "ارسم التحديد أو أغلق المسار لتعبئة داخله.", "涂抹以选择，闭合笔划以填充内部。"),
        style = HearthType.caption, color = HearthColors.textSecondary,
    )
    HearthRulerSlider(
        brush.size.toFloat(), { update(brush.copy(size = it.roundToInt())) },
        state.text("Size", "الحجم", "大小"), "${brush.size} px", range = 1f..5000f, step = 1f, enabled = enabled,
    )
    HearthRulerSlider(
        brush.hardness.toFloat(), { update(brush.copy(hardness = it.roundToInt())) },
        state.text("Hardness", "الصلابة", "硬度"), "${brush.hardness}%", range = 0f..100f, step = 1f, enabled = enabled,
    )
    HearthRulerSlider(
        brush.opacity.toFloat(), { update(brush.copy(opacity = it.roundToInt())) },
        state.text("Opacity", "العتامة", "不透明度"), "${brush.opacity}%", range = 1f..100f, step = 1f, enabled = enabled,
    )
}
