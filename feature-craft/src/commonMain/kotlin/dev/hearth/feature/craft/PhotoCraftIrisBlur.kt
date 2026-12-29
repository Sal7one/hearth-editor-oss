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

const val PHOTO_IRIS_BLUR = "filter.blurGallery.irisBlur"
internal data class PhotoIrisBlurValues(val blur: Float, val x: Float, val y: Float, val radiusX: Float, val radiusY: Float, val angle: Float, val roundness: Float, val feather: Float)

/** Flat single-pin subset; never replace a native multi-pin configuration. */
internal fun photoIrisBlurValues(params: JsonObject): PhotoIrisBlurValues? {
    if ("pins" in params) return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val input = params[key] ?: return default
        return (input as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoIrisBlurValues(
        number("blur", 15f, 0.0..500.0) ?: return null,
        number("centerX", 0.5f, 0.0..1.0) ?: return null,
        number("centerY", 0.5f, 0.0..1.0) ?: return null,
        number("radiusX", 0.35f, 0.01..1.0) ?: return null,
        number("radiusY", 0.25f, 0.01..1.0) ?: return null,
        number("angle", 0f, -180.0..180.0) ?: return null,
        number("roundness", 0f, 0.0..100.0) ?: return null,
        number("feather", 0.5f, 0.0..0.99) ?: return null,
    )
}

internal fun photoIrisBlurUpdate(params: JsonObject, key: String, value: Double): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftIrisBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoIrisBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Multiple pins or custom iris values require exact parameters; existing values are preserved.", "تحتاج النقاط المتعددة أو قيم القزحية المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "多个控制点或自定义光圈值需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Shape", "الشكل", "形状"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Position", "الموضع", "位置"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Double) = onAction(CraftAction.Parameters(PHOTO_IRIS_BLUR, photoIrisBlurUpdate(params, key, value).toString()))
        fun hundredths(value: Float) = (value * 100).roundToInt() / 100.0
        @Composable fun fraction(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>) {
            HearthRulerSlider(value, { update(key, hundredths(it)) }, label, "${(value * 100).roundToInt()}%", range = range, step = .01f, enabled = enabled)
        }
        if (page == 0) {
            HearthRulerSlider(values.blur, { update("blur", it.roundToInt().toDouble()) }, state.text("Blur radius", "نصف قطر التمويه", "模糊半径"), "${values.blur} px", range = 0f..500f, step = 1f, enabled = enabled)
            fraction(state.text("Horizontal radius", "نصف القطر الأفقي", "水平半径"), "radiusX", values.radiusX, 0.01f..1f)
            fraction(state.text("Vertical radius", "نصف القطر الرأسي", "垂直半径"), "radiusY", values.radiusY, 0.01f..1f)
            fraction(state.text("Feather", "التدرج", "羽化"), "feather", values.feather, 0f..0.99f)
            HearthRulerSlider(values.roundness, { update("roundness", it.roundToInt().toDouble()) }, state.text("Roundness", "الاستدارة", "圆度"), "${values.roundness}%", range = 0f..100f, step = 1f, enabled = enabled)
        } else {
            fraction(state.text("Horizontal center", "المركز الأفقي", "水平中心"), "centerX", values.x, 0f..1f)
            fraction(state.text("Vertical center", "المركز الرأسي", "垂直中心"), "centerY", values.y, 0f..1f)
            HearthRulerSlider(values.angle, { update("angle", it.roundToInt().toDouble()) }, state.text("Angle", "الزاوية", "角度"), "${values.angle}°", range = -180f..180f, step = 1f, enabled = enabled)
        }
        Text(state.text("Apply saves staged filters; Cancel discards them.", "يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
