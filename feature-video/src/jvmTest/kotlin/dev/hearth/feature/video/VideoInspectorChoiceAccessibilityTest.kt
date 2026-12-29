package dev.hearth.feature.video

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class VideoInspectorChoiceAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun colorChoicesHaveVisibleNamesAndOneSelectableRadioNodeEach() {
        val draft = mutableStateOf(TextDraft())
        compose.setContent {
            TextColorChoices(
                AppLanguage.EN,
                draft.value,
                true,
                { draft.value = it },
            )
        }

        compose.onNodeWithText("Rose", useUnmergedTree = true).assertExists()
        compose
            .onNodeWithContentDescription("Rose")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .performClick()
            .assertIsSelected()
        compose.onNodeWithContentDescription("Warm white").assertIsNotSelected()
        val bounds = compose.onNodeWithContentDescription("Rose").getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top >= 44.dp)
    }

    @Test
    fun restoredFontChoiceCanBeReachedInNarrowInspector() {
        val draft = mutableStateOf(TextDraft(font = VideoTextFont.PLEX_MONO))
        compose.setContent {
            androidx.compose.foundation.layout.Box(Modifier.width(160.dp)) {
                TextFontChoices(draft.value, true, { draft.value = it })
            }
        }

        compose
            .onNodeWithContentDescription("Plex Mono")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
            .assertIsSelected()
        // Let the selected option's focus reveal settle before asking the row to scroll back.
        compose.waitForIdle()
        compose
            .onNodeWithContentDescription("Bricolage")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithContentDescription("Bricolage").assertIsSelected()
        compose.onNodeWithContentDescription("Plex Mono").assertIsNotSelected()
    }
}
