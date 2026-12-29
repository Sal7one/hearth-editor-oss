package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AnalysisKind {
    CAPTIONS,
    SHOT_BOUNDARIES,
    TYPED_DECISIONS,
}
