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
import kotlin.math.round
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal data class PhotoExposure(val exposure: Float, val offset: Float, val gamma: Float)

/** Match PhotoCraft `adjust_params::from_params`, including its null defaults and clamping. */
internal fun photoExposureValues(params: JsonObject): PhotoExposure? {
    fun number(value: JsonElement?, default: Float, low: Double, high: Double): Float? {
        if (value == null || value is JsonNull) return default
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(low, high)?.toFloat()
    }
    return PhotoExposure(
        number(params["exposure"], 0f, -20.0, 20.0) ?: return null,
        number(params["offset"], 0f, -0.5, 0.5) ?: return null,
        number(params["gamma"], 1f, 0.01, 9.99) ?: return null,
    )
}

/** Invalid native fields are never discarded as a supposedly neutral draft. */
fun photoExposureIsNeutral(params: JsonObject): Boolean =
    photoExposureValues(params)?.let { it.exposure == 0f && it.offset == 0f && it.gamma == 1f } ==
        true

/** Update only selected values; retain any native target and other options verbatim. */
internal fun photoExposureUpdate(
    params: JsonObject,
    exposure: Double? = null,
    offset: Double? = null,
    gamma: Double? = null,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    exposure?.takeIf { it.isFinite() }?.let { put("exposure", it.coerceIn(-20.0, 20.0)) }
    offset?.takeIf { it.isFinite() }?.let { put("offset", it.coerceIn(-0.5, 0.5)) }
    gamma?.takeIf { it.isFinite() }?.let { put("gamma", it.coerceIn(0.01, 9.99)) }
}

/** Stage native values for preview; the workspace's Apply/Cancel controls the commit. */
@Composable
internal fun PhotoCraftExposure(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.exposure"
    val current = photoExposureValues(params)
    fun value(number: Float) = round(number.toDouble() * 100.0) / 100.0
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
                current.exposure,
                { update(photoExposureUpdate(params, exposure = value(it))) },
                state.text("Exposure", "التعريض", "曝光"),
                value(current.exposure).toString(),
                range = -20f..20f,
                step = 0.05f,
                enabled = enabled,
            )
            HearthRulerSlider(
                current.offset,
                { update(photoExposureUpdate(params, offset = value(it))) },
                state.text("Offset", "الإزاحة", "偏移"),
                value(current.offset).toString(),
                range = -0.5f..0.5f,
                step = 0.01f,
                enabled = enabled,
            )
            HearthRulerSlider(
                current.gamma,
                { update(photoExposureUpdate(params, gamma = value(it))) },
                state.text("Gamma", "غاما", "伽马"),
                value(current.gamma).toString(),
                range = 0.01f..9.99f,
                step = 0.01f,
                enabled = enabled,
            )
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoExposureUpdate(params, exposure = 0.0, offset = 0.0, gamma = 1.0)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
