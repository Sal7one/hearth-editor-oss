package dev.hearth.feature.craft

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun CraftErrorCard(
    message: String,
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
) {
    val hasActiveSelection = state.photo &&
        "select.deselect" !in state.stagedTools &&
        (state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })
    val asksToMakeSelection = message.contains("make a selection", ignoreCase = true)
    val selectionHint = hasActiveSelection && !asksToMakeSelection &&
        (message.contains("selection", ignoreCase = true) ||
            message.contains("doesn't cover", ignoreCase = true) ||
            message.contains("outside", ignoreCase = true))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = HearthColors.danger, style = HearthType.body)
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selectionHint) {
                HearthButton(
                    state.text("Clear selection", "إلغاء التحديد", "清除选区"),
                    { onAction(CraftAction.ClearSelection) },
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                    enabled = !state.busy,
                )
            }
            HearthButton(
                state.text("Dismiss", "إغلاق", "关闭"),
                { onAction(CraftAction.ClearError) },
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        }
    }
}
