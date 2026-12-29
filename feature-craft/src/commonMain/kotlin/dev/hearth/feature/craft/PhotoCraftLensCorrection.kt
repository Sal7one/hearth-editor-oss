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

const val PHOTO_LENS_CORRECTION = "filter.lensCorrection"

internal data class PhotoLensCorrectionValues(
    val distortion: Float,
    val vertical: Float,
    val horizontal: Float,
    val angle: Float,
    val scale: Float,
    val vignette: Float,
    val midpoint: Float,
    val redCyan: Float,
    val blueYellow: Float,
    val edge: String,
)

/** Supports the neutral manual profile. Preserve profile, straighten and auto-scale settings in Exact parameters. */
internal fun photoLensCorrectionValues(params: JsonObject): PhotoLensCorrectionValues? {
    fun number(key: String, fallback: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return fallback
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    fun flag(key: String): Boolean? = when (val value = params[key]) {
        null, JsonNull -> false
        is JsonPrimitive -> value.takeUnless { it.isString }?.booleanOrNull
        else -> null
    }
    val profile = when (val value = params["profile"]) {
        null, JsonNull -> "none"
        is JsonPrimitive -> value.takeIf { it.isString }?.content ?: return null
        else -> return null
    }
    if (profile !in setOf("none", "") || flag("autoScale") != false ||
        (params["straighten"] != null && params["straighten"] !is JsonNull)) return null
    val edge = when (val value = params["edge"]) {
        null, JsonNull -> "transparency"
        is JsonPrimitive -> value.takeIf { it.isString }?.content ?: return null
        else -> return null
    }
    if (edge !in setOf("transparency", "edgeExtension", "black", "white")) return null
    val signed = -100.0..100.0
    return PhotoLensCorrectionValues(
        number("distortion", 0f, signed) ?: return null,
        number("vertical", 0f, signed) ?: return null,
        number("horizontal", 0f, signed) ?: return null,
        number("angle", 0f, -180.0..180.0) ?: return null,
        number("scale", 100f, 50.0..150.0) ?: return null,
        number("vignetteAmount", 0f, signed) ?: return null,
        number("vignetteMidpoint", 50f, 0.0..100.0) ?: return null,
        number("redCyan", 0f, signed) ?: return null,
        number("blueYellow", 0f, signed) ?: return null,
        edge,
    )
}

/** Conservative: unsupported profile, custom straighten or auto-scale must never be treated as neutral. */
fun photoLensCorrectionIsNeutral(params: JsonObject): Boolean = photoLensCorrectionValues(params)?.let {
    it.distortion == 0f && it.vertical == 0f && it.horizontal == 0f && it.angle == 0f &&
        it.scale == 100f && it.vignette == 0f && it.redCyan == 0f && it.blueYellow == 0f
} == true

internal fun photoLensCorrectionUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject =
    buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(key, value)
    }

@Composable
internal fun PhotoCraftLensCorrection(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = photoLensCorrectionValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(
                state.text("These lens settings need Exact parameters. Automatic profiles and drawn straighten lines are preserved but cannot be edited here.", "تحتاج إعدادات العدسة إلى المعاملات الدقيقة. تُحفظ الملفات التلقائية وخطوط التسوية ولا يمكن تعديلها هنا.", "这些镜头设置需要精确参数。自动配置和拉直线会被保留，但无法在此编辑。"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        fun update(key: String, value: JsonElement) {
            onAction(CraftAction.Parameters(PHOTO_LENS_CORRECTION, photoLensCorrectionUpdate(params, key, value).toString()))
        }
        @Composable
        fun slider(key: String, label: String, value: Float, range: ClosedFloatingPointRange<Float>, suffix: String = "") {
            HearthRulerSlider(value, { update(key, JsonPrimitive(it.roundToInt())) }, label,
                "${value.roundToInt()}$suffix", range = range, step = 1f, enabled = enabled)
        }
        var section by remember { mutableIntStateOf(0) }
        val tabs = listOf(state.text("Geometry", "الهندسة", "几何"), state.text("Light", "الإضاءة", "光线"), state.text("Fringe", "الأطراف الملونة", "色边"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { index, label -> HearthChoiceChip(label, index == section, { section = index }, enabled = enabled) }
        }
        when (section) {
            0 -> {
                slider("distortion", state.text("Distortion", "التشوه", "畸变"), values.distortion, -100f..100f)
                slider("vertical", state.text("Vertical perspective", "المنظور الرأسي", "垂直透视"), values.vertical, -100f..100f)
                slider("horizontal", state.text("Horizontal perspective", "المنظور الأفقي", "水平透视"), values.horizontal, -100f..100f)
                slider("angle", state.text("Angle", "الزاوية", "角度"), values.angle, -180f..180f, "°")
                slider("scale", state.text("Scale", "المقياس", "缩放"), values.scale, 50f..150f, "%")
                Text(state.text("Fill outside the image", "ملء خارج الصورة", "图像外填充"), style = HearthType.label, color = HearthColors.textPrimary)
                val edges = listOf("transparency", "edgeExtension", "black", "white")
                val labels = listOf(state.text("Transparent", "شفاف", "透明"), state.text("Extend edge", "تمديد الحافة", "延伸边缘"), state.text("Black", "أسود", "黑色"), state.text("White", "أبيض", "白色"))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    edges.forEachIndexed { index, edge -> HearthChoiceChip(labels[index], values.edge == edge, { update("edge", JsonPrimitive(edge)) }, enabled = enabled) }
                }
            }
            1 -> {
                slider("vignetteAmount", state.text("Corner brightness", "إضاءة الزوايا", "角落亮度"), values.vignette, -100f..100f)
                slider("vignetteMidpoint", state.text("Midpoint", "نقطة الوسط", "中点"), values.midpoint, 0f..100f, "%")
            }
            else -> {
                slider("redCyan", state.text("Red / cyan", "أحمر / سماوي", "红色 / 青色"), values.redCyan, -100f..100f)
                slider("blueYellow", state.text("Blue / yellow", "أزرق / أصفر", "蓝色 / 黄色"), values.blueYellow, -100f..100f)
            }
        }
        Text(state.text("Manual correction starts neutral. Apply saves staged edits; Cancel discards them.", "يبدأ التصحيح اليدوي دون تأثير. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "手动校正初始时无效果。应用保存暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
