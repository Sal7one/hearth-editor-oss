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

internal const val PHOTO_SHAPE_BLUR = "filter.blur.shapeBlur"
private val photoBlurShapes = listOf("circle", "ring", "square", "diamond", "triangle", "hexagon", "star", "heart", "cross")
internal data class PhotoShapeBlurValues(val radius: Float, val shape: String)

/** PhotoCraft uses a pixel radius in 5–1000 and an explicitly selected aperture shape. */
internal fun photoShapeBlurValues(params: JsonObject): PhotoShapeBlurValues? {
    val radius = when (val value = params["radius"]) {
        null -> 10f
        is JsonPrimitive -> value.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 5.0..1000.0 }?.toFloat() ?: return null
        else -> return null
    }
    val shape = when (val value = params["shape"]) {
        null -> "circle"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in photoBlurShapes }?.content ?: return null
        else -> return null
    }
    return PhotoShapeBlurValues(radius, shape)
}

internal fun photoShapeBlurUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftShapeBlur(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoShapeBlurValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid shape blur settings. Correct them in exact parameters.", "إعدادات ضبابية الشكل غير صالحة. صححها في المعاملات الدقيقة.", "形状模糊设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_SHAPE_BLUR, photoShapeBlurUpdate(params, key, value).toString()))
        HearthRulerSlider(values.radius, { update("radius", JsonPrimitive(it.roundToInt())) },
            state.text("Radius", "نصف القطر", "半径"), "${values.radius} px", range = 5f..1000f, step = 1f, enabled = enabled)
        Text(state.text("Shape", "الشكل", "形状"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            photoBlurShapes.forEach { shape -> HearthChoiceChip(shape, values.shape == shape, { update("shape", JsonPrimitive(shape)) }, enabled = enabled) }
        }
        Text(state.text("Apply saves the staged filters; Cancel discards them.", "يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
