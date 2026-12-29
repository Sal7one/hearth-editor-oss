package dev.hearth.feature.compare

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthTextField

internal fun AppLanguage.compareText(en: String, ar: String, zh: String) =
    when (this) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

@Composable
internal fun CompareNumberField(
    value: Double?,
    label: String,
    language: AppLanguage,
    onValue: (Double?) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Double> = -1e6..1e6,
    optional: Boolean = false,
    enabled: Boolean = true,
    onValidityChanged: (Boolean) -> Unit = {},
) {
    var raw by remember(value) { mutableStateOf(value?.let(::compareNumber).orEmpty()) }
    val parsed =
        raw.map {
                when (it) {
                    '−' -> '-'
                    in '٠'..'٩' -> '0' + (it - '٠')
                    in '۰'..'۹' -> '0' + (it - '۰')
                    '٫' -> '.'
                    else -> it
                }
            }
            .joinToString("")
            .toDoubleOrNull()
    val valid = optional && raw.isBlank() || parsed != null && parsed.isFinite() && parsed in range
    val validityCallback by rememberUpdatedState(onValidityChanged)
    LaunchedEffect(valid) { validityCallback(valid) }
    HearthTextField(
        raw,
        {
            raw = it
            val normalized =
                it.map { c ->
                        when (c) {
                            '−' -> '-'
                            in '٠'..'٩' -> '0' + (c - '٠')
                            in '۰'..'۹' -> '0' + (c - '۰')
                            '٫' -> '.'
                            else -> c
                        }
                    }
                    .joinToString("")
            val number = normalized.toDoubleOrNull()
            if (optional && it.isBlank()) onValue(null)
            else if (number != null && number.isFinite() && number in range) onValue(number)
        },
        label,
        modifier,
        enabled = enabled,
        numeric = true,
        error =
            if (valid) null
            else
                language.compareText(
                    "Not saved · enter ${compareNumber(range.start)}–${compareNumber(range.endInclusive)}",
                    "غير محفوظ · أدخل ${compareNumber(range.start)}–${compareNumber(range.endInclusive)}",
                    "未保存 · 输入 ${compareNumber(range.start)}–${compareNumber(range.endInclusive)}",
                ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        labelOutside = LocalDensity.current.fontScale >= 1.5f,
    )
}
