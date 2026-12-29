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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_SMART_BLUR = "filter.blur.smartBlur"
internal data class PhotoSmartBlurValues(val radius: Float, val threshold: Float, val quality: String, val mode: String)

/** PhotoCraft's strict new-command bounds and native defaults. */
internal fun photoSmartBlurValues(params: JsonObject): PhotoSmartBlurValues? {
    fun number(key: String, default: Double): Float? {
        val value = params[key] ?: return default.toFloat()
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.1..100.0 }?.toFloat()
    }
    fun choice(key: String, default: String, allowed: Set<String>): String? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in allowed }
    }
    return PhotoSmartBlurValues(number("radius", 3.0) ?: return null, number("threshold", 25.0) ?: return null,
        choice("quality", "high", setOf("high", "medium", "low")) ?: return null,
        choice("mode", "normal", setOf("normal", "edgeOnly", "overlayEdge")) ?: return null)
}

internal fun photoSmartBlurUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftSmartBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoSmartBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Smart Blur settings need exact parameters.", "تحتاج إعدادات التمويه الذكي إلى المعاملات الدقيقة.", "智能模糊设置需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_SMART_BLUR, photoSmartBlurUpdate(params, key, value).toString()))
        var full by remember { mutableStateOf(false) }
        val wide = full || values.radius > 20f
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Fine", "دقيق", "精细"), !wide, { full = false }, enabled = enabled && values.radius <= 20f)
            HearthChoiceChip(state.text("Full range", "النطاق الكامل", "完整范围"), wide, { full = true }, enabled = enabled)
        }
        HearthRulerSlider(values.radius, { update("radius", JsonPrimitive((it * 10f).roundToInt() / 10f)) }, state.text("Radius", "نصف القطر", "半径"), "${values.radius} px", range = .1f..(if (wide) 100f else 20f), step = .1f, enabled = enabled)
        HearthRulerSlider(values.threshold, { update("threshold", JsonPrimitive((it * 10f).roundToInt() / 10f)) }, state.text("Threshold", "الحد", "阈值"), values.threshold.toString(), range = .1f..100f, step = .1f, enabled = enabled)
        Text(state.text("Quality", "الجودة", "质量"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("low" to state.text("Low", "منخفضة", "低"), "medium" to state.text("Medium", "متوسطة", "中"), "high" to state.text("High", "عالية", "高")).forEach { (id, label) ->
                HearthChoiceChip(label, values.quality == id, { update("quality", JsonPrimitive(id)) }, enabled = enabled)
            }
        }
        Text(state.text("Mode", "الوضع", "模式"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("normal" to state.text("Normal", "عادي", "正常"), "edgeOnly" to state.text("Edges only", "الحواف فقط", "仅边缘"), "overlayEdge" to state.text("Overlay edges", "إظهار الحواف", "叠加边缘")).forEach { (id, label) ->
                HearthChoiceChip(label, values.mode == id, { update("mode", JsonPrimitive(id)) }, enabled = enabled)
            }
        }
    }
}
