package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlinx.coroutines.flow.StateFlow

interface PreferencesRepository {
    val state: StateFlow<UserPreferences>

    suspend fun save(preferences: UserPreferences): DataResult<UserPreferences>
}
