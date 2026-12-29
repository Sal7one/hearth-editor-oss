package dev.hearth.core.ui

import androidx.compose.foundation.layout.Column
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

/** JVM Compose interaction tests; Android TalkBack and Switch Access still need device coverage. */
@OptIn(ExperimentalTestApi::class)
class HearthSelectionAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun segmentedKeyboardActivationChangesOneSelectionOnce() {
        val selected = mutableStateOf(0)
        val callbacks = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                HearthSegmentedControl(
                    listOf("Volume", "Fades"),
                    selected.value,
                    {
                        callbacks += it
                        selected.value = it
                    },
                )
            }
        }

        compose.onNodeWithText("Volume").assertIsSelected()
        compose
            .onNodeWithText("Fades")
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }

        compose.onNodeWithText("Volume").assertIsNotSelected()
        compose.onNodeWithText("Fades").assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(listOf(1), callbacks) }
    }

    @Test
    fun offscreenSelectedSegmentIsRevealedWithoutActivatingIt() {
        val selected = mutableStateOf(0)
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                HearthSegmentedControl(
                    listOf("Original", "Square", "Portrait", "Landscape"),
                    selected.value,
                    { callbacks++ },
                    Modifier.width(210.dp),
                )
            }
        }

        compose.onNodeWithText("Landscape").assertIsNotDisplayed()
        compose.runOnIdle { selected.value = 3 }
        compose.onNodeWithText("Landscape").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, callbacks) }
    }

    @Test
    fun disabledSegmentsCannotActivateOrTakeKeyboardFocus() {
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                HearthSegmentedControl(listOf("PNG", "JPEG"), 0, { callbacks++ }, enabled = false)
            }
        }

        compose.onNodeWithText("PNG").assertIsSelected().assertIsNotEnabled()
        compose
            .onNodeWithText("JPEG")
            .assertIsNotSelected()
            .assertIsNotEnabled()
            .performTouchInput { click() }
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.RequestFocus))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        compose.runOnIdle { assertEquals(0, callbacks) }
    }

    @Test
    fun tabRevealsOffscreenOptionsWithoutChangingSelection() {
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                Column {
                    HearthIconButton(HearthIconName.Back, "Before choices", {})
                    HearthSegmentedControl(
                        listOf("Original", "Square", "Portrait", "Landscape"),
                        3,
                        { callbacks++ },
                        Modifier.width(210.dp),
                    )
                }
            }
        }

        compose.onNodeWithText("Original").assertIsNotDisplayed()
        compose
            .onNodeWithContentDescription("Before choices")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("Original").assertIsFocused().assertIsDisplayed().performKeyInput {
            pressKey(Key.Tab)
        }
        compose.onNodeWithText("Square").assertIsFocused().assertIsDisplayed().performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.Tab)
            keyUp(Key.ShiftLeft)
        }
        compose.onNodeWithText("Original").assertIsFocused().assertIsDisplayed()
        compose.onNodeWithText("Landscape").assertIsSelected()
        compose.runOnIdle { assertEquals(0, callbacks) }
    }

    @Test
    fun bottomTabsHaveOneSelectionAndKeyboardActivationKeepsFocus() {
        val selected = mutableStateOf("home")
        val callbacks = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                HearthBottomNav(
                    listOf(
                        HearthNavItem("home", "Home", HearthIconName.Home),
                        HearthNavItem("jobs", "Jobs", HearthIconName.Jobs),
                    ),
                    selected.value,
                    {
                        callbacks += it
                        selected.value = it
                    },
                )
            }
        }

        compose.onNodeWithText("Home").assertIsSelected()
        compose
            .onNodeWithText("Jobs")
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .performKeyInput { pressKey(Key.Spacebar) }
        compose.onNodeWithText("Home").assertIsNotSelected()
        compose.onNodeWithText("Jobs").assertIsSelected().assertIsFocused()
        compose.runOnIdle { assertEquals(listOf("jobs"), callbacks) }
    }

    @Test
    fun choiceRowGroupsOptionsAndChangesOnlyTheSelectedChip() {
        val selected = mutableStateOf("Videos")
        compose.setContent {
            MaterialTheme {
                HearthChoiceRow {
                    HearthChip("Photos", selected.value == "Photos", { selected.value = "Photos" })
                    HearthChip("Videos", selected.value == "Videos", { selected.value = "Videos" })
                }
            }
        }

        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .assertExists()
        compose.onNodeWithText("Videos").assertIsSelected()
        compose.onNodeWithText("Photos").performClick().assertIsSelected()
        compose.onNodeWithText("Videos").assertIsNotSelected()
    }

    @Test
    fun reopenedChoiceRowRevealsSavedLastChoiceWithoutSelectingAgain() {
        val open = mutableStateOf(true)
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                if (open.value) {
                    HearthChoiceRow(Modifier.width(220.dp)) {
                        listOf("Photos", "Videos", "Audio", "Projects", "From links").forEach {
                            label ->
                            HearthChip(
                                label,
                                selected = label == "From links",
                                onClick = { callbacks++ },
                                revealSelected = true,
                            )
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("From links").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { open.value = false }
        compose.runOnIdle { open.value = true }
        compose.onNodeWithText("From links").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, callbacks) }
    }

    @Test
    fun phoneBottomBarShowsAllFourDestinationsWithoutScrolling() {
        val labels = listOf("Home", "Agents", "Library", "Jobs")
        compose.setContent {
            MaterialTheme {
                HearthBottomNav(labels.map { HearthNavItem(it, it, HearthIconName.Home) },
                    "Home", {}, Modifier.width(340.dp))
            }
        }
        labels.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        val jobs = compose.onNodeWithText("Jobs").fetchSemanticsNode()
        assertTrue(jobs.boundsInRoot.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
    }

    @Test
    fun restoredOffscreenBottomTabIsVisibleAfterInitialPlacement() {
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                HearthBottomNav(
                    listOf(
                        HearthNavItem("home", "Home", HearthIconName.Home),
                        HearthNavItem("library", "Library", HearthIconName.Library),
                        HearthNavItem("jobs", "Jobs", HearthIconName.Jobs),
                    ),
                    "jobs",
                    { callbacks++ },
                    Modifier.width(190.dp),
                )
            }
        }

        compose.onNodeWithText("Home").assertIsNotDisplayed()
        compose.onNodeWithText("Jobs").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, callbacks) }
    }

    @Test
    fun disabledIconAndChoiceKeepTruthfulLabelsAndCannotActivate() {
        var callbacks = 0
        compose.setContent {
            MaterialTheme {
                Column {
                    HearthIconButton(
                        HearthIconName.Undo,
                        "Undo edit",
                        { callbacks++ },
                        enabled = false,
                    )
                    HearthChoiceChip("PNG", true, { callbacks++ }, enabled = false)
                }
            }
        }

        compose.onNodeWithContentDescription("Undo edit").assertIsNotEnabled().performTouchInput {
            click()
        }
        compose.onNodeWithText("PNG").assertIsSelected().assertIsNotEnabled().performTouchInput {
            click()
        }
        compose.runOnIdle { assertEquals(0, callbacks) }
    }
}
