package dev.hearth.feature.workshop

import dev.hearth.core.automation.WorkshopAuthor
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkshopChatStateTest {
    private val editor = WorkshopEditorUi(
        name = "Sample", photo = false, language = AppLanguage.EN, localName = "Local",
        localConfigured = false, nativeReady = true, cloudConfigured = false,
        status = null, error = null, canStop = false, allowLocalImage = false, useLocalImage = false,
    )
    private val ramp = WorkshopCard.TimelineOp("Slow to fast", "session", "retime", "slow_fast", 75)
    private val play = WorkshopCard.Playback("Play from start", "session", 0.0, true)
    private val export = WorkshopCard.Export("Review export", "session", false, "full_hd")

    @Test
    fun offlineExamplesCanBeSentWithoutAModelInEveryLocale() {
        for (language in AppLanguage.entries) for (photo in listOf(true, false)) {
            val target = editor.copy(photo = photo, language = language, canRamp = true, effectCount = 2)
            val prompts = target.projectPrompts(false)
            assertEquals(if (photo) listOf("export") else listOf("ramp", "reorder", "playback", "export"),
                prompts.map { it.id })
            for (prompt in prompts) {
                assertTrue(WorkshopShortcut.natural(prompt.text), prompt.text)
                assertTrue(WorkshopUiState().canSend(target, prompt.text))
                assertFalse('/' in prompt.text)
            }
        }
    }

    @Test
    fun onlyAdvertiseEligibleOperations() {
        assertEquals(listOf("playback", "export"), editor.projectPrompts(false).map { it.id })
        assertTrue(editor.copy(nativeReady = false).projectPrompts(true).isEmpty())
        assertFalse(editor.copy(effectCount = 1).projectPrompts(true).any { it.id == "reorder" })
        assertTrue(editor.copy(canRamp = true).projectPrompts(true).any { it.id == "ramp" })
    }

    @Test
    fun bothProvidersAcceptFreeTextButBlockSendingWhileBusy() {
        val text = "Give the end of this scene a little more drama."
        for (provider in listOf(WorkshopProvider.DEEPSEEK, WorkshopProvider.OPENROUTER)) {
            val state = WorkshopUiState(provider = provider,
                cloudModel = WorkshopCloudModel(provider, "selected", "Chosen model", true))
            val configured = editor.copy(cloudConfigured = true)
            assertTrue(state.canSend(configured, text))
            assertFalse(state.canSend(configured, "  "))
            assertFalse(state.canSend(editor, text))
            assertFalse(state.copy(cloudWorking = true).canSend(configured, text))
            assertFalse(state.canSend(configured.copy(status = "Rendering"), text))
        }
    }

    @Test
    fun pairedPlaybackIsOnlyAvailableForTheActiveOffer() {
        val message = WorkshopMessage(41, WorkshopAuthor.DEEPSEEK, "", cards = listOf(ramp, play))
        val state = WorkshopUiState(messages = listOf(message), pairedMessageId = message.id)
        assertEquals(play, message.followUp)
        assertTrue(state.canReviewPair(message))
        assertFalse(state.copy(pairedMessageId = null).canReviewPair(message))
        val next = WorkshopMessage(42, WorkshopAuthor.USER, "What else could I do?")
        assertFalse(state.copy(messages = listOf(message, next)).canReviewPair(message))
        assertFalse(listOf(play, ramp).isPairedOffer())
        assertFalse(listOf(play, export).isPairedOffer())
        assertFalse(listOf(WorkshopCard.Workflow("Empty", false), play).isPairedOffer())
        assertTrue(listOf(ramp, export).isPairedOffer())
    }

    @Test
    fun labelsDescribeWhatFollowsApproval() {
        assertEquals("Apply & play", play.applyLabel(AppLanguage.EN))
        assertEquals("Apply & go to frame", play.copy(play = false).applyLabel(AppLanguage.EN))
        assertEquals("Apply & review export", export.applyLabel(AppLanguage.EN))
        assertEquals("Checking effect order",
            WorkshopUiState(cloudTools = listOf("reorder_effect")).cloudProgress(AppLanguage.EN))
    }
}
