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

internal const val PHOTO_TILT_SHIFT = "filter.blurGallery.tiltShift"
internal data class PhotoTiltShiftValues(val blur: Float, val x: Float, val y: Float, val angle: Float, val focus: Float, val transition: Float)

/** Limit the visual editor to the documented simple range; custom values remain in exact parameters. */
internal fun photoTiltShiftValues(params: JsonObject): PhotoTiltShiftValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val input = params[key] ?: return default
        return (input as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoTiltShiftValues(
        number("blur", 15f, 0.0..500.0) ?: return null,
        number("centerX", 0.5f, 0.0..1.0) ?: return null,
        number("centerY", 0.5f, 0.0..1.0) ?: return null,
        number("angle", 0f, -90.0..90.0) ?: return null,
        number("focus", 0.1f, 0.0..1.0) ?: return null,
        number("transition", 0.15f, 0.01..1.0) ?: return null,
    )
}

internal fun photoTiltShiftUpdate(params: JsonObject, key: String, value: Double): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftTiltShift(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoTiltShiftValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom tilt-shift values require exact parameters; existing values are preserved.", "تحتاج قيم إمالة التحويل المخصصة إلى المعاملات الدقيقة وتبقى القيم محفوظة.", "自定义移轴值需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Blur", "التمويه", "模糊"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Focus position", "موضع التركيز", "焦点位置"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Double) = onAction(CraftAction.Parameters(PHOTO_TILT_SHIFT, photoTiltShiftUpdate(params, key, value).toString()))
        fun hundredths(value: Float) = (value * 100).roundToInt() / 100.0
        if (page == 0) {
            HearthRulerSlider(values.blur, { update("blur", it.roundToInt().toDouble()) }, state.text("Blur radius", "نصف قطر التمويه", "模糊半径"), "${values.blur} px", range = 0f..500f, step = 1f, enabled = enabled)
            HearthRulerSlider(values.focus, { update("focus", hundredths(it)) }, state.text("Focus width", "عرض التركيز", "焦点宽度"), "${(values.focus * 100).roundToInt()}%", range = 0f..1f, step = 0.01f, enabled = enabled)
            HearthRulerSlider(values.transition, { update("transition", hundredths(it)) }, state.text("Transition", "الانتقال", "过渡"), "${(values.transition * 100).roundToInt()}%", range = 0.01f..1f, step = 0.01f, enabled = enabled)
        } else {
            HearthRulerSlider(values.x, { update("centerX", hundredths(it)) }, state.text("Horizontal center", "المركز الأفقي", "水平中心"), "${(values.x * 100).roundToInt()}%", range = 0f..1f, step = 0.01f, enabled = enabled)
            HearthRulerSlider(values.y, { update("centerY", hundredths(it)) }, state.text("Vertical center", "المركز الرأسي", "垂直中心"), "${(values.y * 100).roundToInt()}%", range = 0f..1f, step = 0.01f, enabled = enabled)
            HearthRulerSlider(values.angle, { update("angle", it.roundToInt().toDouble()) }, state.text("Angle", "الزاوية", "角度"), "${values.angle}°", range = -90f..90f, step = 1f, enabled = enabled)
        }
        Text(state.text("Intensity blends the preview. Apply saves staged filters; Cancel discards them.", "تمزج الشدة المعاينة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制预览混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
