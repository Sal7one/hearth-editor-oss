package dev.hearth.feature.export

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.JobRecord

data class MissingMedia(
    val id: String,
    val name: String,
    val detail: String = "",
    val canRelink: Boolean = false,
)

/** A project manifest that could not be loaded; it is not a missing clip to relink. */
data class ProjectRecoveryIssue(val id: String, val detail: String)

/** A validated older-version snapshot; [id] is an opaque review token owned by the adapter. */
data class PreservedVersion(
    val id: String,
    val projectId: String,
    val title: String,
    val savedRevision: Long,
    val currentRevision: Long,
    val savedEdits: Int,
    val currentEdits: Int,
)

data class RecoveryState(
    val language: AppLanguage = AppLanguage.EN,
    val projectTitle: String,
    val autosaveDetail: String? = null,
    val canViewHistory: Boolean = false,
    val projectIssues: List<ProjectRecoveryIssue> = emptyList(),
    val preservedVersions: List<PreservedVersion> = emptyList(),
    val canRestorePreserved: Boolean = false,
    val missingMedia: List<MissingMedia> = emptyList(),
    val canFindFolder: Boolean = false,
    val failedExport: JobRecord? = null,
    val canRetryExport: Boolean = false,
    val canChangeExportSettings: Boolean = false,
    val canOpenProject: Boolean = true,
    val error: String? = null,
)

sealed interface RecoveryAction {
    data object Back : RecoveryAction

    data object Library : RecoveryAction

    data object History : RecoveryAction

    data class RestorePreserved(val id: String) : RecoveryAction

    data class Relink(val id: String) : RecoveryAction

    data object FindFolder : RecoveryAction

    data object RetryExport : RecoveryAction

    data object ExportSettings : RecoveryAction

    data object OpenProject : RecoveryAction
}
