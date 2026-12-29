package dev.hearth.feature.workflows

import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgenticPromptExamplesTest {
    @Test
    fun allOfflineExamplesWorkWithTheEnglishParserInEveryInterfaceLanguage() {
        for (language in AppLanguage.entries) for (photo in listOf(false, true)) {
            val offline = agenticPromptExamples(photo, language, cloud = false)
            val online = agenticPromptExamples(photo, language, cloud = true)
            assertTrue(offline.isNotEmpty())
            assertEquals(offline.map { it.label }, online.map { it.label })
            offline.forEach { assertTrue(WorkshopShortcut.natural(it.request), it.request) }
            (online + offline).forEach { assertTrue(it.request.isNotBlank() && !it.request.startsWith('/')) }
        }
    }
}
