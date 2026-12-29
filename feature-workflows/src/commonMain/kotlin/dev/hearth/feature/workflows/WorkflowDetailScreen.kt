package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.WorkflowDefinition
import dev.hearth.core.ui.*

@Composable
fun WorkflowDetailScreen(
    workflow: WorkflowDefinition?,
    onAction: (StudioAction) -> Unit,
    modifier: Modifier = Modifier,
    language: AppLanguage = AppLanguage.EN,
) {
    val strings = StudioStrings(language)
    if (workflow == null) {
        StudioScreen(
            strings.workflows,
            strings.missingWorkflow,
            strings.missingWorkflowDetail,
            "workflows.missing",
            language,
            { onAction(StudioAction.OpenWorkflows) },
            modifier,
        ) {
            item("missing") {
                HearthEmptyState(
                    strings.missingWorkflow,
                    strings.missingWorkflowDetail,
                    HearthIconName.Warning,
                    action =
                        HearthAction(
                            "workflows.list",
                            strings.backToWorkflows,
                            HearthIconName.Back,
                            { onAction(StudioAction.OpenWorkflows) },
                        ),
                )
            }
        }
        return
    }
    StudioScreen(
        strings.workflows,
        workflow.name,
        strings.planDetail,
        "workflows.detail",
        language,
        { onAction(StudioAction.Back) },
        modifier,
    ) {
        item("summary") {
            HearthCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HearthBadge(strings.savedPlan, tint = HearthColors.ember)
                    Text(
                        strings.stepCount(workflow.steps.size),
                        style = HearthType.title,
                        color = HearthColors.textPrimary,
                    )
                    if (workflow.description.isNotBlank())
                        Text(
                            workflow.description,
                            style = HearthType.body,
                            color = HearthColors.textSecondary,
                        )
                }
            }
        }
        item("steps-heading") {
            Text(
                strings.startingPlan,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
        }
        itemsIndexed(workflow.steps, key = { _, step -> "step:${step.id}" }) { index, step ->
            HearthCard(Modifier.fillMaxWidth()) { WorkflowStepRow(index, step, strings) }
        }
        item("capabilities") {
            HearthCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        strings.requiredFeatures,
                        style = HearthType.headline,
                        color = HearthColors.textPrimary,
                    )
                    workflow.requiredCapabilities.sorted().forEach { id ->
                        Text(
                            strings.capability(id),
                            style = HearthType.body,
                            color = HearthColors.textSecondary,
                        )
                    }
                }
            }
        }
        item("plan-only") {
            Text(strings.planOnly, style = HearthType.body, color = HearthColors.textSecondary)
        }
    }
}
