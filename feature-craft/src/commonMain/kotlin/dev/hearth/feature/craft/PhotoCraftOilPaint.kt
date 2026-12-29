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

internal const val PHOTO_OIL_PAINT = "filter.stylize.oilPaint"
internal data class PhotoOilPaintValues(val style: Float, val cleanliness: Float, val scale: Float, val detail: Float, val lighting: Boolean, val angle: Float, val shine: Float)

internal fun photoOilPaintValues(params: JsonObject): PhotoOilPaintValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val lighting = when (val value = params["lighting"]) {
        null -> true
        is JsonPrimitive -> value.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    return PhotoOilPaintValues(
        number("stylization", 4f, 0.1..10.0) ?: return null,
        number("cleanliness", 5f, 0.0..10.0) ?: return null,
        number("scale", 1f, 0.1..10.0) ?: return null,
        number("bristleDetail", 5f, 0.0..10.0) ?: return null,
        lighting, number("angle", -60f, -180.0..180.0) ?: return null,
        number("shine", 1f, 0.0..10.0) ?: return null,
    )
}

internal fun photoOilPaintUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftOilPaint(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoOilPaintValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom oil paint values require exact parameters; existing settings are preserved.", "تحتاج قيم الرسم الزيتي المخصصة إلى المعاملات الدقيقة وتبقى الإعدادات محفوظة.", "自定义油画值需要精确参数，现有设置会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Brush", "الفرشاة", "画笔"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Lighting", "الإضاءة", "光照"), page == 1, { page = 1 })
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_OIL_PAINT, photoOilPaintUpdate(params, key, value).toString()))
        @Composable fun slider(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float = .1f, active: Boolean = enabled) {
            HearthRulerSlider(value, { update(key, JsonPrimitive((it * 10).roundToInt() / 10.0)) }, label, value.toString(), range = range, step = step, enabled = active)
        }
        if (page == 0) {
            slider(state.text("Stylization", "الأسلوب", "风格化"), "stylization", values.style, .1f..10f)
            slider(state.text("Cleanliness", "النقاء", "纯净度"), "cleanliness", values.cleanliness, 0f..10f)
            slider(state.text("Scale", "المقياس", "缩放"), "scale", values.scale, .1f..10f)
            slider(state.text("Bristle detail", "تفاصيل الشعيرات", "笔刷细节"), "bristleDetail", values.detail, 0f..10f)
        } else {
            HearthChoiceChip(state.text("Lighting", "الإضاءة", "光照"), values.lighting, { update("lighting", JsonPrimitive(!values.lighting)) }, enabled = enabled)
            slider(state.text("Light angle", "زاوية الإضاءة", "光照角度"), "angle", values.angle, -180f..180f, 1f, enabled && values.lighting)
            slider(state.text("Shine", "اللمعان", "光泽"), "shine", values.shine, 0f..10f, active = enabled && values.lighting)
        }
        Text(state.text("Intensity blends this filter. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制滤镜混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
