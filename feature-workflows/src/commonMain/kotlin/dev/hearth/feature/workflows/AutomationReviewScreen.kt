package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.AutomationProposal
import dev.hearth.core.model.ProposalDecision
import dev.hearth.core.model.ProposalStatus
import dev.hearth.core.ui.*

@Composable
fun AutomationReviewScreen(
    proposals: List<AutomationProposal>,
    onAction: (StudioAction) -> Unit,
    modifier: Modifier = Modifier,
    language: AppLanguage = AppLanguage.EN,
) {
    val strings = StudioStrings(language)
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDecision by rememberSaveable { mutableStateOf<String?>(null) }
    StudioScreen(
        strings.automation,
        strings.reviewHeading,
        strings.reviewDescription,
        "automation.list",
        language,
        { onAction(StudioAction.Back) },
        modifier,
    ) {
        if (proposals.isEmpty())
            item("empty") {
                HearthEmptyState(strings.noProposals, strings.proposalEmpty, HearthIconName.Shield)
            }
        items(proposals, key = { "proposal:${it.id}" }) { proposal ->
            HearthCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        proposal.workflow.name,
                        style = HearthType.headline,
                        color = HearthColors.textPrimary,
                        modifier = Modifier.semantics { heading() },
                    )
                    HearthBadge(
                        strings.status(proposal.status),
                        tint =
                            if (proposal.status == ProposalStatus.STALE) HearthColors.danger
                            else HearthColors.ember,
                    )
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${strings.project}: ${isolateStudioValue(proposal.projectId)}",
                                style = HearthType.caption,
                                color = HearthColors.textSecondary,
                            )
                            Text(
                                "${strings.revision}: ${isolateStudioValue(proposal.baseRevisionId)}",
                                style = HearthType.caption,
                                color = HearthColors.textSecondary,
                            )
                            if (proposal.rationale.isNotBlank()) {
                                Text(
                                    strings.rationale,
                                    style = HearthType.label,
                                    color = HearthColors.textSecondary,
                                )
                                Text(
                                    proposal.rationale,
                                    style = HearthType.body,
                                    color = HearthColors.textPrimary,
                                )
                            }
                        }
                    }
                    proposal.workflow.steps.forEachIndexed { index, step ->
                        WorkflowStepRow(index, step, strings)
                    }
                    if (proposal.workflow.requiredCapabilities.isNotEmpty())
                        Text(
                            "${strings.requiredFeatures}: ${proposal.workflow.requiredCapabilities.sorted().joinToString(", ", transform = strings::capability)}",
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    if (proposal.status == ProposalStatus.PROPOSED) {
                        HearthButton(
                            strings.approve,
                            {
                                pendingId = proposal.id
                                pendingDecision = ProposalDecision.ACCEPT.name
                            },
                            Modifier.fillMaxWidth(),
                            icon = HearthIconName.Check,
                        )
                        HearthButton(
                            strings.reject,
                            {
                                pendingId = proposal.id
                                pendingDecision = ProposalDecision.REJECT.name
                            },
                            Modifier.fillMaxWidth(),
                            variant = HearthButtonVariant.Secondary,
                        )
                    }
                }
            }
        }
    }
    val pending = proposals.firstOrNull {
        it.id == pendingId && it.status == ProposalStatus.PROPOSED
    }
    val decision = pendingDecision?.let { name ->
        ProposalDecision.entries.firstOrNull { it.name == name }
    }
    if (pending != null && decision != null)
        ReviewDecisionDialog(
            pending.workflow.name,
            decision,
            strings,
            onConfirm = {
                onAction(StudioAction.Review(pending.id, decision))
                pendingId = null
                pendingDecision = null
            },
            onDismiss = {
                pendingId = null
                pendingDecision = null
            },
        )
}
