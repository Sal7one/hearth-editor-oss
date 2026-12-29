package dev.hearth.feature.export

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.JobRecord
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType

/** A compact X02 row: the title gets the available width before any secondary detail text. */
@Composable
internal fun JobHistoryRow(job: JobRecord, state: JobsState, onAction: (JobsAction) -> Unit) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val primary = job.primaryAction(state)
    Column(
        Modifier.fillMaxWidth()
            .clip(HearthShapes.card)
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = .65f), HearthShapes.card)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            JobStatusBadge(job)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    job.title,
                    style = HearthType.headline,
                    color = HearthColors.textPrimary,
                    maxLines = if (largeText) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    job.state.label(state.language) + (job.error?.let { " · $it" } ?: ""),
                    style = HearthType.caption,
                    color = if (job.error == null) job.statusTint() else HearthColors.textSecondary,
                    maxLines = if (largeText) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!largeText) {
                if (primary != null)
                    JobPrimaryButton(job, primary, state, onAction, shortLabel = true)
                JobDetailsButton(job, state, onAction, iconOnly = primary != null)
            }
        }
        if (largeText)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (primary != null) JobPrimaryButton(job, primary, state, onAction)
                JobDetailsButton(job, state, onAction, iconOnly = false)
            }
        if (state.expandedJobId == job.id)
            JobDetailsPanel(job, state.events.filter { it.jobId == job.id }, state.language)
    }
}
