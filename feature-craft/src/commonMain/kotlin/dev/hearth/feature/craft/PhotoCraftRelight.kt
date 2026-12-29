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

internal const val PHOTO_RELIGHT = "filter.render.relight"
internal data class PhotoRelightValues(val angle: Float, val elevation: Float, val intensity: Float, val ambient: Float, val warmth: Float, val softness: Float)

/** Defaults and bounds match the pinned PhotoCraft relight command. */
internal fun photoRelightValues(params: JsonObject): PhotoRelightValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoRelightValues(
        number("angle", 45f, -180.0..180.0) ?: return null,
        number("elevation", 40f, 0.0..90.0) ?: return null,
        number("intensity", 40f, 0.0..100.0) ?: return null,
        number("ambient", 55f, 0.0..100.0) ?: return null,
        number("warmth", 0f, -100.0..100.0) ?: return null,
        number("softness", 25f, 1.0..100.0) ?: return null,
    )
}

internal fun photoRelightUpdate(params: JsonObject, key: String, value: Int): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftRelight(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoRelightValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid relight settings. Correct them in exact parameters.", "إعدادات الإضاءة غير صالحة. صححها في المعاملات الدقيقة.", "重新打光设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var page by remember { mutableIntStateOf(0) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Light", "الإضاءة", "光照"), page == 0, { page = 0 })
            HearthChoiceChip(state.text("Appearance", "المظهر", "外观"), page == 1, { page = 1 })
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(PHOTO_RELIGHT, photoRelightUpdate(params, key, value.roundToInt()).toString()))
        @Composable fun slider(label: String, key: String, value: Float, range: ClosedFloatingPointRange<Float>, suffix: String = "") {
            HearthRulerSlider(value, { update(key, it) }, label, "$value$suffix", range = range, step = 1f, enabled = enabled)
        }
        if (page == 0) {
            slider(state.text("Direction", "الاتجاه", "方向"), "angle", values.angle, -180f..180f, "°")
            slider(state.text("Elevation", "الارتفاع", "仰角"), "elevation", values.elevation, 0f..90f, "°")
            slider(state.text("Light strength", "قوة الإضاءة", "光照强度"), "intensity", values.intensity, 0f..100f, "%")
        } else {
            slider(state.text("Ambient light", "الإضاءة المحيطة", "环境光"), "ambient", values.ambient, 0f..100f, "%")
            slider(state.text("Warmth", "الدفء", "暖度"), "warmth", values.warmth, -100f..100f)
            slider(state.text("Softness", "النعومة", "柔和度"), "softness", values.softness, 1f..100f, "%")
        }
        Text(state.text("The separate Intensity control blends this effect. Apply saves staged filters; Cancel discards them.", "يمزج عنصر الشدة المنفصل هذا التأثير. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "单独的强度控件用于混合此效果。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
