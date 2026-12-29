package dev.hearth.feature.settings

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.UserPreferences
import kotlin.test.Test
import kotlin.test.assertEquals

class PreferenceChangeTest {
    @Test
    fun rapidIndependentControlsMergeAgainstLatestCommittedState() {
        // Both controls can be tapped before Compose receives the first repository emission.
        val staleScreen = UserPreferences()
        val language = PreferenceChange.Language(AppLanguage.AR)
        val motion = PreferenceChange.ReducedMotion(true)
        val grid = PreferenceChange.ShowGrid(true)
        val snap = PreferenceChange.SnapToGrid(false)

        val committed =
            listOf(language, motion, grid, snap).fold(staleScreen) { latest, change ->
                change.applyTo(latest)
            }

        assertEquals(AppLanguage.AR, committed.language)
        assertEquals(true, committed.reducedMotion)
        assertEquals(true, committed.showGrid)
        assertEquals(false, committed.snapToGrid)
        assertEquals(staleScreen.autosave, committed.autosave)
    }
}
