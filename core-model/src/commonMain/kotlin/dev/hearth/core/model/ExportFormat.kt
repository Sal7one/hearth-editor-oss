package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ExportFormat {
    PNG,
    JPEG,
    WEBP,
    MP4,
    WAV,
}
