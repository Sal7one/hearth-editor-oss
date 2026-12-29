package dev.hearth.feature.export

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.ExportConfiguration
import dev.hearth.core.model.ExportFormat

enum class ExportShape {
    ORIGINAL,
    VERTICAL,
    SQUARE,
    AUDIO,
}

enum class ExportQuality {
    SMALLER,
    BALANCED,
    HIGH,
}

data class ExportState(
    val language: AppLanguage = AppLanguage.EN,
    val projectTitle: String,
    val configuration: ExportConfiguration = ExportConfiguration(ExportFormat.MP4),
    val shape: ExportShape = ExportShape.ORIGINAL,
    val quality: ExportQuality = ExportQuality.BALANCED,
    val availableShapes: Set<ExportShape> = setOf(ExportShape.ORIGINAL),
    val availableQualities: Set<ExportQuality> = setOf(ExportQuality.BALANCED),
    val availableFormats: Set<ExportFormat> = setOf(ExportFormat.MP4),
    val durationLabel: String? = null,
    val trackCount: Int? = null,
    val details: String = "MP4 · H.264 · AAC",
    val estimatedSize: String? = null,
    val destination: String = "Movies/Hearth",
    val showDetails: Boolean = false,
    val canChooseDestination: Boolean = false,
    val canConfigureAudio: Boolean = false,
    val canExport: Boolean = false,
    val exporting: Boolean = false,
    val runsInBackground: Boolean = false,
    val unavailableReason: String? = null,
    val error: String? = null,
) {
    val canSubmit: Boolean
        get() =
            canExport &&
                !exporting &&
                error == null &&
                shape in availableShapes &&
                quality in availableQualities &&
                configuration.format in availableFormats
}

sealed interface ExportAction {
    data object Back : ExportAction

    data class SelectShape(val shape: ExportShape) : ExportAction

    data class SelectQuality(val quality: ExportQuality) : ExportAction

    data class ChangeConfiguration(val configuration: ExportConfiguration) : ExportAction

    data object ToggleDetails : ExportAction

    data object ChooseDestination : ExportAction

    data object Export : ExportAction
}
