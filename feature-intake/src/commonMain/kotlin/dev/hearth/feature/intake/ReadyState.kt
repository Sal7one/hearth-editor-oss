package dev.hearth.feature.intake

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind

data class ReadyState(
    val language: AppLanguage = AppLanguage.EN,
    val media: IntakeMedia,
    val verified: Boolean = false,
    val kind: MediaProjectKind = MediaProjectKind.VIDEO,
    val canUseAudio: Boolean = false,
    val openProjectTitle: String? = null,
    val canAddToProject: Boolean = false,
)

sealed interface ReadyAction {
    data object Back : ReadyAction

    data object Edit : ReadyAction

    data object UseAudio : ReadyAction

    data object AddToProject : ReadyAction

    data object KeepInLibrary : ReadyAction
}
