package dev.hearth.feature.intake

import dev.hearth.core.model.AppLanguage

data class LinkErrorState(
    val language: AppLanguage = AppLanguage.EN,
    val url: String,
    val title: String,
    val explanation: String,
    val providerError: String,
    val attemptDetail: String? = null,
    val savedProjectDetail: String? = null,
    val canRetry: Boolean = false,
    val canTryAudio: Boolean = false,
    val canSaveLink: Boolean = false,
    val canCheckForUpdate: Boolean = false,
)

sealed interface LinkErrorAction {
    data object Back : LinkErrorAction

    data class ChangeUrl(val value: String) : LinkErrorAction

    data object Retry : LinkErrorAction

    data object CopyError : LinkErrorAction

    data object TryAudio : LinkErrorAction

    data object SaveLink : LinkErrorAction

    data object OpenBrowser : LinkErrorAction

    data object CheckForUpdate : LinkErrorAction
}
