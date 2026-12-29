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

const val PHOTO_FIELD_BLUR = "filter.blurGallery.fieldBlur"
internal data class PhotoFieldBlurValues(val blur: Float, val x: Float, val y: Float)

/** Only native flat single-pin fields; explicit pin arrays are never replaced by this editor. */
internal fun photoFieldBlurValues(params: JsonObject): PhotoFieldBlurValues? {
    if ("pins" in params) return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoFieldBlurValues(number("blur", 15f, 0.0..500.0) ?: return null,
        number("centerX", .5f, 0.0..1.0) ?: return null,
        number("centerY", .5f, 0.0..1.0) ?: return null)
}

internal fun photoFieldBlurUpdate(params: JsonObject, key: String, value: Double): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftFieldBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoFieldBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Multiple pins or custom field values require exact parameters; existing values are preserved.", "تحتاج النقاط المتعددة أو القيم المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "多个控制点或自定义值需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: Double) = onAction(CraftAction.Parameters(PHOTO_FIELD_BLUR, photoFieldBlurUpdate(params, key, value).toString()))
        HearthRulerSlider(values.blur, { update("blur", it.roundToInt().toDouble()) }, state.text("Blur radius", "نصف قطر التمويه", "模糊半径"), "${values.blur} px", range = 0f..500f, step = 1f, enabled = enabled)
        Text(state.text("With one pin, PhotoCraft applies an even blur across the image. Multiple pins require exact parameters.", "بنقطة واحدة يطبق PhotoCraft تمويهاً متساوياً على الصورة. تحتاج النقاط المتعددة إلى المعاملات الدقيقة.", "只有一个控制点时，PhotoCraft 会在整张图像上均匀模糊。多个控制点需要精确参数。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
