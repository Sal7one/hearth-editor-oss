package dev.hearth.core.model

import kotlinx.serialization.Serializable

/**
 * Requested settings. Availability and successful execution require an actual backend capability.
 */
@Serializable
data class ExportConfiguration(
    val format: ExportFormat,
    val dimensions: CanvasSpec? = null,
    val quality: Int = 90,
    val frameRate: FrameRate? = null,
    val videoBitrateBps: Long? = null,
    val includeAudio: Boolean = true,
) {
    init {
        require(quality in 0..100)
        require(videoBitrateBps == null || videoBitrateBps in 1..1_000_000_000L)
        require(format == ExportFormat.MP4 || (frameRate == null && videoBitrateBps == null))
        require(format != ExportFormat.WAV || dimensions == null)
    }

    val requiredCapability: String
        get() = "export.${format.name.lowercase()}"
}
