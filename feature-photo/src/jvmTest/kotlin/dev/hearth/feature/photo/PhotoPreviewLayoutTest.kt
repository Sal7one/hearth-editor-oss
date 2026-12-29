package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.hearth.editor.core.*
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoPreviewLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val project =
        EditorProject(
            id = "layout",
            title = "Layout",
            kind = ProjectKind.PHOTO,
            assets =
                listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/source.png", "source.png")),
        )

    private fun revealApply() {
        // The action row has its own horizontal scroll. Scroll the vertical inspector explicitly.
        repeat(16) {
            if (compose.onNodeWithText("Apply changes").isDisplayed()) return
            compose.onNodeWithTag("photo.inspector").performSemanticsAction(
                SemanticsActions.ScrollBy
            ) {
                it(0f, 80f)
            }
        }
        compose.onNodeWithText("Apply changes").assertIsDisplayed()
    }

    @Test
    fun dirtyPendingAndReadyControlsCannotCollapseThePreview() {
        val state = mutableStateOf(PhotoState(project, 600, 400))
        compose.setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(384.dp, 700.dp)) {
                    PhotoEditorScreen(state.value, {}, image = { Box(it.background(Color.Green)) })
                }
            }
        }
        fun visibleHeight(): Float =
            compose
                .onNodeWithTag("photo.preview")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
                .height
        val initial = visibleHeight()
        compose.onNodeWithText("Black & white").performScrollTo().performClick()
        compose.runOnIdle { state.value = state.value.copy(previewPending = true) }
        assertTrue(visibleHeight() >= 140f)
        compose.runOnIdle {
            state.value =
                state.value.copy(previewPending = false, previewImage = ImageBitmap(600, 400))
        }
        assertTrue(visibleHeight() == initial, "Extra dirty/ready text must not resize the preview")
        revealApply()
        assertTrue(visibleHeight() == initial, "Scrolling controls must leave the preview pinned")
    }

    @Test
    fun resizingAndSmallerWindowKeepControlsReachable() {
        val height = mutableStateOf(700.dp)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(384.dp, height.value)) {
                    PhotoEditorScreen(
                        PhotoState(project, 600, 400),
                        {},
                        image = { Box(it.background(Color.Blue)) },
                    )
                }
            }
        }
        val before = compose.onNodeWithTag("photo.preview").fetchSemanticsNode().boundsInRoot.height
        compose.onNodeWithContentDescription("Smaller preview").performClick()
        val smaller =
            compose.onNodeWithTag("photo.preview").fetchSemanticsNode().boundsInRoot.height
        assertTrue(smaller < before)
        compose.runOnIdle { height.value = 420.dp }
        compose.onNodeWithTag("photo.preview").assertIsDisplayed()
        revealApply()
        compose.onNodeWithTag("photo.preview").assertIsDisplayed()
    }
}
