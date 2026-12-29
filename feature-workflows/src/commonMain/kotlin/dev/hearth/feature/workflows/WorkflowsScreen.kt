package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.WorkflowDefinition
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthEmptyState
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag

@Composable
fun WorkflowsScreen(
    workflows: List<WorkflowDefinition>,
    onAction: (StudioAction) -> Unit,
    modifier: Modifier = Modifier,
    language: AppLanguage = AppLanguage.EN,
    recipeLibrary: (@Composable () -> Unit)? = null,
) {
    val strings = StudioStrings(language)
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    StudioScreen(
        strings.workflows,
        strings.workflowHeading,
        strings.workflowDescription,
        "workflows.list",
        language,
        { onAction(StudioAction.Back) },
        modifier,
    ) {
        recipeLibrary?.let { item("craft-workflows") { it() } }
        if (workflows.isEmpty())
            item("empty") {
                HearthEmptyState(strings.noWorkflows, strings.workflowEmpty, HearthIconName.Adjust)
            }
        items(workflows, key = { "workflow:${it.id}" }) { workflow ->
            StudioCard(
                workflow.name,
                "${strings.stepCount(workflow.steps.size)} · ${strings.savedPlan}",
                strings.deleteLabel(workflow.name),
                { deleteId = workflow.id },
            ) {
                Text(
                    "${strings.requiredFeatures}: ${workflow.requiredCapabilities.sorted().joinToString(", ", transform = strings::capability)}",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                HearthButton(
                    strings.viewPlan,
                    { onAction(StudioAction.OpenWorkflow(workflow.id)) },
                    Modifier.fillMaxWidth().hearthTag("workflows.open.${workflow.id}"),
                    icon = HearthIconName.Forward,
                )
            }
        }
        item("editor") {
            WorkflowEditor(strings) { name, steps ->
                onAction(StudioAction.SaveWorkflow(name, steps))
            }
        }
    }
    workflows
        .firstOrNull { it.id == deleteId }
        ?.let { workflow ->
            StudioDeleteDialog(
                workflow.name,
                strings,
                language,
                {
                    onAction(StudioAction.DeleteWorkflow(workflow.id))
                    deleteId = null
                },
                { deleteId = null },
            )
        }
}
