package dev.hearth.feature.settings

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.UserPreferences

sealed interface PreferenceChange {
    fun applyTo(current: UserPreferences): UserPreferences

    data class Language(val value: AppLanguage) : PreferenceChange {
        override fun applyTo(current: UserPreferences) = current.copy(language = value)
    }

    data class ReducedMotion(val value: Boolean) : PreferenceChange {
        override fun applyTo(current: UserPreferences) = current.copy(reducedMotion = value)
    }

    data class ShowGrid(val value: Boolean) : PreferenceChange {
        override fun applyTo(current: UserPreferences) = current.copy(showGrid = value)
    }

    data class SnapToGrid(val value: Boolean) : PreferenceChange {
        override fun applyTo(current: UserPreferences) = current.copy(snapToGrid = value)
    }
}

sealed interface SettingsAction {
    data object Back : SettingsAction

    data class Preferences(val change: PreferenceChange) : SettingsAction

    data object Templates : SettingsAction

    data object Workflows : SettingsAction

    data object Automation : SettingsAction

    data object AiModels : SettingsAction

    data object EngineBench : SettingsAction
}
