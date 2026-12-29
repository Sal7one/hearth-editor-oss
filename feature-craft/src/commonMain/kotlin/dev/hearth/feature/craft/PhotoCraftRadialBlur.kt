package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_RADIAL_BLUR = "filter.blur.radialBlur"
internal data class PhotoRadialBlurValues(val amount: Float, val method: String, val quality: String, val x: Float, val y: Float)

/** PhotoCraft's strict new-command ranges and documented filter defaults. */
internal fun photoRadialBlurValues(params: JsonObject): PhotoRadialBlurValues? {
    fun number(key: String, default: Double, min: Double, max: Double): Float? {
        val v = params[key] ?: return default.toFloat()
        return (v as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    fun choice(key: String, default: String, choices: Set<String>): String? {
        val v = params[key] ?: return default
        return (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in choices }
    }
    return PhotoRadialBlurValues(
        number("amount", 10.0, 1.0, 100.0) ?: return null,
        choice("method", "spin", setOf("spin", "zoom")) ?: return null,
        choice("quality", "good", setOf("draft", "good", "best")) ?: return null,
        number("centerX", 0.5, 0.0, 1.0) ?: return null,
        number("centerY", 0.5, 0.0, 1.0) ?: return null,
    )
}

internal fun photoRadialBlurUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftRadialBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoRadialBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Radial blur settings need exact parameters.", "تحتاج إعدادات التمويه الدائري إلى المعاملات الدقيقة.", "径向模糊设置需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_RADIAL_BLUR, photoRadialBlurUpdate(params, key, value).toString()))
        HearthRulerSlider(values.amount, { update("amount", JsonPrimitive(it.roundToInt())) }, state.text("Amount", "المقدار", "数量"), values.amount.toString(), range = 1f..100f, step = 1f, enabled = enabled)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Spin", "دوران", "旋转"), values.method == "spin", { update("method", JsonPrimitive("spin")) }, enabled = enabled)
            HearthChoiceChip(state.text("Zoom", "تكبير", "缩放"), values.method == "zoom", { update("method", JsonPrimitive("zoom")) }, enabled = enabled)
        }
        Text(state.text("Center", "المركز", "中心"), style = HearthType.label, color = HearthColors.textPrimary)
        HearthRulerSlider(values.x * 100f, { update("centerX", JsonPrimitive(it.roundToInt() / 100f)) }, state.text("Horizontal", "أفقي", "水平"), "${(values.x * 100f).roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.y * 100f, { update("centerY", JsonPrimitive(it.roundToInt() / 100f)) }, state.text("Vertical", "عمودي", "垂直"), "${(values.y * 100f).roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled)
        Text(state.text("Quality", "الجودة", "质量"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("draft" to state.text("Draft", "مسودة", "草稿"), "good" to state.text("Good", "جيد", "良好"), "best" to state.text("Best", "الأفضل", "最佳")).forEach { (id, label) ->
                HearthChoiceChip(label, values.quality == id, { update("quality", JsonPrimitive(id)) }, enabled = enabled)
            }
        }
    }
}
