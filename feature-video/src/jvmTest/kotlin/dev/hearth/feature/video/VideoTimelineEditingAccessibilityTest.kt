package dev.hearth.feature.video

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test

class VideoTimelineEditingAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun collapsedPortraitPreviewKeepsAudioAndSaveReachableAtLargeText() {
        val actions = mutableListOf<VideoWorkspaceAction>()
        val state =
            VideoWorkspaceState(
                title = "Timeline",
                sourceTitle = "Timeline",
                sequenceMode = true,
                canTrim = true,
                canUndo = true,
                audioImportAvailable = true,
                sequenceClips = listOf(TimelineSequenceClip("still", "Photo", true, 0, 3_000_000)),
                selectedClipId = "still",
                clipEdit =
                    VideoClipEditState(
                        "still",
                        "Photo",
                        true,
                        "0",
                        "3",
                        "2",
                        null,
                        true,
                        true,
                        true,
                    ),
            )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                Box(Modifier.size(390.dp, 650.dp)) {
                    TimelineScreen(
                        state,
                        actions::add,
                        preview = { Text("PREVIEW OUTPUT") },
                        timeline = { Text("TIME RULER") },
                    )
                }
            }
        }
        compose.onNodeWithText("Hide preview").performScrollTo().performClick()
        compose.onNodeWithText("PREVIEW OUTPUT").assertDoesNotExist()
        compose
            .onNodeWithText("Add audio file")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose
            .onNodeWithText("Save photo duration")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(
            listOf(VideoWorkspaceAction.AddAudioFile, VideoWorkspaceAction.CommitClipEdit),
            actions,
        )
    }

    @Test
    fun invalidClipDraftCannotCommitButItsFieldsRemainEditable() {
        val actions = mutableListOf<VideoWorkspaceAction>()
        compose.setContent {
            SelectedClipEditor(
                VideoWorkspaceState(
                    title = "Timeline",
                    sourceTitle = "Timeline",
                    clipEdit =
                        VideoClipEditState(
                            "video",
                            "Second source",
                            false,
                            "2",
                            "1",
                            "0",
                            4_000_000,
                            false,
                            true,
                            true,
                        ),
                ),
                actions::add,
            )
        }
        compose.onNodeWithText("Save clip trim").assertIsNotEnabled()
        compose.onNodeWithText("Source end (seconds)").assertExists()
        compose.onNodeWithText("End must follow start and fit the source").assertExists()
        assertEquals(emptyList(), actions)
    }

    @Test
    fun temporaryPreviewLeavesFieldsEditableAndCancelSeparateFromSave() {
        val actions = mutableListOf<VideoWorkspaceAction>()
        compose.setContent {
            TimelineScreen(
                VideoWorkspaceState(
                    title = "Timeline",
                    sourceTitle = "Timeline",
                    sequenceMode = true,
                    canTrim = true,
                    supportedVideoDraft = true,
                    temporaryPreview = true,
                    clipEdit =
                        VideoClipEditState(
                            "still",
                            "Photo",
                            true,
                            "0",
                            "3",
                            "2",
                            null,
                            true,
                            true,
                            true,
                        ),
                ),
                actions::add,
                preview = { Text("TEMPORARY PLAYER") },
                timeline = { Text("RULER") },
            )
        }
        compose.onNodeWithText("Unsaved video preview").assertExists()
        compose.onNodeWithText("Temporary preview · Save to keep, Cancel to restore").assertExists()
        compose.onNodeWithText("Export").assertIsNotEnabled()
        compose.onNodeWithText("Photo duration (seconds)").performScrollTo().assertIsEnabled()
        compose
            .onNodeWithText("Cancel clip changes")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        compose
            .onNodeWithText("Save photo duration")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(
            listOf(VideoWorkspaceAction.DiscardClipEdit, VideoWorkspaceAction.CommitClipEdit),
            actions,
        )
    }
}
