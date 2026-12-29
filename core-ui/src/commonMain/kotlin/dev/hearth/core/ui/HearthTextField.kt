package dev.hearth.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection

@Composable
fun HearthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: String? = null,
    supportingText: String? = null,
    singleLine: Boolean = true,
    numeric: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    labelOutside: Boolean = false,
) {
    @Composable
    fun Field(fieldModifier: Modifier) {
        OutlinedTextField(
            value,
            onValueChange,
            fieldModifier,
            enabled = enabled,
            singleLine = singleLine,
            label = if (labelOutside) null else ({ Text(label, style = HearthType.label) }),
            isError = error != null,
            supportingText =
                if (error != null || supportingText != null)
                    ({ Text(error ?: supportingText.orEmpty(), style = HearthType.caption) })
                else null,
            textStyle =
                if (numeric) HearthType.numeric.copy(textDirection = TextDirection.Ltr)
                else HearthType.body,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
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
    if (labelOutside) {
        Column(modifier) {
            Text(label, style = HearthType.label, color = HearthColors.textSecondary)
            Field(Modifier.fillMaxWidth().semantics { contentDescription = label })
        }
    } else Field(modifier)
}
