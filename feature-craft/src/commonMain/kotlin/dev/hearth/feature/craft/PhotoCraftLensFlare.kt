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

internal const val PHOTO_LENS_FLARE = "filter.render.lensFlare"
private val lensFlareTypes = listOf("zoom", "prime35", "prime105", "moviePrime")
internal data class PhotoLensFlareValues(val brightness: Float, val x: Float, val y: Float, val lens: String)

internal fun photoLensFlareValues(params: JsonObject): PhotoLensFlareValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val lens = when (val value = params["lens"]) {
        null -> "zoom"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in lensFlareTypes }?.content ?: return null
        else -> return null
    }
    return PhotoLensFlareValues(number("brightness", 100f, 10.0..300.0) ?: return null,
        number("centerX", .5f, -.5..1.5) ?: return null, number("centerY", .5f, -.5..1.5) ?: return null, lens)
}

internal fun photoLensFlareUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftLensFlare(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoLensFlareValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid lens flare settings. Correct them in exact parameters.", "إعدادات توهج العدسة غير صالحة. صححها في المعاملات الدقيقة.", "镜头光晕设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_LENS_FLARE, photoLensFlareUpdate(params, key, value).toString()))
        HearthRulerSlider(values.brightness, { update("brightness", JsonPrimitive(it.roundToInt())) }, state.text("Flare brightness", "سطوع التوهج", "光晕亮度"), "${values.brightness}%", range = 10f..300f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.x, { update("centerX", JsonPrimitive((it * 100).roundToInt() / 100.0)) }, state.text("Horizontal position", "الموضع الأفقي", "水平位置"), "${(values.x * 100).roundToInt()}%", range = -.5f..1.5f, step = .01f, enabled = enabled)
        HearthRulerSlider(values.y, { update("centerY", JsonPrimitive((it * 100).roundToInt() / 100.0)) }, state.text("Vertical position", "الموضع الرأسي", "垂直位置"), "${(values.y * 100).roundToInt()}%", range = -.5f..1.5f, step = .01f, enabled = enabled)
        Text(state.text("Lens", "العدسة", "镜头"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = listOf("Zoom", "35 mm", "105 mm", state.text("Movie prime", "عدسة سينمائية", "电影定焦"))
            lensFlareTypes.forEachIndexed { index, lens -> HearthChoiceChip(labels[index], values.lens == lens, { update("lens", JsonPrimitive(lens)) }, enabled = enabled) }
        }
        Text(state.text("Position is relative to the image; values outside 0–100% place the light off-canvas. Intensity blends this filter.", "الموضع نسبي للصورة؛ تضع القيم خارج ٠–١٠٠٪ الإضاءة خارج اللوحة. تمزج الشدة المرشح.", "位置相对于图像；0–100% 以外的值将光源放在画布外。强度控制滤镜混合。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
