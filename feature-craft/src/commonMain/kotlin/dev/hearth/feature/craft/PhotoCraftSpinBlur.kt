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

const val PHOTO_SPIN_BLUR = "filter.blurGallery.spinBlur"
internal data class PhotoSpinBlurValues(val blurAngle: Float, val x: Float, val y: Float, val radiusX: Float, val radiusY: Float, val angle: Float)

/** Native flat single-pin subset; custom arrays stay available in exact parameters. */
internal fun photoSpinBlurValues(params: JsonObject): PhotoSpinBlurValues? {
    if ("pins" in params) return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val input = params[key] ?: return default
        return (input as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoSpinBlurValues(number("blurAngle", 15f, 0.0..360.0) ?: return null,
        number("centerX", .5f, 0.0..1.0) ?: return null, number("centerY", .5f, 0.0..1.0) ?: return null,
        number("radiusX", .3f, .01..1.0) ?: return null, number("radiusY", .3f, .01..1.0) ?: return null,
        number("angle", 0f, -180.0..180.0) ?: return null)
}

internal fun photoSpinBlurUpdate(params: JsonObject, key: String, value: Double): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftSpinBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoSpinBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Multiple pins or custom spin settings require exact parameters; existing values are preserved.", "تحتاج النقاط المتعددة أو إعدادات الدوران المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "多个控制点或自定义旋转设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Spin", "الدوران", "旋转"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Position", "الموضع", "位置"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Double) = onAction(CraftAction.Parameters(PHOTO_SPIN_BLUR, photoSpinBlurUpdate(params, key, value).toString()))
        @Composable fun fraction(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>) {
            HearthRulerSlider(value, { update(key, (it * 100).roundToInt() / 100.0) }, label, "${(value * 100).roundToInt()}%", range = range, step = .01f, enabled = enabled)
        }
        if (page == 0) {
            HearthRulerSlider(values.blurAngle, { update("blurAngle", it.roundToInt().toDouble()) }, state.text("Spin angle", "زاوية الدوران", "旋转模糊角度"), "${values.blurAngle}°", range = 0f..360f, step = 1f, enabled = enabled)
            fraction(state.text("Horizontal radius", "نصف القطر الأفقي", "水平半径"), "radiusX", values.radiusX, .01f..1f)
            fraction(state.text("Vertical radius", "نصف القطر الرأسي", "垂直半径"), "radiusY", values.radiusY, .01f..1f)
        } else {
            fraction(state.text("Horizontal center", "المركز الأفقي", "水平中心"), "centerX", values.x, 0f..1f)
            fraction(state.text("Vertical center", "المركز الرأسي", "垂直中心"), "centerY", values.y, 0f..1f)
            HearthRulerSlider(values.angle, { update("angle", it.roundToInt().toDouble()) }, state.text("Shape rotation", "دوران الشكل", "形状旋转"), "${values.angle}°", range = -180f..180f, step = 1f, enabled = enabled)
        }
        Text(state.text("Apply saves staged filters; Cancel discards them.", "يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
