package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

const val PHOTO_GAUSSIAN_BLUR = "filter.blur.gaussianBlur"
const val PHOTO_GAUSSIAN_DRAFT_DEFAULT = "{\"radius\":0}"
internal const val PHOTO_BOX_BLUR = "filter.blur.boxBlur"
internal const val PHOTO_MOTION_BLUR = "filter.blur.motionBlur"
internal const val PHOTO_SURFACE_BLUR = "filter.blur.surfaceBlur"
internal val photoBlurControls = setOf(PHOTO_GAUSSIAN_BLUR, PHOTO_BOX_BLUR, PHOTO_MOTION_BLUR, PHOTO_SURFACE_BLUR)
internal data class PhotoBlurValues(val size: Float, val secondary: Float?)

/** Strict new-call bounds and defaults from PhotoCraft filters.rs and validation.rs. */
internal fun photoBlurValues(id: String, params: JsonObject): PhotoBlurValues? {
    fun number(key: String, default: Double, min: Double, max: Double): Float? {
        val element = params[key] ?: return default.toFloat()
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    return when (id) {
        PHOTO_GAUSSIAN_BLUR -> {
            val radius = number("radius", 0.0, 0.0, 1000.0) ?: return null
            if (radius in 0f..<.1f && radius != 0f) return null
            PhotoBlurValues(radius, null)
        }
        PHOTO_BOX_BLUR -> PhotoBlurValues(number("radius", 1.0, 1.0, 2000.0) ?: return null, null)
        PHOTO_MOTION_BLUR -> PhotoBlurValues(number("distance", 10.0, 1.0, 2000.0) ?: return null, number("angle", 0.0, -360.0, 360.0) ?: return null)
        PHOTO_SURFACE_BLUR -> PhotoBlurValues(number("radius", 5.0, 1.0, 100.0) ?: return null, number("threshold", 15.0, 2.0, 255.0) ?: return null)
        else -> null
    }
}

internal fun photoBlurUpdate(params: JsonObject, key: String, value: Float): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftBlur(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoBlurValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Blur parameters are invalid. Reset them in exact parameters.", "إعدادات التمويه غير صالحة. أعد ضبطها في المعاملات الدقيقة.", "模糊参数无效，请在精确参数中重置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(id, photoBlurUpdate(params, key, value).toString()))
        val min = if (id == PHOTO_GAUSSIAN_BLUR) 0f else 1f
        val max = when (id) { PHOTO_GAUSSIAN_BLUR -> 1000f; PHOTO_SURFACE_BLUR -> 100f; else -> 2000f }
        var full by remember(id) { mutableStateOf(false) }
        val wide = full || values.size > 50f
        val key = if (id == PHOTO_MOTION_BLUR) "distance" else "radius"
        val label = if (id == PHOTO_MOTION_BLUR) state.text("Distance", "المسافة", "距离") else state.text("Radius", "نصف القطر", "半径")
        HearthRulerSlider(values.size, { update(key, (it * 10f).roundToInt() / 10f) }, label, "${values.size} px", range = min..(if (wide) max else 50f), step = .1f, enabled = enabled)
        when (id) {
            PHOTO_MOTION_BLUR -> HearthRulerSlider(values.secondary!!, { update("angle", it.roundToInt().toFloat()) }, state.text("Angle", "الزاوية", "角度"), "${values.secondary}°", range = -360f..360f, step = 1f, enabled = enabled)
            PHOTO_SURFACE_BLUR -> HearthRulerSlider(values.secondary!!, { update("threshold", it.roundToInt().toFloat()) }, state.text("Threshold", "الحد", "阈值"), values.secondary.toString(), range = 2f..255f, step = 1f, enabled = enabled)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Fine", "دقيق", "精细"), !wide, { full = false }, enabled = enabled && values.size <= 50f)
            HearthChoiceChip(state.text("Full range", "النطاق الكامل", "完整范围"), wide, { full = true }, enabled = enabled)
        }
    }
}
