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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private data class TonalSpec(val key: String, val default: Int, val minimum: Int, val maximum: Int)

private fun tonalSpec(id: String): TonalSpec? =
    when (id) {
        "image.adjustments.posterize" -> TonalSpec("levels", 4, 2, 255)
        "image.adjustments.threshold" -> TonalSpec("level", 128, 1, 255)
        else -> null
    }

/** PhotoCraft clamps finite numeric values and rounds each tonal parameter. */
internal fun photoTonalEffectValue(id: String, params: JsonObject): Int? {
    val spec = tonalSpec(id) ?: return null
    val raw = params[spec.key] ?: return spec.default
    if (raw is JsonNull) return spec.default
    val primitive = raw as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    val value = primitive.doubleOrNull?.takeIf { it.isFinite() } ?: return null
    return value.coerceIn(spec.minimum.toDouble(), spec.maximum.toDouble()).roundToInt()
}

/** Update only the represented native parameter; preserve targets and every peer field. */
internal fun photoTonalEffectUpdate(id: String, params: JsonObject, value: Int): JsonObject? {
    val spec = tonalSpec(id) ?: return null
    if (photoTonalEffectValue(id, params) == null) return null
    return buildJsonObject {
        params.forEach { (key, item) -> put(key, item) }
        put(spec.key, value.coerceIn(spec.minimum, spec.maximum))
    }
}

/** Explicit reset repairs a malformed represented value without altering unrelated parameters. */
internal fun photoTonalEffectReset(id: String, params: JsonObject): JsonObject? {
    val spec = tonalSpec(id) ?: return null
    return buildJsonObject {
        params.forEach { (key, item) -> put(key, item) }
        put(spec.key, spec.default)
    }
}

/** Native Posterize or Threshold, staged only; the shared intensity slider controls strength. */
@Composable
internal fun PhotoCraftTonalEffects(
    state: CraftWorkspaceState,
    id: String,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val spec = tonalSpec(id) ?: return
    val current = photoTonalEffectValue(id, params)
    fun update(next: JsonObject?) {
        if (next != null) onAction(CraftAction.Parameters(id, next.toString()))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(
                state.text(
                    "This value is invalid. Reset it to continue.",
                    "القيمة غير صالحة. أعد ضبطها للمتابعة.",
                    "此值无效，请重置后继续。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            HearthRulerSlider(
                current.toFloat(),
                { update(photoTonalEffectUpdate(id, params, it.roundToInt())) },
                if (spec.key == "levels") state.text("Levels", "المستويات", "色阶")
                else state.text("Threshold", "العتبة", "阈值"),
                current.toString(),
                range = spec.minimum.toFloat()..spec.maximum.toFloat(),
                step = 1f,
                enabled = enabled,
            )
            if (
                (state.parameters["$id:intensity"]?.toIntOrNull() ?: craftDefaultIntensity(id)) == 0
            )
                Text(
                    state.text(
                        "Raise Intensity below to preview this effect.",
                        "ارفع الشدة أدناه لمعاينة التأثير.",
                        "提高下方强度以预览此效果。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoTonalEffectReset(id, params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
