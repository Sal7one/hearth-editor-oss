package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
data class UserPreferences(
    val language: AppLanguage = AppLanguage.EN,
    val reducedMotion: Boolean = false,
    val autosave: Boolean = true,
    val snapToGrid: Boolean = true,
    val showGrid: Boolean = false,
)
