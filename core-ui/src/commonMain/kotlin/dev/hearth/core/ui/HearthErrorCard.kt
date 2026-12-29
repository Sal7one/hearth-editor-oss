package dev.hearth.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun HearthErrorCard(
    summary: String,
    details: String,
    modifier: Modifier = Modifier,
    safeMessage: String? = null,
    actions: List<HearthAction> = emptyList(),
) {
    HearthCard(modifier) {
        HearthFeedback(summary, tone = HearthFeedbackTone.Error)
        Spacer(Modifier.height(12.dp))
        SelectionContainer {
            Text(details, color = HearthColors.textSecondary, style = HearthType.numeric)
        }
        safeMessage?.let {
            Text(it, style = HearthType.body, modifier = Modifier.padding(top = 12.dp))
        }
        actions.forEach { action ->
            HearthButton(
                action.label,
                action.onClick,
                Modifier.fillMaxWidth().padding(top = 8.dp),
                icon = action.icon,
                variant =
                    if (action.emphasized) HearthButtonVariant.Primary
                    else HearthButtonVariant.Secondary,
                enabled = action.enabled,
            )
        }
    }
}
