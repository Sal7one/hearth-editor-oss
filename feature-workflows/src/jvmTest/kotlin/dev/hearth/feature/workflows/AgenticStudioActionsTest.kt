package dev.hearth.feature.workflows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.core.ui.LocalHearthReducedMotion
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test

class AgenticStudioActionsTest {
    @get:Rule val compose = createComposeRule()
    private val actions = mutableListOf<AgenticStudioAction>()
    private val saved = SavedCraftRecipe(
        "saved-mono", "Grayscale", CraftRecipeCollection.WORKFLOW,
        CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_MONO))), 42L,
    )

    private val projects = listOf(
        AgenticTargetProject("photo", "Portrait", true, "09:15"),
        AgenticTargetProject("video", "Garden", false, "09:12"),
    )
    private val state = mutableStateOf(AgenticStudioUiState(savedWorkflows = listOf(saved), targetProjects = projects))
    private val showStudio = mutableStateOf(true)

    private fun openStudio() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHearthReducedMotion provides true) {
                    Box(Modifier.width(390.dp).height(740.dp)) {
                        val screens = rememberSaveableStateHolder()
                        if (showStudio.value) screens.SaveableStateProvider("studio") {
                            AgenticStudioScreen(state.value, { error("Unexpected demo launch") }, { actions += it })
                        }
                    }
                }
            }
        }
    }

    @Test
    fun chatOpensExistingVideoOrFreshPhoto() {
        openStudio()
        compose.onNodeWithTag("agentic.chat").assertIsDisplayed().performClick()
        compose.onNodeWithTag("agentic.chat.search").performTextInput("gard")
        compose.onNodeWithTag("agentic.chat.project.photo").assertDoesNotExist()
        compose.onNodeWithTag("agentic.chat.project.video").performScrollTo().performClick()
        compose.onNodeWithTag("agentic.chat").performClick()
        compose.onNodeWithTag("agentic.chat.import_photo").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(
                listOf<AgenticStudioAction>(AgenticStudioAction.OpenChat("video"), AgenticStudioAction.ImportChat(true)),
                actions,
            )
        }
    }

    @Test
    fun savedPhotoWorkflowTargetsOnlyCompatibleProjects() {
        openStudio()
        compose.onNodeWithTag("agentic.search").performTextInput("grayscale")
        compose.onNodeWithTag("agentic.run.custom_saved-mono").performScrollTo().performClick()
        compose.onNodeWithTag("agentic.run.project.video").assertDoesNotExist()
        compose.onNodeWithTag("agentic.run.project.photo").performScrollTo().performClick()
        compose.runOnIdle {
            val expected: AgenticStudioAction = AgenticStudioAction.RunOnProject("photo", saved.name, saved.recipe)
            assertEquals(listOf(expected), actions)
        }
    }

    @Test
    fun plainEnglishExportUsesCurrentProjectWithoutCloudCredentials() {
        openStudio()
        compose.onNodeWithTag("agentic.ask.prompt").performTextInput("Export as PNG")
        compose.onNodeWithText("Run locally").assertIsDisplayed()
        compose.onNodeWithTag("agentic.ask.send").performClick()
        compose.runOnIdle {
            assertEquals<AgenticStudioAction>(AgenticStudioAction.AskProject("photo", "Export as PNG"), actions.single())
        }
    }

    @Test
    fun videoStarterDraftStaysOnTheSelectedProjectUntilExplicitSend() {
        state.value = state.value.copy(
            targetProjects = projects.reversed(), cloudConfiguredCount = 1, cloudModelLabel = "OpenRouter · Editor",
        )
        openStudio()
        compose.onNodeWithTag("agentic.ask.example.png").assertDoesNotExist()
        compose.onNodeWithTag("agentic.ask.example.ramp").performClick()
        compose.onNodeWithTag("agentic.ask.example.order").assertDoesNotExist()
        compose.onNodeWithText("Run locally").assertDoesNotExist()
        compose.onNodeWithText("Send").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, actions.size)
            state.value = state.value.copy(targetProjects = projects)
        }
        compose.onNodeWithTag("agentic.ask.send").performClick()
        compose.runOnIdle {
            assertEquals<AgenticStudioAction>(
                AgenticStudioAction.AskProject("video", "Add a continuous slow-to-fast speed ramp at 75% strength and play it"),
                actions.single(),
            )
        }
    }

    @Test
    fun changingADeepSeekStarterDispatchesTheEditedRequest() {
        state.value = state.value.copy(cloudConfiguredCount = 1, cloudModelLabel = "DeepSeek · Chat")
        openStudio()
        compose.onNodeWithTag("agentic.ask.example.png").performClick()
        compose.onNodeWithTag("agentic.ask.prompt").performTextReplacement("Export as PNG at the original size")
        compose.onNodeWithTag("agentic.ask.send").performClick()
        compose.runOnIdle {
            assertEquals<AgenticStudioAction>(
                AgenticStudioAction.AskProject("photo", "Export as PNG at the original size"), actions.single(),
            )
        }
    }

    @Test
    fun configureThenSendKeepsTheDraftAndOriginalTarget() {
        openStudio()
        compose.onNodeWithText("Portrait").assertIsDisplayed()
        compose.onNodeWithText("Photo · 09:15").assertIsDisplayed()
        compose.onNodeWithTag("agentic.ask.prompt").performTextInput("  Fix exposure  ")
        compose.onNodeWithTag("agentic.ask.send").assertDoesNotExist()
        compose.onNodeWithTag("agentic.models").performClick()
        compose.runOnIdle { showStudio.value = false }
        compose.waitForIdle()
        compose.runOnIdle {
            state.value = state.value.copy(cloudConfiguredCount = 1, targetProjects = projects.reversed())
            showStudio.value = true
        }
        compose.onNodeWithTag("agentic.ask.send").assertDoesNotExist()
        compose.onNodeWithTag("agentic.models").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf<AgenticStudioAction>(AgenticStudioAction.OpenAiModels, AgenticStudioAction.ChooseChatModel),
                actions,
            )
            state.value = state.value.copy(cloudModelLabel = "DeepSeek · Chat")
        }
        compose.onNodeWithText("DeepSeek · Chat").assertIsDisplayed()
        compose.onNodeWithTag("agentic.ask.send").assertIsEnabled().performClick()
        compose.onNodeWithTag("agentic.ask.send").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(3, actions.size)
            assertEquals<AgenticStudioAction>(AgenticStudioAction.AskProject("photo", "Fix exposure"), actions.last())
        }
    }

    @Test
    fun missingDraftProjectRequiresChoosingAnotherBeforeExplicitSend() {
        state.value = state.value.copy(cloudConfiguredCount = 1, cloudModelLabel = "OpenRouter · Editor")
        openStudio()
        compose.onNodeWithTag("agentic.ask.send").assertIsNotEnabled()
        compose.onNodeWithTag("agentic.ask.prompt").performTextInput("Warm the colors")
        compose.runOnIdle { state.value = state.value.copy(targetProjects = projects.drop(1)) }
        compose.onNodeWithTag("agentic.ask.send").assertIsNotEnabled()
        compose.onNodeWithTag("agentic.ask.target").performClick()
        compose.onNodeWithTag("agentic.ask.project.video").performScrollTo().performClick()
        compose.onNodeWithText("Video · 09:12").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, actions.size) }
        compose.onNodeWithTag("agentic.ask.send").performClick()
        compose.runOnIdle {
            assertEquals<AgenticStudioAction>(AgenticStudioAction.AskProject("video", "Warm the colors"), actions.single())
        }
    }

    @Test
    fun emptyLibraryOffersImportWithoutCloudSend() {
        state.value = state.value.copy(
            targetProjects = emptyList(), cloudConfiguredCount = 1, cloudModelLabel = "DeepSeek · Chat",
        )
        openStudio()
        compose.onNodeWithTag("agentic.ask.send").assertDoesNotExist()
        compose.onNodeWithTag("agentic.ask.prompt").assertDoesNotExist()
        compose.onNodeWithTag("agentic.chat").assertIsDisplayed().performClick()
        compose.onNodeWithTag("agentic.chat.import_video").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals<AgenticStudioAction>(AgenticStudioAction.ImportChat(false), actions.single())
        }
    }
}
