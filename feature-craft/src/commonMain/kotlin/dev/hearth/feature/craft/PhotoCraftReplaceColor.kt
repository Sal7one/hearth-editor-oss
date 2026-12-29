package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** PhotoCraft changes colors near the chosen source color, not all colors in the image. */
const val PHOTO_REPLACE_COLOR = "image.adjustments.replaceColor"

internal data class PhotoReplaceColorValues(
    val source: PhotoGalleryColor,
    val fuzziness: Float,
    val hue: Float,
    val saturation: Float,
    val lightness: Float,
)

/** Only edit the global variant; localized samples need a canvas picker and remain intact. */
internal fun photoReplaceColorValues(params: JsonObject): PhotoReplaceColorValues? {
    if (params.containsKey("params")) return null
    val localized = when (val value = params["localized"]) {
        null, JsonNull -> false
        is JsonPrimitive -> value.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    if (localized) return null
    val color = photoGalleryColor(params, JsonObject(emptyMap()), "color")
    if (color == PhotoGalleryColor.Unsupported) return null
    fun number(key: String, fallback: Float, min: Double, max: Double): Float? {
        val raw = params[key] ?: return fallback
        return (raw as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    return PhotoReplaceColorValues(
        color,
        number("fuzziness", 40f, 0.0, 200.0) ?: return null,
        number("hue", 0f, -180.0, 180.0) ?: return null,
        number("saturation", 0f, -100.0, 100.0) ?: return null,
        number("lightness", 0f, -100.0, 100.0) ?: return null,
    )
}

/** Source and range alone cannot change pixels until a color adjustment is made. */
fun photoReplaceColorIsNeutral(params: JsonObject): Boolean = photoReplaceColorValues(params)?.let {
    it.hue == 0f && it.saturation == 0f && it.lightness == 0f
} == true

internal fun photoReplaceColorUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject =
    buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(key, value)
    }

@Composable
internal fun PhotoCraftReplaceColor(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = photoReplaceColorValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(
                state.text("These color settings need Exact parameters; localized sampling is not available here yet.", "تحتاج إعدادات اللون إلى المعاملات الدقيقة؛ أخذ العينات الموضعية غير متاح هنا بعد.", "这些颜色设置需要精确参数；此处暂不支持局部取样。"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        fun update(key: String, value: JsonElement) {
            onAction(CraftAction.Parameters(PHOTO_REPLACE_COLOR, photoReplaceColorUpdate(params, key, value).toString()))
        }
        Text(state.text("Color to match", "اللون المراد مطابقته", "匹配颜色"), style = HearthType.label, color = HearthColors.textPrimary)
        if (values.source == PhotoGalleryColor.SessionDefault) {
            Text(state.text("Using the session foreground color. Choose a swatch to set it explicitly.", "يُستخدم لون المقدمة للجلسة. اختر لوناً لتحديده.", "使用会话前景色。选择色块可明确指定颜色。"), style = HearthType.caption, color = HearthColors.textSecondary)
        }
        val palette = listOf(
            "#000000" to Color(0xff000000), "#ffffff" to Color(0xffffffff),
            "#ff3333" to Color(0xffff3333), "#ffbc42" to Color(0xffffbc42),
            "#52c97f" to Color(0xff52c97f), "#4e8cff" to Color(0xff4e8cff),
            "#d55fbc" to Color(0xffd55fbc),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            palette.forEach { (hex, swatch) ->
                val selected = (values.source as? PhotoGalleryColor.Known)?.channels?.take(3)?.map { (it.doubleOrNull!! * 255).roundToInt() } ==
                    listOf(hex.substring(1, 3).toInt(16), hex.substring(3, 5).toInt(16), hex.substring(5, 7).toInt(16))
                Box(Modifier.size(38.dp).clip(CircleShape).background(swatch)
                    .border(if (selected) 3.dp else 1.dp, if (selected) HearthColors.ember else HearthColors.textSecondary, CircleShape)
                    .clickable(enabled = enabled) { update("color", JsonPrimitive(hex)) }
                    .semantics { contentDescription = "${state.text("Match color", "لون المطابقة", "匹配颜色")} $hex" })
            }
        }
        val source = values.source as? PhotoGalleryColor.Known
        if (source != null) {
            val labels = listOf(state.text("Red", "أحمر", "红"), state.text("Green", "أخضر", "绿"), state.text("Blue", "أزرق", "蓝"))
            source.channels.take(3).forEachIndexed { index, channel ->
                val value = channel.doubleOrNull!!.toFloat()
                HearthRulerSlider(value, { next ->
                    val channels = source.channels.toMutableList()
                    channels[index] = JsonPrimitive((next * 255).roundToInt() / 255.0)
                    update("color", JsonArray(channels))
                }, labels[index], "${(value * 255).roundToInt()}", range = 0f..1f, step = 1f / 255f, enabled = enabled)
            }
        }
        @Composable
        fun slider(key: String, label: String, value: Float, range: ClosedFloatingPointRange<Float>, suffix: String) {
            HearthRulerSlider(value, { update(key, JsonPrimitive(it.roundToInt())) }, label,
                "${value.roundToInt()}$suffix", range = range, step = 1f, enabled = enabled)
        }
        slider("fuzziness", state.text("Color range", "نطاق اللون", "颜色范围"), values.fuzziness, 0f..200f, "")
        slider("hue", state.text("Hue shift", "تغيير الصبغة", "色相偏移"), values.hue, -180f..180f, "°")
        slider("saturation", state.text("Saturation", "التشبع", "饱和度"), values.saturation, -100f..100f, "%")
        slider("lightness", state.text("Lightness", "الإضاءة", "明度"), values.lightness, -100f..100f, "%")
        Text(state.text("Changes colors near the chosen match. The current selection limits the effect. Apply saves staged edits; Cancel discards them.", "يغيّر الألوان القريبة من اللون المختار ضمن التحديد الحالي. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "更改接近所选颜色的区域；当前选区会限制效果。应用保存暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
