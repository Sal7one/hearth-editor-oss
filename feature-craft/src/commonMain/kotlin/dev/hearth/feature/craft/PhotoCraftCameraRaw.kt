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
import androidx.compose.runtime.mutableIntStateOf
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

const val PHOTO_CAMERA_RAW = "filter.cameraRaw"
private data class RawControl(val key: String, val en: String, val ar: String, val zh: String, val min: Float = -100f, val max: Float = 100f, val step: Float = 1f)
private val rawGroups = listOf(
    listOf(RawControl("exposure", "Exposure", "التعريض", "曝光", -5f, 5f, .1f), RawControl("contrast", "Contrast", "التباين", "对比度"), RawControl("highlights", "Highlights", "الإضاءة", "高光"), RawControl("shadows", "Shadows", "الظلال", "阴影"), RawControl("whites", "Whites", "الأبيض", "白色"), RawControl("blacks", "Blacks", "الأسود", "黑色")),
    listOf(RawControl("temperature", "Temperature", "الحرارة", "色温"), RawControl("tint", "Tint", "الصبغة", "色调"), RawControl("vibrance", "Vibrance", "الحيوية", "自然饱和度"), RawControl("saturation", "Saturation", "التشبع", "饱和度")),
    listOf(RawControl("texture", "Texture", "الملمس", "纹理"), RawControl("clarity", "Clarity", "الوضوح", "清晰度"), RawControl("dehaze", "Dehaze", "إزالة الضباب", "去朦胧"), RawControl("sharpenAmount", "Sharpen", "الحدة", "锐化", 0f, 150f), RawControl("noiseLuminance", "Luminance noise", "ضوضاء الإضاءة", "明度杂色", 0f, 100f), RawControl("noiseColor", "Color noise", "ضوضاء اللون", "颜色杂色", 0f, 100f)),
    listOf(RawControl("grainAmount", "Grain", "التحبب", "颗粒", 0f, 100f), RawControl("vignetteAmount", "Vignette", "تعتيم الأطراف", "暗角")),
)
private val rawControls = rawGroups.flatten().associateBy { it.key }

/** Only represented settings and an optional explicit native target; unknowns stay in exact mode. */
internal fun photoCameraRawValues(params: JsonObject): Map<String, Float>? {
    if (params.keys.any { it !in rawControls && it != "layer" }) return null
    params["layer"]?.let { value ->
        val id = (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        if (id == null || id <= 0) return null
    }
    return rawControls.mapValues { (key, control) ->
        val value = params[key] ?: return@mapValues 0f
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in control.min.toDouble()..control.max.toDouble() }?.toFloat() ?: return null
    }
}

/** Only the fully represented subset is classified as identity; unknown settings never disappear. */
fun photoCameraRawIsNeutral(params: JsonObject): Boolean = photoCameraRawValues(params)?.values?.all { it == 0f } == true
fun photoCameraRawDefaults(): JsonObject = JsonObject(emptyMap())

internal fun photoCameraRawUpdate(params: JsonObject, key: String, value: Float): JsonObject? {
    val control = rawControls[key] ?: return null
    if (photoCameraRawValues(params) == null || !value.isFinite() || value !in control.min..control.max) return null
    return buildJsonObject { params.forEach { (name, previous) -> put(name, previous) }; put(key, value) }
}

@Composable
internal fun PhotoCraftCameraRaw(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoCameraRawValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("These Camera Raw settings require exact parameters; existing values are preserved.", "تحتاج إعدادات Camera Raw هذه إلى المعاملات الدقيقة؛ تبقى القيم الموجودة محفوظة.", "这些 Camera Raw 设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var group by remember { mutableIntStateOf(0) }
        val names = listOf(state.text("Light", "الإضاءة", "光线"), state.text("Color", "الألوان", "颜色"), state.text("Detail", "التفاصيل", "细节"), state.text("Effects", "التأثيرات", "效果"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            names.forEachIndexed { index, label -> HearthChoiceChip(label, group == index, { group = index }, enabled = enabled) }
        }
        rawGroups[group].forEach { control ->
            val value = values.getValue(control.key)
            HearthRulerSlider(value, { proposed ->
                val rounded = (proposed / control.step).roundToInt() * control.step
                photoCameraRawUpdate(params, control.key, rounded.coerceIn(control.min, control.max))?.let { onAction(CraftAction.Parameters(PHOTO_CAMERA_RAW, it.toString())) }
            }, state.text(control.en, control.ar, control.zh), value.toString(), range = control.min..control.max, step = control.step, enabled = enabled)
        }
        Text(state.text("All controls start neutral. Apply saves all staged edits; Cancel discards them.", "تبدأ جميع العناصر محايدة. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "所有控件初始均为中性。应用保存所有暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
