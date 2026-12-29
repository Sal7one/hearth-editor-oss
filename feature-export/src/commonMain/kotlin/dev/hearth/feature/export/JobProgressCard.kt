package dev.hearth.feature.export

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.JobRecord
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt

/** A live X02 card uses a real determinate value only when the adapter knows one. */
@Composable
internal fun JobProgressCard(job: JobRecord, state: JobsState, onAction: (JobsAction) -> Unit) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val primary = job.primaryAction(state)
    ExportCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            JobStatusBadge(job)
            Column(Modifier.weight(1f)) {
                Text(job.title, style = HearthType.headline, color = HearthColors.textPrimary)
                Text(
                    job.state.label(state.language),
                    style = HearthType.caption,
                    color = job.statusTint(),
                )
            }
        }
        if (job.id in state.progressKnownIds) {
            Text(
                "${(job.progress * 100).roundToInt()}%",
                style = HearthType.displayLarge,
                color = HearthColors.textPrimary,
            )
            LinearProgressIndicator(
                progress = { job.progress.toFloat() },
                modifier = Modifier.fillMaxWidth().height(8.dp),
                color = HearthColors.ember,
                trackColor = HearthColors.surface4,
            )
        } else
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = HearthColors.ember,
                trackColor = HearthColors.surface4,
            )
        if (largeText)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (primary != null) JobPrimaryButton(job, primary, state, onAction)
                JobDetailsButton(job, state, onAction, iconOnly = false)
            }
        else
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (primary != null) JobPrimaryButton(job, primary, state, onAction)
                JobDetailsButton(job, state, onAction, iconOnly = false)
            }
        if (state.expandedJobId == job.id)
            JobDetailsPanel(job, state.events.filter { it.jobId == job.id }, state.language)
    }
}
