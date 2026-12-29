package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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

internal const val PHOTO_CLOUDS = "filter.render.clouds"
internal const val PHOTO_DIFFERENCE_CLOUDS = "filter.render.differenceClouds"
internal const val PHOTO_FIBERS = "filter.render.fibers"
internal val photoRenderedTextureTools = setOf(PHOTO_CLOUDS, PHOTO_DIFFERENCE_CLOUDS, PHOTO_FIBERS)
internal data class PhotoRenderedTextureValues(val seed: Long, val variance: Float?, val strength: Float?)

internal fun photoRenderedTextureValues(id: String, params: JsonObject): PhotoRenderedTextureValues? {
    if (id !in photoRenderedTextureTools) return null
    val seed = when (val value = params["seed"]) {
        null -> 0L
        is JsonPrimitive -> value.takeUnless { it.isString }?.longOrNull?.takeIf { it in 0L..4294967295L } ?: return null
        else -> return null
    }
    fun number(key: String, default: Float): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 1.0..64.0 }?.toFloat()
    }
    return if (id == PHOTO_FIBERS) PhotoRenderedTextureValues(seed, number("variance", 16f) ?: return null,
        number("strength", 4f) ?: return null) else PhotoRenderedTextureValues(seed, null, null)
}

internal fun photoRenderedTextureUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftRenderedTexture(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoRenderedTextureValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid texture settings. Correct them in exact parameters.", "إعدادات الملمس غير صالحة. صححها في المعاملات الدقيقة.", "纹理设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(id, photoRenderedTextureUpdate(params, key, value).toString()))
        values.variance?.let { variance -> HearthRulerSlider(variance, { update("variance", JsonPrimitive(it.roundToInt())) }, state.text("Variance", "التباين العشوائي", "变化量"), variance.toString(), range = 1f..64f, step = 1f, enabled = enabled) }
        values.strength?.let { strength -> HearthRulerSlider(strength, { update("strength", JsonPrimitive(it.roundToInt())) }, state.text("Strength", "القوة", "强度"), strength.toString(), range = 1f..64f, step = 1f, enabled = enabled) }
        Text(state.text("Pattern seed", "بذرة النمط", "图案种子") + " · ${values.seed}", style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0L, 1L, 17L, 42L).forEach { seed -> HearthChoiceChip(seed.toString(), values.seed == seed, { update("seed", JsonPrimitive(seed)) }, enabled = enabled) }
        }
        PhotoCraftGalleryColorControl(state, id, params, JsonObject(emptyMap()), enabled) { changed ->
            onAction(CraftAction.Parameters(id, changed.toString()))
        }
        Text(state.text("The chosen seed is saved with the effect. Intensity blends the preview; Apply saves staged filters and Cancel discards them.", "تُحفظ البذرة مع التأثير. تمزج الشدة المعاينة؛ يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "所选种子随效果保存。强度混合预览；应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
