package dev.hearth.feature.export

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.hearth.core.model.JobRecord
import dev.hearth.core.model.JobState
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName

internal enum class JobPrimaryAction {
    Cancel,
    Retry,
    Open,
}

/** Visible actions are derived only from capabilities supplied by the application adapter. */
internal fun JobRecord.primaryAction(state: JobsState): JobPrimaryAction? =
    when {
        id in state.cancellableIds &&
            this.state in setOf(JobState.RUNNING, JobState.CANCEL_REQUESTED, JobState.QUEUED) ->
            JobPrimaryAction.Cancel
        id in state.retryableIds && this.state.isTerminal && this.state != JobState.SUCCEEDED ->
            JobPrimaryAction.Retry
        id in state.openableIds && this.state == JobState.SUCCEEDED -> JobPrimaryAction.Open
        else -> null
    }

@Composable
internal fun JobPrimaryButton(
    job: JobRecord,
    action: JobPrimaryAction,
    state: JobsState,
    onAction: (JobsAction) -> Unit,
    shortLabel: Boolean = false,
) {
    val l = state.language
    when (action) {
        JobPrimaryAction.Cancel ->
            HearthButton(
                l.copy("Cancel", "إلغاء", "取消"),
                { onAction(JobsAction.Cancel(job.id)) },
                variant = HearthButtonVariant.Danger,
                compact = true,
                enabled = job.state != JobState.CANCEL_REQUESTED,
            )
        JobPrimaryAction.Retry ->
            HearthButton(
                l.copy("Retry", "إعادة المحاولة", "重试"),
                { onAction(JobsAction.Retry(job.id)) },
                icon = HearthIconName.Refresh,
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        JobPrimaryAction.Open ->
            HearthButton(
                if (shortLabel) l.copy("Open", "فتح", "打开")
                else l.copy("Open project", "فتح المشروع", "打开项目"),
                { onAction(JobsAction.Open(job.id)) },
                modifier =
                    Modifier.semantics {
                        contentDescription =
                            l.copy(
                                "Open project: ${job.title}",
                                "فتح المشروع: ${job.title}",
                                "打开项目：${job.title}",
                            )
                    },
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
    }
}

@Composable
internal fun JobDetailsButton(
    job: JobRecord,
    state: JobsState,
    onAction: (JobsAction) -> Unit,
    iconOnly: Boolean,
) {
    val expanded = state.expandedJobId == job.id
    val l = state.language
    val label =
        if (expanded) l.copy("Hide details", "إخفاء التفاصيل", "收起详情")
        else l.copy("Details", "التفاصيل", "详情")
    if (iconOnly)
        HearthIconButton(
            HearthIconName.Info,
            "$label: ${job.title}",
            { onAction(JobsAction.Details(job.id)) },
            selected = expanded,
        )
    else
        HearthButton(
            label,
            { onAction(JobsAction.Details(job.id)) },
            variant = HearthButtonVariant.Quiet,
            compact = true,
        )
}
