package dev.hearth.feature.video

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthMediaKind
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AddMediaTileAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private val item = VideoMediaItem("asset-1", "clip.mp4", HearthMediaKind.Video)

    @Test
    fun oneTileNodeContainsKindTitleSelectionAndClickWithoutDecorativeStops() {
        val selected = mutableStateOf(false)
        compose.setContent {
            AddMediaTile(
                item,
                selected.value,
                AppLanguage.EN,
                { selected.value = !selected.value },
                thumbnail = { _, _ -> androidx.compose.material3.Text("Decorative thumbnail") },
                modifier = Modifier.width(120.dp),
            )
        }

        val tile = compose.onNodeWithContentDescription("Video, clip.mp4")
        tile
            .assertIsNotSelected()
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected")
            )
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        compose.onAllNodesWithContentDescription("Video, clip.mp4").assertCountEquals(1)
        compose
            .onAllNodesWithContentDescription("Video, clip.mp4", useUnmergedTree = true)
            .assertCountEquals(1)
        compose
            .onNodeWithContentDescription("Video, clip.mp4", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertIsNotSelected()
        compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(1)
        compose
            .onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus),
                useUnmergedTree = true,
            )
            .assertCountEquals(1)
        compose.onAllNodesWithText("Decorative thumbnail").assertCountEquals(0)
        compose.onAllNodesWithText("clip.mp4").assertCountEquals(0)
        tile
            .performClick()
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        tile
            .performClick()
            .assertIsNotSelected()
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected")
            )
    }

    @Test
    fun keyboardEnterActivatesSelectionOnceAndTileMeetsMinimumTarget() {
        val selected = mutableStateOf(false)
        var calls = 0
        compose.setContent {
            AddMediaTile(
                item,
                selected.value,
                AppLanguage.EN,
                onClick = {
                    calls++
                    selected.value = !selected.value
                },
                thumbnail = { _, _ -> },
                modifier = Modifier.width(80.dp),
            )
        }

        compose
            .onNodeWithContentDescription("Video, clip.mp4")
            .performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
            .assertIsSelected()
            .performKeyInput { pressKey(Key.Enter) }
            .assertIsNotSelected()
        compose.runOnIdle { assertEquals(2, calls) }
        val bounds =
            compose.onNodeWithContentDescription("Video, clip.mp4").getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 44.dp && bounds.bottom - bounds.top >= 44.dp)
    }

    @Test
    fun touchTapActivatesTheSameSelectionOnce() {
        val selected = mutableStateOf(false)
        var calls = 0
        compose.setContent {
            AddMediaTile(
                item,
                selected.value,
                AppLanguage.EN,
                onClick = {
                    calls++
                    selected.value = !selected.value
                },
                thumbnail = { _, _ -> },
            )
        }

        compose.onNodeWithContentDescription("Video, clip.mp4").performTouchInput { click() }
        compose
            .onNodeWithContentDescription("Video, clip.mp4")
            .assertIsSelected()
            .performTouchInput { click() }
            .assertIsNotSelected()
        compose.runOnIdle { assertEquals(2, calls) }
    }

    @Test
    fun selectionStateDescriptionFollowsTheCurrentLanguage() {
        val language = mutableStateOf(AppLanguage.AR)
        val selected = mutableStateOf(false)
        compose.setContent {
            AddMediaTile(
                item,
                selected.value,
                language.value,
                onClick = { selected.value = !selected.value },
                thumbnail = { _, _ -> },
            )
        }

        compose
            .onNodeWithContentDescription("فيديو, clip.mp4")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "غير محدد"))
            .performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "محدد"))
        compose.runOnIdle { language.value = AppLanguage.ZH }
        compose
            .onNodeWithContentDescription("视频, clip.mp4")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已选择"))
    }
}
