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

internal const val PHOTO_LIGHTING = "filter.render.lightingEffects"
private val photoLightTypes = listOf("spot", "point", "infinite")
internal data class PhotoLightingValues(val type: String, val x: Float, val y: Float, val height: Float, val intensity: Float, val exposure: Float, val ambience: Float, val angle: Float, val elevation: Float)

/** The visual editor handles the native flat single-light form, preserving other fields. */
internal fun photoLightingValues(params: JsonObject): PhotoLightingValues? {
    if ("lights" in params) return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val type = when (val value = params["lightType"]) {
        null -> "spot"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in photoLightTypes }?.content ?: return null
        else -> return null
    }
    return PhotoLightingValues(type,
        number("lightX", .25f, 0.0..1.0) ?: return null,
        number("lightY", .2f, 0.0..1.0) ?: return null,
        number("lightZ", .6f, 0.0..2.0) ?: return null,
        number("intensity", 75f, -100.0..100.0) ?: return null,
        number("exposure", 0f, -100.0..100.0) ?: return null,
        number("ambience", 8f, -100.0..100.0) ?: return null,
        number("angle", 135f, -180.0..180.0) ?: return null,
        number("elevation", 45f, 0.0..90.0) ?: return null)
}

internal fun photoLightingUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftLighting(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoLightingValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Multiple lights or custom values require exact parameters; existing settings are preserved.", "تحتاج الأضواء المتعددة أو القيم المخصصة إلى المعاملات الدقيقة وتبقى الإعدادات محفوظة.", "多个光源或自定义值需要精确参数，现有设置会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Light", "الإضاءة", "光源"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Position", "الموضع", "位置"), page == 1, { page = 1 })
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_LIGHTING, photoLightingUpdate(params, key, value).toString()))
        @Composable fun slider(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float = 1f) {
            HearthRulerSlider(value, { update(key, JsonPrimitive((it * 100).roundToInt() / 100.0)) }, label, value.toString(), range = range, step = step, enabled = enabled)
        }
        if (page == 0) {
            val labels = listOf(state.text("Spot", "بقعة", "聚光"), state.text("Point", "نقطة", "点光"), state.text("Infinite", "بعيد", "平行光"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                photoLightTypes.forEachIndexed { index, type -> HearthChoiceChip(labels[index], values.type == type, { update("lightType", JsonPrimitive(type)) }, enabled = enabled) }
            }
            slider(state.text("Light strength", "قوة الإضاءة", "光照强度"), "intensity", values.intensity, -100f..100f)
            slider(state.text("Exposure", "التعريض", "曝光"), "exposure", values.exposure, -100f..100f)
            slider(state.text("Ambient light", "الإضاءة المحيطة", "环境光"), "ambience", values.ambience, -100f..100f)
        } else if (values.type == "infinite") {
            slider(state.text("Light angle", "زاوية الضوء", "光源角度"), "angle", values.angle, -180f..180f)
            slider(state.text("Elevation", "الارتفاع", "仰角"), "elevation", values.elevation, 0f..90f)
        } else {
            slider(state.text("Light X", "الإضاءة أفقياً", "光源 X"), "lightX", values.x, 0f..1f, .01f)
            slider(state.text("Light Y", "الإضاءة رأسياً", "光源 Y"), "lightY", values.y, 0f..1f, .01f)
            slider(state.text("Light height", "ارتفاع الإضاءة", "光源高度"), "lightZ", values.height, 0f..2f, .01f)
        }
        Text(state.text("Position is relative to the image. Color, texture and additional light settings remain in exact parameters. Intensity blends the effect.", "الموضع نسبي للصورة. تبقى إعدادات اللون والملمس والإضاءة الإضافية في المعاملات الدقيقة. تمزج الشدة التأثير.", "位置相对于图像。颜色、纹理及其他光照设置保留在精确参数中。强度控制效果混合。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
