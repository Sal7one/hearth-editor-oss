package dev.hearth.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class HearthSheetFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun actionToolbarCanRestoreFocusToNamedInvoker() {
        val add = FocusRequester()
        compose.setContent {
            MaterialTheme {
                HearthActionToolbar(
                    listOf(
                        HearthAction(
                            "add",
                            "Add media",
                            HearthIconName.Add,
                            {},
                            focusRequester = add,
                        )
                    )
                )
            }
        }

        compose.runOnIdle { add.requestFocus() }
        compose.onNodeWithText("Add media").assertIsFocused()
    }

    @Test fun reducedMotionSheetFocusesCloseAndReturnsToInvoker() = verifySheetFocus(true)

    @Test fun standardSheetFocusesCloseAndReturnsToInvoker() = verifySheetFocus(false)

    private fun verifySheetFocus(reducedMotion: Boolean) {
        val open = mutableStateOf(false)
        val invoker = FocusRequester()
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHearthReducedMotion provides reducedMotion) {
                    Column {
                        HearthButton(
                            "Open media",
                            { open.value = true },
                            Modifier.focusRequester(invoker),
                        )
                        if (open.value) {
                            HearthSheet(
                                "Add media",
                                { open.value = false },
                                "Close media",
                                focusReturnRequester = invoker,
                            ) {
                                HearthButton("Unavailable", {}, enabled = false)
                            }
                        }
                    }
                }
            }
        }

        compose
            .onNodeWithText("Open media")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
            .performClick()
        compose.onNodeWithContentDescription("Close media").assertIsFocused().performClick()
        compose.onNodeWithText("Open media").assertIsFocused()
    }
}
