package dev.hearth.feature.intake

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobRecord

enum class IntakeStepStatus {
    WAITING,
    ACTIVE,
    COMPLETE,
    FAILED,
}

data class IntakeStep(
    val id: String,
    val title: String,
    val status: IntakeStepStatus,
    val detail: String? = null,
)

data class DownloadState(
    val language: AppLanguage = AppLanguage.EN,
    val job: JobRecord,
    val media: IntakeMedia,
    val stage: String,
    val progressKnown: Boolean = false,
    val transferDetail: String? = null,
    val timeRemaining: String? = null,
    val steps: List<IntakeStep> = emptyList(),
    val canCancel: Boolean = false,
    val canRetry: Boolean = false,
    val runsInBackground: Boolean = false,
)

sealed interface DownloadAction {
    data object Back : DownloadAction

    data object Cancel : DownloadAction

    data object Retry : DownloadAction

    data object OpenJobs : DownloadAction
}
