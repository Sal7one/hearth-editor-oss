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

internal const val PHOTO_EMBOSS = "filter.stylize.emboss"
internal data class PhotoEmbossValues(val angle: Float, val height: Float, val amount: Float)

/** Native defaults are non-neutral; the surrounding intensity draft starts at zero. */
internal fun photoEmbossValues(params: JsonObject): PhotoEmbossValues? {
    fun number(key: String, default: Float, min: Double, max: Double): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    return PhotoEmbossValues(
        number("angle", 135f, -180.0, 180.0) ?: return null,
        number("height", 3f, 1.0, 100.0) ?: return null,
        number("amount", 100f, 1.0, 500.0) ?: return null,
    )
}

internal fun photoEmbossUpdate(params: JsonObject, key: String, value: Float): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value.roundToInt())
}

@Composable
internal fun PhotoCraftEmboss(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoEmbossValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid emboss settings. Correct them in exact parameters.", "إعدادات النقش غير صالحة. صححها في المعاملات الدقيقة.", "浮雕设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(PHOTO_EMBOSS, photoEmbossUpdate(params, key, value).toString()))
        HearthRulerSlider(values.angle, { update("angle", it) }, state.text("Angle", "الزاوية", "角度"), "${values.angle}°", range = -180f..180f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.height, { update("height", it) }, state.text("Height", "الارتفاع", "高度"), "${values.height} px", range = 1f..100f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.amount, { update("amount", it) }, state.text("Relief amount", "مقدار النقش", "浮雕强度"), "${values.amount}%", range = 1f..500f, step = 1f, enabled = enabled)
        Text(state.text("Intensity blends the emboss effect into your preview. Apply saves staged filters; Cancel discards them.", "تمزج الشدة تأثير النقش في المعاينة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制预览中的浮雕混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
