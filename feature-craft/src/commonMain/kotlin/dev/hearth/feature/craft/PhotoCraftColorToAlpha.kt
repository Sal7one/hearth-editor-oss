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

internal const val PHOTO_COLOR_TO_ALPHA = "filter.other.colorToAlpha"
private val colorToAlphaDefault = buildJsonObject { put("color", "#ffffff") }

internal data class PhotoColorToAlphaValues(val transparency: Float, val opacity: Float)

/** Keep unsupported input visible in Exact parameters rather than substituting different values. */
internal fun photoColorToAlphaValues(params: JsonObject): PhotoColorToAlphaValues? {
    // The reusable color editor interprets `params` as a nested effect. It is not part of this
    // native command, so avoid editing an unrelated nested object if one was provided manually.
    if (params.containsKey("params")) return null
    if (photoGalleryColor(params, colorToAlphaDefault, "color") == PhotoGalleryColor.Unsupported) return null
    fun number(key: String, fallback: Float): Float? {
        val value = params[key] ?: return fallback
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..1.0 }?.toFloat()
    }
    return PhotoColorToAlphaValues(number("transparencyThreshold", 0f) ?: return null,
        number("opacityThreshold", 1f) ?: return null)
}

internal fun photoColorToAlphaUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftColorToAlpha(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoColorToAlphaValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Unsupported color or threshold. Correct it in Exact parameters.", "اللون أو العتبة غير مدعومين. صححهما في المعاملات الدقيقة.", "颜色或阈值不受支持，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        PhotoCraftGalleryColorControl(state, PHOTO_COLOR_TO_ALPHA, params, colorToAlphaDefault, enabled) { changed ->
            onAction(CraftAction.Parameters(PHOTO_COLOR_TO_ALPHA, changed.toString()))
        }
        fun threshold(key: String, value: Float) = onAction(CraftAction.Parameters(PHOTO_COLOR_TO_ALPHA,
            photoColorToAlphaUpdate(params, key, JsonPrimitive((value * 100).roundToInt() / 100.0)).toString()))
        HearthRulerSlider(values.transparency, { threshold("transparencyThreshold", it) },
            state.text("Fully transparent threshold", "عتبة الشفافية الكاملة", "完全透明阈值"),
            "${(values.transparency * 100).roundToInt()}%", range = 0f..1f, step = .01f, enabled = enabled)
        HearthRulerSlider(values.opacity, { threshold("opacityThreshold", it) },
            state.text("Fully opaque threshold", "عتبة العتامة الكاملة", "完全不透明阈值"),
            "${(values.opacity * 100).roundToInt()}%", range = 0f..1f, step = .01f, enabled = enabled)
        Text(state.text("Removes the chosen color into transparency while retaining partly covered edges. The current selection limits the effect. Applying it to a Background converts that layer to a normal layer; locked transparency is unavailable. Apply saves the staged edits; Cancel discards them.",
            "يحوّل اللون المختار إلى شفافية مع الحفاظ على الحواف الجزئية. يحدّد التحديد الحالي نطاق التأثير. تتحول طبقة الخلفية إلى طبقة عادية عند التطبيق؛ لا يمكن العمل مع شفافية مقفلة. يحفظ التطبيق التعديلات ويلغيها الإلغاء.",
            "将所选颜色转换为透明并保留半透明边缘。当前选区限制效果范围。应用到背景时会将其转换为普通图层；不支持锁定透明度。应用会保存暂存编辑，取消则丢弃。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
