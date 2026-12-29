package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_MEDIAN = "filter.noise.median"
internal const val PHOTO_DUST_SCRATCHES = "filter.noise.dustAndScratches"
internal val photoMedianNoiseTools = setOf(PHOTO_MEDIAN, PHOTO_DUST_SCRATCHES)

internal data class PhotoMedianNoiseValues(val radius: Float, val threshold: Float?)

/** PhotoCraft median and Dust & Scratches use image-pixel radius, not a percentage. */
internal fun photoMedianNoiseValues(id: String, params: JsonObject): PhotoMedianNoiseValues? {
    if (id !in photoMedianNoiseTools) return null
    fun number(key: String, default: Float, min: Double, max: Double): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    val radius = number("radius", 1f, 1.0, 500.0) ?: return null
    val threshold = if (id == PHOTO_DUST_SCRATCHES) number("threshold", 0f, 0.0, 255.0) ?: return null else null
    return PhotoMedianNoiseValues(radius, threshold)
}

internal fun photoMedianNoiseUpdate(params: JsonObject, key: String, value: Float): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value.roundToInt())
}

@Composable
internal fun PhotoCraftMedianNoise(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoMedianNoiseValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid noise filter settings. Correct them in exact parameters.", "إعدادات مرشح الضوضاء غير صالحة. صححها في المعاملات الدقيقة.", "杂色滤镜设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(id, photoMedianNoiseUpdate(params, key, value).toString()))
        HearthRulerSlider(values.radius, { update("radius", it) }, state.text("Radius", "نصف القطر", "半径"), "${values.radius} px", range = 1f..500f, step = 1f, enabled = enabled)
        values.threshold?.let { threshold ->
            HearthRulerSlider(threshold, { update("threshold", it) }, state.text("Threshold", "الحد", "阈值"), threshold.toString(), range = 0f..255f, step = 1f, enabled = enabled)
        }
        Text(state.text("Intensity controls how much of this filter appears in the preview. Apply saves your staged filters; Cancel discards them.", "تحدد الشدة مقدار المرشح في المعاينة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制预览中的滤镜效果。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
