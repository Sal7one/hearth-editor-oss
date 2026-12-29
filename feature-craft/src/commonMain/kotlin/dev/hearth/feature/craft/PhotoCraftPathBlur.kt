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

const val PHOTO_PATH_BLUR = "filter.blurGallery.pathBlur"
internal data class PhotoPathBlurValues(val speed: Float, val taper: Float, val startX: Float, val startY: Float, val endX: Float, val endY: Float)

/** A flat two-point path; explicit paths are never overwritten by these controls. */
internal fun photoPathBlurValues(params: JsonObject): PhotoPathBlurValues? {
    if ("paths" in params) return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoPathBlurValues(number("speed", 50f, 0.0..500.0) ?: return null,
        number("taper", 0f, 0.0..100.0) ?: return null, number("startX", .2f, 0.0..1.0) ?: return null,
        number("startY", .5f, 0.0..1.0) ?: return null, number("endX", .8f, 0.0..1.0) ?: return null,
        number("endY", .5f, 0.0..1.0) ?: return null)
}

internal fun photoPathBlurUpdate(params: JsonObject, key: String, value: Double): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftPathBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoPathBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Multiple paths or custom values require exact parameters; existing values are preserved.", "تحتاج المسارات المتعددة أو القيم المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "多条路径或自定义值需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Motion", "الحركة", "运动"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Path", "المسار", "路径"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Double) = onAction(CraftAction.Parameters(PHOTO_PATH_BLUR, photoPathBlurUpdate(params, key, value).toString()))
        @Composable fun fraction(label: String, key: String, value: Float) {
            HearthRulerSlider(value, { update(key, (it * 100).roundToInt() / 100.0) }, label, "${(value * 100).roundToInt()}%", range = 0f..1f, step = .01f, enabled = enabled)
        }
        if (page == 0) {
            HearthRulerSlider(values.speed, { update("speed", it.roundToInt().toDouble()) }, state.text("Speed", "السرعة", "速度"), values.speed.toString(), range = 0f..500f, step = 1f, enabled = enabled)
            HearthRulerSlider(values.taper, { update("taper", it.roundToInt().toDouble()) }, state.text("Taper", "التدرج", "渐缩"), "${values.taper}%", range = 0f..100f, step = 1f, enabled = enabled)
        } else {
            fraction(state.text("Start X", "البداية أفقياً", "起点 X"), "startX", values.startX)
            fraction(state.text("Start Y", "البداية رأسياً", "起点 Y"), "startY", values.startY)
            fraction(state.text("End X", "النهاية أفقياً", "终点 X"), "endX", values.endX)
            fraction(state.text("End Y", "النهاية رأسياً", "终点 Y"), "endY", values.endY)
        }
        Text(state.text("Coordinates are relative to the image. Apply saves staged filters; Cancel discards them.", "الإحداثيات نسبية للصورة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "坐标相对于图像。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
