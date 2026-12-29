package dev.hearth.feature.intake

import dev.hearth.core.model.AppLanguage

data class LinkIntakeState(
    val language: AppLanguage = AppLanguage.EN,
    val url: String = "",
    val mode: IntakeMode = IntakeMode.VIDEO_AUDIO,
    val media: IntakeMedia? = null,
    /** URL that produced [media]; changing the draft invalidates that result. */
    val resolvedUrl: String? = null,
    val formats: List<IntakeFormat> = emptyList(),
    val selectedFormatId: String? = null,
    val showAllFormats: Boolean = false,
    val destination: String = "Hearth/Downloads",
    val providerAvailable: Boolean = false,
    val providerDetail: String? = null,
    val resolving: Boolean = false,
    val error: String? = null,
    val canChooseDestination: Boolean = false,
) {
    val hasCurrentMetadata
        get() = media != null && resolvedUrl == url.trim()

    val selectedFormat
        get() =
            if (hasCurrentMetadata)
                formats.firstOrNull { it.id == selectedFormatId && it.mode == mode }
            else null

    val canResolve
        get() = providerAvailable && !resolving && isWebUrl(url)

    val canDownload
        get() =
            providerAvailable &&
                !resolving &&
                isWebUrl(url) &&
                hasCurrentMetadata &&
                selectedFormat != null &&
                error == null
}

sealed interface LinkIntakeAction {
    data object Back : LinkIntakeAction

    data class ChangeUrl(val value: String) : LinkIntakeAction

    data object Paste : LinkIntakeAction

    data object Resolve : LinkIntakeAction

    data class SelectMode(val mode: IntakeMode) : LinkIntakeAction

    data class SelectFormat(val id: String) : LinkIntakeAction

    data object ToggleFormats : LinkIntakeAction

    data object ChooseDestination : LinkIntakeAction

    data object Download : LinkIntakeAction

    data object ImportLocalPhoto : LinkIntakeAction

    data object ImportLocalVideo : LinkIntakeAction
}
