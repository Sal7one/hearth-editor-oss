package dev.hearth.feature.export

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.JobKind
import dev.hearth.core.model.JobRecord
import dev.hearth.core.model.JobState
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes

/** The status text beside this decorative badge carries the accessible job state. */
@Composable
internal fun JobStatusBadge(job: JobRecord, modifier: Modifier = Modifier) {
    val tint = job.statusTint()
    Box(
        modifier.size(40.dp).clip(HearthShapes.image).background(tint.copy(alpha = .15f)),
        contentAlignment = Alignment.Center,
    ) {
        HearthIcon(job.statusIcon(), null, Modifier.size(20.dp), tint)
    }
}

internal fun JobRecord.statusTint(): Color =
    when (state) {
        JobState.SUCCEEDED -> HearthColors.success
        JobState.FAILED -> HearthColors.danger
        JobState.INTERRUPTED -> HearthColors.warning
        JobState.QUEUED -> HearthColors.textSecondary
        else -> HearthColors.ember
    }

private fun JobRecord.statusIcon(): HearthIconName =
    when (state) {
        JobState.SUCCEEDED -> HearthIconName.Check
        JobState.FAILED -> HearthIconName.Error
        JobState.INTERRUPTED -> HearthIconName.Warning
        else ->
            when (kind) {
                JobKind.EXPORT -> HearthIconName.Export
                JobKind.DOWNLOAD -> HearthIconName.Download
                JobKind.IMPORT -> HearthIconName.Folder
                JobKind.ANALYSIS -> HearthIconName.Adjust
            }
    }
