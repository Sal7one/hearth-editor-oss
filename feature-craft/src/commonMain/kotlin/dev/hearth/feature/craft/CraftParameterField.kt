package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

private fun prettyKeyLabel(key: String): String =
    key.replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace('_', ' ')
        .replaceFirstChar { it.uppercase() }

@Composable
internal fun CraftParameterField(
    p: CraftParameter,
    value: JsonElement?,
    enabled: Boolean,
    onValue: (JsonElement?) -> Unit,
) {
    val label = remember(p.key) { prettyKeyLabel(p.key) }
    val string = when (value) {
        is JsonPrimitive -> value.contentOrNull.orEmpty()
        is JsonArray, is JsonObject -> value.toString()
        else -> ""
    }

    when (p.kind) {
        CraftParameterKind.ENUM -> {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = HearthType.label, color = HearthColors.textPrimary)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    p.options.forEach { option ->
                        HearthChoiceChip(
                            option.replace(Regex("([a-z])([A-Z])"), "$1 $2")
                                .replaceFirstChar { it.uppercase() },
                            string.equals(option, ignoreCase = true),
                            { onValue(JsonPrimitive(option)) },
                            enabled = enabled,
                        )
                    }
                }
            }
        }

        CraftParameterKind.BOOL -> {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = HearthType.label, color = HearthColors.textPrimary)
                Switch(
                    (value as? JsonPrimitive)?.booleanOrNull ?: false,
                    { onValue(JsonPrimitive(it)) },
                    enabled = enabled,
                )
            }
        }

        CraftParameterKind.COLOR -> {
            val currentHex = normalizeCraftHexColor(string) ?: "#ffffff"
            var hexInput by remember(p.key, currentHex) { mutableStateOf(currentHex) }
            val normalized = remember(hexInput) { normalizeCraftHexColor(hexInput) }
            val previewColor = remember(normalized) { parseHexColorOrNull(normalized) }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = HearthType.label, color = HearthColors.textPrimary)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (previewColor != null) {
                            Box(
                                Modifier.size(16.dp)
                                    .clip(CircleShape)
                                    .background(previewColor)
                                    .border(1.dp, HearthColors.line, CircleShape)
                            )
                        }
                        Text(
                            normalized ?: hexInput,
                            style = HearthType.caption,
                            color = if (normalized != null) HearthColors.textSecondary else HearthColors.warning,
                        )
                    }
                }
                PhotoColorSwatchRow(
                    selectedHex = normalized,
                    enabled = enabled,
                    onSelect = { hex ->
                        hexInput = hex
                        onValue(JsonPrimitive(hex))
                    },
                )
                HearthTextField(
                    hexInput,
                    { typed ->
                        hexInput = typed.take(24)
                        normalizeCraftHexColor(typed)?.let { onValue(JsonPrimitive(it)) }
                    },
                    "#rrggbb",
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                    error = if (hexInput.isNotBlank() && normalized == null) "Use hex like #ff6b35 or rgb(255,107,53)" else null,
                )
            }
        }

        CraftParameterKind.NUMBER -> {
            var editNumber by remember(p.key) { mutableStateOf(false) }
            val min = p.min
            val max = p.max
            val hasSlider = min != null && max != null && min < max && (max - min) <= 20_000.0
            val suffix = p.unit?.let { if (it == "%" || it == "°") it else " $it" }.orEmpty()

            if (hasSlider && min != null && max != null) {
                val limits = min.toFloat()..max.toFloat()
                val amount =
                    (value as? JsonPrimitive)?.floatOrNull
                        ?: (p.default as? JsonPrimitive)?.floatOrNull
                        ?: 0f.coerceIn(limits)
                val step = when {
                    p.integral -> if ((max - min) > 500) 2f else 1f
                    (max - min) <= 10.0 -> 0.05f
                    else -> 0.5f
                }
                val display = if (p.integral) "${amount.roundToInt()}$suffix"
                else "${round(amount.toDouble() * 100.0) / 100.0}$suffix"
                HearthRulerSlider(
                    amount.coerceIn(limits),
                    { number ->
                        onValue(
                            if (p.integral) JsonPrimitive(number.roundToInt())
                            else JsonPrimitive(round(number.toDouble() * 100.0) / 100.0)
                        )
                    },
                    label,
                    display,
                    range = limits,
                    step = step,
                    enabled = enabled,
                    onEditValue = { editNumber = !editNumber },
                )
            }
            if (!hasSlider || editNumber) {
                var entry by remember(p.key, string) { mutableStateOf(string) }
                val parsed = remember(entry, min, max, p.integral) {
                    if (entry.isBlank()) null else normalizeCraftNumber(entry, min, max, p.integral)
                }
                val rangeHint = buildString {
                    if (min != null && max != null) {
                        val lo = if (p.integral) min.roundToInt().toString() else min.toString()
                        val hi = if (p.integral) max.roundToInt().toString() else max.toString()
                        append("$lo to $hi")
                    }
                    p.unit?.let {
                        if (isNotEmpty()) append(" ")
                        append(it)
                    }
                }.ifBlank { p.description }
                val rawNum = normalizeDigitsAndUnits(entry).toDoubleOrNull()
                val clampedNote =
                    if (rawNum != null && ((min != null && rawNum < min) || (max != null && rawNum > max)))
                        "Auto-clamped to $rangeHint"
                    else null
                HearthTextField(
                    entry,
                    { text ->
                        entry = text.take(32)
                        if (text.isBlank()) onValue(null)
                        else normalizeCraftNumber(text, min, max, p.integral)?.let(onValue)
                    },
                    label,
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                    supportingText = clampedNote ?: rangeHint,
                    error = if (entry.isNotBlank() && parsed == null) "Enter a valid number ($rangeHint)" else null,
                    labelOutside = true,
                )
            }
        }

        CraftParameterKind.ARRAY, CraftParameterKind.OBJECT -> {
            var entry by remember(p.key, string) { mutableStateOf(string) }
            val parsed = remember(entry) { craftTypedParameterEntryValue(p, entry) }
            val invalid = entry.isNotBlank() && parsed == null
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HearthTextField(
                    entry,
                    { text ->
                        entry = text
                        if (text.isBlank()) onValue(null)
                        else craftTypedParameterEntryValue(p, text)?.let(onValue)
                    },
                    label,
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                    supportingText = p.description,
                    error = if (invalid) {
                        if (p.kind == CraftParameterKind.ARRAY) "Enter comma-separated values or JSON array like [100, 100]"
                        else "Enter a valid JSON object like {...}"
                    } else null,
                    labelOutside = true,
                )
            }
        }

        CraftParameterKind.STRING -> {
            var entry by remember(p.key, string) { mutableStateOf(string) }
            HearthTextField(
                entry,
                { text ->
                    entry = text
                    onValue(craftParameterEntryValue(text))
                },
                label,
                Modifier.fillMaxWidth(),
                enabled = enabled,
                supportingText = p.description.take(120),
                labelOutside = true,
            )
        }
    }
}
