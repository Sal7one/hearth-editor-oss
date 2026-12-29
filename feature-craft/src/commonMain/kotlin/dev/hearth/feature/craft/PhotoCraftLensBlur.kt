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

internal const val PHOTO_LENS_BLUR = "filter.blur.lensBlur"
private val lensShapes = listOf("triangle", "square", "pentagon", "hexagon", "heptagon", "octagon")
internal data class PhotoLensBlurValues(
    val radius: Float, val shape: String, val curvature: Float, val rotation: Float,
    val brightness: Float, val threshold: Float, val noise: Float, val distribution: String, val monochromatic: Boolean,
)

/** Only the native no-depth-map subset; other values are preserved in Exact parameters. */
internal fun photoLensBlurValues(params: JsonObject): PhotoLensBlurValues? {
    fun number(key: String, default: Double, max: Double): Float? {
        val value = params[key] ?: return default.toFloat()
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..max }?.toFloat()
    }
    fun choice(key: String, default: String, allowed: Collection<String>): String? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it in allowed }
    }
    val depth = choice("depthMap", "none", listOf("none")) ?: return null
    if (depth != "none" || "depthChannel" in params) return null
    val mono = when (val value = params["monochromatic"]) {
        null -> false
        is JsonPrimitive -> value.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    return PhotoLensBlurValues(
        number("radius", 15.0, 100.0) ?: return null,
        choice("shape", "hexagon", lensShapes) ?: return null,
        number("bladeCurvature", 0.0, 100.0) ?: return null,
        number("rotation", 0.0, 360.0) ?: return null,
        number("brightness", 0.0, 100.0) ?: return null,
        number("threshold", 255.0, 255.0) ?: return null,
        number("noise", 0.0, 100.0) ?: return null,
        choice("distribution", "uniform", listOf("uniform", "gaussian")) ?: return null,
        mono,
    )
}

internal fun photoLensBlurUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftLensBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoLensBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom lens or depth-map settings require exact parameters; existing values are preserved.", "تحتاج إعدادات العدسة أو خريطة العمق المخصصة إلى المعاملات الدقيقة وتبقى القيم محفوظة.", "自定义镜头或深度图设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_LENS_BLUR, photoLensBlurUpdate(params, key, value).toString()))
        var tab by remember { mutableIntStateOf(0) }
        val tabs = listOf(state.text("Aperture", "الفتحة", "光圈"), state.text("Highlights", "الإضاءة", "高光"), state.text("Noise", "الضوضاء", "杂色"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { index, label -> HearthChoiceChip(label, tab == index, { tab = index }, enabled = enabled) }
        }
        @Composable fun slider(label: String, key: String, value: Float, max: Float) {
            HearthRulerSlider(value, { update(key, JsonPrimitive(it.roundToInt())) }, label, value.toString(), range = 0f..max, step = 1f, enabled = enabled)
        }
        when (tab) {
            0 -> {
                slider(state.text("Radius", "نصف القطر", "半径"), "radius", values.radius, 100f)
                Text(state.text("Aperture shape", "شكل الفتحة", "光圈形状"), style = HearthType.label, color = HearthColors.textPrimary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lensShapes.forEach { shape -> HearthChoiceChip(shape, values.shape == shape, { update("shape", JsonPrimitive(shape)) }, enabled = enabled) }
                }
                slider(state.text("Blade curvature", "انحناء الشفرات", "叶片弯曲"), "bladeCurvature", values.curvature, 100f)
                slider(state.text("Rotation", "الدوران", "旋转"), "rotation", values.rotation, 360f)
            }
            1 -> {
                slider(state.text("Brightness", "السطوع", "亮度"), "brightness", values.brightness, 100f)
                slider(state.text("Threshold", "الحد", "阈值"), "threshold", values.threshold, 255f)
            }
            2 -> {
                slider(state.text("Noise amount", "مقدار الضوضاء", "杂色数量"), "noise", values.noise, 100f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthChoiceChip(state.text("Uniform", "منتظم", "均匀"), values.distribution == "uniform", { update("distribution", JsonPrimitive("uniform")) }, enabled = enabled)
                    HearthChoiceChip(state.text("Gaussian", "غاوسي", "高斯"), values.distribution == "gaussian", { update("distribution", JsonPrimitive("gaussian")) }, enabled = enabled)
                    HearthChoiceChip(state.text("Mono", "أحادي", "单色"), values.monochromatic, { update("monochromatic", JsonPrimitive(!values.monochromatic)) }, enabled = enabled)
                }
            }
        }
    }
}
