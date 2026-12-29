package dev.hearth.feature.intake

import dev.hearth.core.model.AppLanguage

data class ExistingCopyState(
    val language: AppLanguage = AppLanguage.EN,
    val media: IntakeMedia,
    val verificationDetail: String,
    val verified: Boolean = false,
    val canDownloadAgain: Boolean = false,
    val duplicateDetail: String? = null,
)

sealed interface ExistingCopyAction {
    data object Back : ExistingCopyAction

    data object UseCopy : ExistingCopyAction

    data object DownloadAgain : ExistingCopyAction

    data object ShowInLibrary : ExistingCopyAction
}
