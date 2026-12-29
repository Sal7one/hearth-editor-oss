package dev.hearth.feature.workflows

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

@Composable
internal fun WorkflowEditor(strings: StudioStrings, onSave: (String, List<WorkflowStep>) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("photo") }
    val focus = LocalFocusManager.current
    val steps =
        when (mode) {
            "video" ->
                listOf(
                    WorkflowStep.TrimVideo("trim", 0, 10_000_000),
                    WorkflowStep.ExportMedia("export", ExportConfiguration(ExportFormat.MP4)),
                )
            "laya" ->
                listOf(WorkflowStep.Analyze("decisions", AnalysisKind.TYPED_DECISIONS, "laya"))
            else ->
                listOf(
                    WorkflowStep.ResizePhoto("resize", CanvasSpec(1080, 1080)),
                    WorkflowStep.ExportMedia("export", ExportConfiguration(ExportFormat.PNG)),
                )
        }
    HearthCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                strings.newWorkflow,
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            HearthTextField(
                name,
                { name = it.take(1025) },
                strings.workflowName,
                Modifier.fillMaxWidth().hearthTag("workflows.name"),
                error = strings.nameTooLong.takeIf { name.trim().length > 1024 },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            Text(strings.startingPlan, style = HearthType.label, color = HearthColors.textSecondary)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                        "photo" to strings.kind(MediaProjectKind.PHOTO),
                        "video" to strings.kind(MediaProjectKind.VIDEO),
                        "laya" to "Laya",
                    )
                    .forEach { (id, label) ->
                        HearthChip(
                            label,
                            mode == id,
                            { mode = id },
                            Modifier.hearthTag("workflows.plan.$id"),
                        )
                    }
            }
            steps.forEachIndexed { index, step -> WorkflowStepRow(index, step, strings) }
            Text(strings.planOnly, style = HearthType.caption, color = HearthColors.textSecondary)
            HearthButton(
                strings.saveWorkflow,
                {
                    if (validStudioName(name)) {
                        focus.clearFocus()
                        onSave(name.trim(), steps)
                    }
                },
                Modifier.fillMaxWidth().hearthTag("workflows.save"),
                icon = HearthIconName.Check,
                enabled = validStudioName(name),
            )
            if (name.isNotEmpty())
                HearthButton(
                    strings.clearForm,
                    {
                        name = ""
                        mode = "photo"
                    },
                    Modifier.fillMaxWidth().hearthTag("workflows.clear"),
                    variant = HearthButtonVariant.Quiet,
                )
        }
    }
}
