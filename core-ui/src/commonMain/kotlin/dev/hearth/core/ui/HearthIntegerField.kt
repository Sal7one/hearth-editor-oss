package dev.hearth.core.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection

/** Keeps incomplete typing local while valid values update the preview immediately. */
@Composable
fun HearthIntegerField(
    value: Int,
    range: IntRange,
    label: String,
    onValidValue: (Int) -> Unit,
    modifier: Modifier = Modifier,
    unit: String = "",
    invalidMessage: String,
    rangeMessage: String,
    onInputValidityChange: (Boolean) -> Unit = {},
    enabled: Boolean = true,
) {
    var text by rememberSaveable(label) { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(value, focused) {
        if (!focused && !attempted) text = value.toString()
    }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in range
    LaunchedEffect(valid) { onInputValidityChange(valid) }
    val error =
        when {
            !focused && !attempted -> null
            text.isBlank() && !attempted -> null
            parsed == null -> invalidMessage
            parsed !in range -> rangeMessage
            else -> null
        }
    OutlinedTextField(
        value = text,
        enabled = enabled,
        onValueChange = { input ->
            if (input.length <= 10 && input.all { it.isDigit() }) {
                text = input
                attempted = false
                onInputValidityChange(input.toIntOrNull()?.let { it in range } == true)
                input.toIntOrNull()?.takeIf { it in range }?.let(onValidValue)
            }
        },
        modifier =
            modifier.onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) attempted = error != null
            },
        label = { Text(label, style = HearthType.label) },
        suffix = if (unit.isBlank()) null else ({ Text(unit, style = HearthType.caption) }),
        singleLine = true,
        isError = error != null,
        supportingText = if (error == null) null else ({ Text(error, style = HearthType.caption) }),
        textStyle = HearthType.numeric.copy(textDirection = TextDirection.Ltr),
        keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions =
            KeyboardActions(
                onDone = {
                    attempted = true
                    if (parsed != null && parsed in range) focus.clearFocus()
                }
            ),
        shape = HearthShapes.field,
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedBorderColor = HearthColors.ember,
                unfocusedBorderColor = HearthColors.line,
                focusedContainerColor = HearthColors.surface1,
                unfocusedContainerColor = HearthColors.surface1,
                cursorColor = HearthColors.ember,
            ),
    )
}
