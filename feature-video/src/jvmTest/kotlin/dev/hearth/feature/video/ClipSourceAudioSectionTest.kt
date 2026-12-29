package dev.hearth.feature.video

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.hearth.core.model.AppLanguage
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test

class ClipSourceAudioSectionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun silentAndUnknownSourcesNeverExposeAnotherClipsGainDraft() {
        val hasAudio = mutableStateOf<Boolean?>(false)
        val draft = mutableStateOf(AudioDraft(gainDb = "-12"))
        compose.setContent {
            ClipSourceAudioSection(AppLanguage.EN, hasAudio.value, false, draft.value) {
                draft.value = it
            }
        }

        compose.onNodeWithText("No source audio").assertExists()
        compose.onNodeWithText("Draft gain (dB)").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)

        compose.runOnIdle { hasAudio.value = null }
        compose.onNodeWithText("Audio status unknown").assertExists()
        compose.onNodeWithText("Draft gain (dB)").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)

        compose.runOnIdle { hasAudio.value = true }
        compose.onNodeWithText("Embedded audio detected").assertExists()
        compose.onNodeWithText("Draft gain (dB)").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("-3")
        compose.runOnIdle { assertEquals("-3", draft.value.gainDb) }
        compose.onNodeWithText("Detach audio").assertIsNotEnabled()
        compose.onNodeWithText("Mute").assertIsNotEnabled()
    }
}
