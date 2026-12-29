package dev.hearth.feature.export

import androidx.compose.runtime.Composable
import dev.hearth.core.model.JobRecord
import dev.hearth.core.model.JobState

/** The two X02 card shapes share action policy but have different information hierarchy. */
@Composable
internal fun JobCard(job: JobRecord, state: JobsState, onAction: (JobsAction) -> Unit) {
    if (job.state == JobState.RUNNING || job.state == JobState.CANCEL_REQUESTED)
        JobProgressCard(job, state, onAction)
    else JobHistoryRow(job, state, onAction)
}
