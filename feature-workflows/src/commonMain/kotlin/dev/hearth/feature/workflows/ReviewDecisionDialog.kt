package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.ProposalDecision
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthSheet
import dev.hearth.core.ui.HearthSheetHeight
import dev.hearth.core.ui.HearthType

/** A review is a saved decision, never an edit or a workflow execution. */
@Composable
internal fun ReviewDecisionDialog(
    workflowName: String,
    decision: ProposalDecision,
    strings: StudioStrings,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val decisionLabel =
        if (decision == ProposalDecision.ACCEPT) strings.recordApproval else strings.recordRejection
    val decisionVariant =
        if (decision == ProposalDecision.ACCEPT) HearthButtonVariant.Primary
        else HearthButtonVariant.Danger
    HearthSheet(
        title = strings.reviewDecisionTitle,
        onDismissRequest = onDismiss,
        closeLabel = strings.cancel,
        height = HearthSheetHeight.Half,
        footer = {
            if (largeText) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthButton(
                        strings.cancel,
                        onDismiss,
                        Modifier.fillMaxWidth(),
                        variant = HearthButtonVariant.Secondary,
                    )
                    HearthButton(
                        decisionLabel,
                        onConfirm,
                        Modifier.fillMaxWidth(),
                        variant = decisionVariant,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthButton(
                        strings.cancel,
                        onDismiss,
                        Modifier.weight(1f),
                        variant = HearthButtonVariant.Secondary,
                    )
                    HearthButton(
                        decisionLabel,
                        onConfirm,
                        Modifier.weight(1f),
                        variant = decisionVariant,
                    )
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                isolateStudioValue(workflowName),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
            )
            Text(
                strings.reviewDecisionDetail,
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        }
    }
}
