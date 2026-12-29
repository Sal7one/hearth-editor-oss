package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant

@Composable
fun CraftDraftExitConfirmation(
    state: CraftWorkspaceState,
    onApplyAndLeave: () -> Unit,
    onDiscardAndLeave: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(state.text("Edits in preview", "تعديلات قيد المعاينة", "预览中的编辑")) },
        text = { Text(state.text(
            "Apply these edits before leaving or discard the draft.",
            "طبّق هذه التعديلات قبل الخروج أو تخلّص من المسودة.",
            "离开前应用这些编辑，或丢弃草稿。",
        )) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthButton(
                    state.text("Apply and leave", "تطبيق وخروج", "应用并离开"),
                    onApplyAndLeave,
                    Modifier.fillMaxWidth(),
                    enabled = craftCanApply(state),
                    compact = true,
                )
                HearthButton(
                    state.text("Discard changes", "تجاهل التغييرات", "丢弃更改"),
                    onDiscardAndLeave,
                    Modifier.fillMaxWidth(),
                    variant = HearthButtonVariant.Danger,
                    enabled = !state.busy,
                    compact = true,
                )
                HearthButton(
                    state.text("Keep editing", "متابعة التحرير", "继续编辑"),
                    onClose,
                    Modifier.fillMaxWidth(),
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
            }
        },
    )
}
