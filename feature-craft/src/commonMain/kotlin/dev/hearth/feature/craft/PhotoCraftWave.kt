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

internal const val PHOTO_WAVE = "filter.distort.wave"
internal data class PhotoWaveValues(val generators: Float, val wavelengthMin: Float, val wavelengthMax: Float, val amplitudeMin: Float, val amplitudeMax: Float, val type: String, val edge: String)

/** PhotoCraft's renderer caps effective generators at 64; unfamiliar custom values stay exact. */
internal fun photoWaveValues(params: JsonObject): PhotoWaveValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    fun choice(key: String, default: String, valid: Set<String>): String? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeIf { it.isString && it.content in valid }?.content
    }
    return PhotoWaveValues(number("generators", 5f, 1.0..64.0) ?: return null,
        number("wavelengthMin", 10f, 1.0..998.0) ?: return null,
        number("wavelengthMax", 120f, 2.0..999.0) ?: return null,
        number("amplitudeMin", 5f, 1.0..998.0) ?: return null,
        number("amplitudeMax", 35f, 1.0..999.0) ?: return null,
        choice("type", "sine", setOf("sine", "triangle", "square")) ?: return null,
        choice("undefinedAreas", "wrap", setOf("wrap", "repeat")) ?: return null)
}

internal fun photoWaveUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftWave(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoWaveValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom wave settings require exact parameters; existing values are preserved.", "تحتاج إعدادات الموجة المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "自定义波浪设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Wave", "الموجة", "波浪"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Range", "النطاق", "范围"), page == 1, { page = 1 })
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_WAVE, photoWaveUpdate(params, key, value).toString()))
        @Composable fun slider(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>) {
            HearthRulerSlider(value, { update(key, JsonPrimitive(it.roundToInt())) }, label, value.toString(), range = range, step = 1f, enabled = enabled)
        }
        if (page == 0) {
            slider(state.text("Generators", "المولدات", "波源数"), "generators", values.generators, 1f..64f)
            val types = listOf("sine", "triangle", "square")
            val labels = listOf(state.text("Sine", "جيبية", "正弦"), state.text("Triangle", "مثلثية", "三角"), state.text("Square", "مربعة", "方波"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                types.forEachIndexed { index, type -> HearthChoiceChip(labels[index], values.type == type, { update("type", JsonPrimitive(type)) }, enabled = enabled) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(state.text("Wrap edges", "التفاف الحواف", "环绕边缘"), values.edge == "wrap", { update("undefinedAreas", JsonPrimitive("wrap")) }, enabled = enabled)
                HearthChoiceChip(state.text("Repeat edges", "تكرار الحواف", "重复边缘"), values.edge == "repeat", { update("undefinedAreas", JsonPrimitive("repeat")) }, enabled = enabled)
            }
        } else {
            slider(state.text("Minimum wavelength", "أقل طول موجي", "最小波长"), "wavelengthMin", values.wavelengthMin, 1f..998f)
            slider(state.text("Maximum wavelength", "أكبر طول موجي", "最大波长"), "wavelengthMax", values.wavelengthMax, 2f..999f)
            slider(state.text("Minimum amplitude", "أقل سعة", "最小振幅"), "amplitudeMin", values.amplitudeMin, 1f..998f)
            slider(state.text("Maximum amplitude", "أكبر سعة", "最大振幅"), "amplitudeMax", values.amplitudeMax, 1f..999f)
        }
        Text(state.text("If a maximum is below its minimum, PhotoCraft uses the minimum. The seed remains in exact parameters. Intensity blends the preview.", "إذا كان الحد الأعلى أقل من الأدنى يستخدم PhotoCraft الحد الأدنى. تبقى البذرة في المعاملات الدقيقة. تمزج الشدة المعاينة.", "最大值低于最小值时，PhotoCraft 使用最小值。随机种子保留在精确参数中，强度控制预览混合。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
