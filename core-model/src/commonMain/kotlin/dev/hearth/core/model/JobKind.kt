package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class JobKind {
    IMPORT,
    EXPORT,
    DOWNLOAD,
    ANALYSIS,
}
