package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_HALFTONE = "filter.pixelate.colorHalftone"
internal data class PhotoHalftoneValues(val radius: Float, val channels: List<Float>)

/** PhotoCraft's supported form covers all four native screen angles. */
internal fun photoHalftoneValues(params: JsonObject): PhotoHalftoneValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val radius = number("maxRadius", 8f, 4.0..127.0) ?: return null
    val defaults = listOf(108f, 162f, 90f, 45f)
    val channels = defaults.mapIndexed { index, default -> number("channel${index + 1}", default, -360.0..360.0) ?: return null }
    return PhotoHalftoneValues(radius, channels)
}

internal fun photoHalftoneUpdate(params: JsonObject, key: String, value: Int): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftHalftone(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoHalftoneValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom halftone settings require exact parameters; existing values are preserved.", "تحتاج إعدادات الألوان النصفية المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "自定义半色调设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Dots", "النقاط", "网点"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Screen angles", "زوايا الشبكة", "网屏角度"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(PHOTO_HALFTONE, photoHalftoneUpdate(params, key, value.roundToInt()).toString()))
        if (page == 0) {
            HearthRulerSlider(values.radius, { update("maxRadius", it) }, state.text("Maximum dot radius", "أقصى نصف قطر للنقطة", "最大网点半径"), "${values.radius} px", range = 4f..127f, step = 1f, enabled = enabled)
        } else {
            values.channels.forEachIndexed { index, angle ->
                HearthRulerSlider(angle, { update("channel${index + 1}", it) }, state.text("Channel ${index + 1}", "القناة ${index + 1}", "通道 ${index + 1}"), "$angle°", range = -360f..360f, step = 1f, enabled = enabled)
            }
        }
        Text(state.text("Intensity blends this filter. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制滤镜混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
