package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal data class PhotoVibrance(val vibrance: Float, val saturation: Float)

/** PhotoCraft's adjustment reader treats absent/null as zero and clamps finite numbers. */
internal fun photoVibranceValues(params: JsonObject): PhotoVibrance? {
    fun number(value: JsonElement?): Float? {
        if (value == null || value is JsonNull) return 0f
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(-100.0, 100.0)?.toFloat()
    }
    return PhotoVibrance(
        number(params["vibrance"]) ?: return null,
        number(params["saturation"]) ?: return null,
    )
}

/** Malformed values cannot be silently removed from the draft as a no-op. */
fun photoVibranceIsNeutral(params: JsonObject): Boolean =
    photoVibranceValues(params)?.let { it.vibrance == 0f && it.saturation == 0f } == true

/** Change only the chosen control, retaining native target and peer settings. */
internal fun photoVibranceUpdate(
    params: JsonObject,
    vibrance: Int? = null,
    saturation: Int? = null,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    vibrance?.let { put("vibrance", it.coerceIn(-100, 100)) }
    saturation?.let { put("saturation", it.coerceIn(-100, 100)) }
}

/** Stages native values for live preview; Apply/Cancel remain the commit boundary. */
@Composable
internal fun PhotoCraftVibrance(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.vibrance"
    val current = photoVibranceValues(params)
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
                current.vibrance,
                { update(photoVibranceUpdate(params, vibrance = it.roundToInt())) },
                state.text("Vibrance", "الحيوية", "自然饱和度"),
                current.vibrance.toString(),
                range = -100f..100f,
                step = 1f,
                enabled = enabled,
            )
            HearthRulerSlider(
                current.saturation,
                { update(photoVibranceUpdate(params, saturation = it.roundToInt())) },
                state.text("Saturation", "التشبّع", "饱和度"),
                current.saturation.toString(),
                range = -100f..100f,
                step = 1f,
                enabled = enabled,
            )
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoVibranceUpdate(params, vibrance = 0, saturation = 0)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
