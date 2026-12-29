package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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

internal const val PHOTO_CONVOLUTION = "filter.other.custom"
internal enum class PhotoKernelPreset { IDENTITY, SHARPEN, EDGE }
internal data class PhotoConvolutionValues(val kernel: List<Double>, val scale: Float, val offset: Float)

internal fun photoKernelPreset(preset: PhotoKernelPreset): List<Double> = List(25) { index ->
    when (preset) {
        PhotoKernelPreset.IDENTITY -> if (index == 12) 1.0 else 0.0
        PhotoKernelPreset.SHARPEN -> if (index == 12) 5.0 else if (index in setOf(7, 11, 13, 17)) -1.0 else 0.0
        PhotoKernelPreset.EDGE -> if (index == 12) 4.0 else if (index in setOf(7, 11, 13, 17)) -1.0 else 0.0
    }
}

internal fun photoConvolutionValues(params: JsonObject): PhotoConvolutionValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val input = params[key] ?: return default
        return (input as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val kernel = when (val input = params["kernel"]) {
        null -> photoKernelPreset(PhotoKernelPreset.IDENTITY)
        is JsonArray -> {
            if (input.size != 25) return null
            input.map { (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.doubleOrNull
                ?.takeIf { value -> value.isFinite() && value in -999.0..999.0 } ?: return null }
        }
        else -> return null
    }
    return PhotoConvolutionValues(kernel, number("scale", 1f, 1.0..9999.0) ?: return null,
        number("offset", 0f, -9999.0..9999.0) ?: return null)
}

internal fun photoConvolutionUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftConvolution(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoConvolutionValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom kernel settings require exact parameters; existing values are preserved.", "تحتاج إعدادات النواة المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "自定义卷积核需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_CONVOLUTION, photoConvolutionUpdate(params, key, value).toString()))
        val labels = listOf(state.text("Identity", "بدون تغيير", "原样"), state.text("Sharpen", "زيادة الحدة", "锐化"), state.text("Edges", "الحواف", "边缘"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhotoKernelPreset.entries.forEachIndexed { index, preset ->
                HearthChoiceChip(labels[index], values.kernel == photoKernelPreset(preset), {
                    update("kernel", buildJsonArray { photoKernelPreset(preset).forEach { add(it) } })
                }, enabled = enabled)
            }
        }
        HearthRulerSlider(values.scale, { update("scale", JsonPrimitive(it.roundToInt())) }, state.text("Scale divisor", "مقسوم المقياس", "缩放除数"), values.scale.toString(), range = 1f..9999f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.offset, { update("offset", JsonPrimitive(it.roundToInt())) }, state.text("Offset", "الإزاحة", "偏移"), values.offset.toString(), range = -9999f..9999f, step = 1f, enabled = enabled)
        Text(state.text("Kernel presets retain the current scale and offset. Edit all 25 weights in exact parameters. Intensity blends the filter.", "تحافظ إعدادات النواة على المقياس والإزاحة الحاليين. عدل الأوزان الـ٢٥ في المعاملات الدقيقة. تمزج الشدة المرشح.", "卷积核预设保留当前缩放和偏移。可在精确参数中编辑全部 25 个权重。强度控制滤镜混合。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
