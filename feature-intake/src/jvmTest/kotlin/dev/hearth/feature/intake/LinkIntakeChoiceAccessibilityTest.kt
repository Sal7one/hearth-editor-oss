package dev.hearth.feature.intake

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

/** A supplied provider state exercises the presentation; no online adapter is invoked. */
@OptIn(ExperimentalTestApi::class)
class LinkIntakeChoiceAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun modeAndFormatExposeSeparateRadioGroupsAndKeyboardSelection() {
        val state =
            mutableStateOf(
                LinkIntakeState(
                    url = "https://example.org/watch",
                    providerAvailable = true,
                    media = IntakeMedia("Fixture"),
                    resolvedUrl = "https://example.org/watch",
                    formats =
                        listOf(
                            IntakeFormat("combined", "Combined MP4", "H.264 + AAC"),
                            IntakeFormat(
                                "audio",
                                "Audio MP3",
                                "Audio format",
                                mode = IntakeMode.AUDIO,
                            ),
                        ),
                    selectedFormatId = "combined",
                )
            )
        val actions = mutableListOf<LinkIntakeAction>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(390.dp).height(844.dp)) {
                    LinkIntakeScreen(
                        state.value,
                        { action ->
                            actions += action
                            when (action) {
                                is LinkIntakeAction.SelectMode ->
                                    state.value = state.value.copy(mode = action.mode)
                                is LinkIntakeAction.SelectFormat ->
                                    state.value = state.value.copy(selectedFormatId = action.id)
                                else -> Unit
                            }
                        },
                    )
                }
            }
        }

        compose
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .assertCountEquals(2)
        compose
            .onNodeWithText("Video + audio")
            .performScrollTo()
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose
            .onNodeWithText("Audio only")
            .performScrollTo()
            .assertIsNotSelected()
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
            .assertIsSelected()
        compose.onNodeWithText("Video + audio").assertIsNotSelected()
        compose
            .onNodeWithText("Audio MP3")
            .performScrollTo()
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
            .assertIsSelected()
        compose.runOnIdle {
            assertTrue(LinkIntakeAction.SelectMode(IntakeMode.AUDIO) in actions)
            assertTrue(LinkIntakeAction.SelectFormat("audio") in actions)
        }
    }
}
