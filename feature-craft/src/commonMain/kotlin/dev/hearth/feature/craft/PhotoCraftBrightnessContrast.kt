package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal data class PhotoBrightnessContrast(
    val brightness: Float,
    val contrast: Float,
    val legacy: Boolean,
)

/** Reflect PhotoCraft's real default values and its legacy-dependent clamping. */
internal fun photoBrightnessContrastValues(params: JsonObject): PhotoBrightnessContrast? {
    fun number(value: JsonElement?, low: Double, high: Double): Float? {
        if (value == null || value is JsonNull) return 0f
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(low, high)?.toFloat()
    }
    val legacyValue = params["legacy"]
    val legacy =
        if (legacyValue == null || legacyValue is JsonNull) false
        else {
            val primitive = legacyValue as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    val brightness = number(params["brightness"], -150.0, 150.0) ?: return null
    val contrast = number(params["contrast"], if (legacy) -100.0 else -50.0, 100.0) ?: return null
    return PhotoBrightnessContrast(brightness, contrast, legacy)
}

/** Invalid settings are never treated as a safe no-op. */
fun photoBrightnessContrastIsNeutral(params: JsonObject): Boolean =
    photoBrightnessContrastValues(params)?.let { it.brightness == 0f && it.contrast == 0f } == true

/** Only the edited values are replaced; other native options and targets remain intact. */
internal fun photoBrightnessContrastUpdate(
    params: JsonObject,
    brightness: Int? = null,
    contrast: Int? = null,
    legacy: Boolean? = null,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    brightness?.let { put("brightness", it.coerceIn(-150, 150)) }
    contrast?.let { put("contrast", it.coerceIn(-100, 100)) }
    legacy?.let { put("legacy", it) }
}

/** Typed controls produce a draft; the editor's Apply/Cancel remains authoritative. */
@Composable
internal fun PhotoCraftBrightnessContrast(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.brightnessContrast"
    val current = photoBrightnessContrastValues(params)
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(
                state.text(
                    "These values are invalid. Reset them to continue.",
                    "القيم غير صالحة. أعد ضبطها للمتابعة.",
                    "这些值无效，请重置后继续。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            HearthRulerSlider(
                current.brightness,
                { update(photoBrightnessContrastUpdate(params, brightness = it.roundToInt())) },
                state.text("Brightness", "السطوع", "亮度"),
                current.brightness.toString(),
                range = -150f..150f,
                step = 1f,
                enabled = enabled,
            )
            HearthRulerSlider(
                current.contrast,
                { update(photoBrightnessContrastUpdate(params, contrast = it.roundToInt())) },
                state.text("Contrast", "التباين", "对比度"),
                current.contrast.toString(),
                range = (if (current.legacy) -100f else -50f)..100f,
                step = 1f,
                enabled = enabled,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Legacy contrast", "التباين القديم", "旧版对比度"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    current.legacy,
                    { update(photoBrightnessContrastUpdate(params, legacy = it)) },
                    enabled = enabled,
                )
            }
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            {
                update(
                    photoBrightnessContrastUpdate(
                        params,
                        brightness = 0,
                        contrast = 0,
                        legacy = false,
                    )
                )
            },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
