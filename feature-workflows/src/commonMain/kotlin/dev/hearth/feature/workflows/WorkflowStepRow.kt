package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.WorkflowStep
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType

@Composable
internal fun WorkflowStepRow(index: Int, step: WorkflowStep, strings: StudioStrings) {
    val title =
        when (step) {
            is WorkflowStep.TrimVideo -> strings.trim
            is WorkflowStep.ResizePhoto -> strings.resize
            is WorkflowStep.ExportMedia -> strings.export(step.configuration.format.name)
            is WorkflowStep.Analyze -> strings.analysis(step.analysis)
        }
    val detail =
        when (step) {
            is WorkflowStep.TrimVideo ->
                strings.seconds(
                    isolateStudioValue(
                        "${formatWorkflowTime(step.inUs)}–${formatWorkflowTime(step.outUs)}"
                    )
                )
            is WorkflowStep.ResizePhoto ->
                isolateStudioValue("${step.dimensions.width} × ${step.dimensions.height}")
            is WorkflowStep.ExportMedia -> strings.exportSettings
            is WorkflowStep.Analyze ->
                step.modelId?.let(::isolateStudioValue) ?: strings.chooseModel
        }
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            isolateStudioValue((index + 1).toString().padStart(2, '0')),
            style = HearthType.numeric,
            color = HearthColors.ember,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}
