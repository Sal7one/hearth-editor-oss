package dev.hearth.feature.photo

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.hearth.editor.core.*
import kotlin.test.*
import org.junit.Rule
import org.junit.Test

/** Regressions for real chip/slider actions; no pixel or Android-device result is implied. */
class PhotoFilterDraftControlsTest {
    @get:Rule val compose = createComposeRule()
    private val project =
        EditorProject(
            id = "filters",
            title = "Filters",
            kind = ProjectKind.PHOTO,
            assets =
                listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/source.png", "source.png")),
        )
    private val state = PhotoState(project, 8, 6, previewImage = ImageBitmap(8, 6))

    private fun select(kind: String) {
        compose.onNodeWithTag("photo.tone.$kind").performScrollTo().performClick()
    }

    private fun amount(value: Float) {
        compose
            .onNode(
                hasAnyAncestor(hasTestTag("photo.tone.slider")) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
            )
            .performSemanticsAction(SemanticsActions.SetProgress) {
                assertTrue(it(value))
            }
    }

    @Test
    fun baseChipsStartNeutralAndKeepAmountsUntilOneApplyOrCancel() {
        val draft = mutableStateOf(PhotoAdjustmentDraft(project.id, state.documentRevision))
        val applied = mutableListOf<PhotoEditBatch>()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.requiredSize(850.dp, 700.dp)) {
                    PhotoToneControls(
                        state,
                        {
                            if (it is PhotoAction.ApplyBaseDraft)
                                applied += assertIs<PhotoEditBatch>(it.command)
                        },
                        draft.value,
                        { draft.value = it },
                    )
                }
            }
        }
        select("blur")
        compose.runOnIdle {
            assertEquals(0, draft.value.amount)
            assertFalse(draft.value.dirty)
        }
        amount(20f)
        select("invert")
        compose.runOnIdle { assertEquals(0, draft.value.amount) }
        amount(40f)
        select("blur")
        compose.runOnIdle {
            assertEquals(20, draft.value.amount)
            assertTrue(applied.isEmpty())
        }
        compose.onNodeWithText("Apply changes").performClick()
        compose.runOnIdle {
            val command = applied.single()
            assertEquals(
                listOf(PhotoEditKind.INVERT, PhotoEditKind.BLUR),
                command.edits.map { it.kind },
            )
            assertEquals(listOf(40, 20), command.edits.map { it.amount })
            assertTrue(project.photoEdits.isEmpty())
        }
        compose.onNodeWithText("Cancel").performClick()
        select("invert")
        compose.runOnIdle {
            assertFalse(draft.value.dirty)
            assertEquals(0, draft.value.amount)
        }
    }

    @Test
    fun switchingAwayFromInvalidInputCannotEnablePartialApply() {
        val draft =
            mutableStateOf(
                PhotoAdjustmentDraft(project.id, state.documentRevision)
                    .withText("-")
                    .select(PhotoFilterKind.BLUR)
                    .withAmount(20)
            )
        compose.setContent {
            MaterialTheme {
                Column(Modifier.requiredSize(850.dp, 700.dp)) {
                    PhotoToneControls(state, {}, draft.value, { draft.value = it })
                }
            }
        }
        compose.onNodeWithText("Apply changes").assertIsNotEnabled()
        compose.onNodeWithTag("photo.tone.invalid").assertTextEquals("Check values: Exposure")
        select("exposure")
        compose.onNodeWithTag("photo.tone.exact").assertTextContains("-")
        compose.onNodeWithText("Reset selected").performClick()
        compose.onNodeWithText("Apply changes").assertIsEnabled()
        compose.runOnIdle { assertEquals(20, draft.value.amountFor(PhotoFilterKind.BLUR)) }
    }

    @Test
    fun layerChipsNeverPresetOrDiscardPeerFiltersAndSlidersCombineThem() {
        val layer =
            PhotoLayer(
                "paint",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 8,
                height = 6,
            )
        val saved = AddGeneratedPhotoLayer(layer).applyTo(project)
        val draft = mutableStateOf(PhotoLayerDraft.begin(saved, "r1"))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.requiredSize(850.dp, 400.dp)) {
                    val current = draft.value.document.photoLayers().single()
                    val session =
                        LayerSession(
                            current,
                            LayerTool.NONE,
                            false,
                            BrushSettings(),
                            {},
                            {},
                            {},
                            {},
                            layer,
                            draft.value.dirty,
                            draft.value.kind,
                            0,
                            { error("Selecting a filter must not cancel") },
                            {},
                        )
                    PhotoLayerFilterControls(
                        state.copy(project = draft.value.document),
                        current,
                        session,
                    ) {
                        if (it is PhotoAction.ChangeLayer)
                            draft.value = draft.value.preview(it.command)
                    }
                }
            }
        }
        fun chip(name: String) =
            compose.onNodeWithTag("photo.layer.filter.$name").performScrollTo().performClick()
        fun slider(value: Float) =
            compose
                .onNode(
                    hasAnyAncestor(hasTestTag("photo.layer.filter.slider")) and
                        SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
                )
                .performSemanticsAction(SemanticsActions.SetProgress) {
                    assertTrue(it(value))
                }
        chip("blur")
        compose.runOnIdle { assertFalse(draft.value.dirty) }
        slider(20f)
        chip("invert")
        compose.runOnIdle {
            assertEquals(
                20,
                draft.value.document.photoLayers().single().filterAmount(PhotoFilterKind.BLUR),
            )
        }
        slider(40f)
        chip("blur")
        compose.runOnIdle {
            val current = draft.value.document.photoLayers().single()
            assertEquals(20, current.filterAmount(PhotoFilterKind.BLUR))
            assertEquals(40, current.filterAmount(PhotoFilterKind.INVERT))
            assertEquals(saved, draft.value.cancel().document)
            assertEquals(2, assertIs<SetPhotoLayerFilters>(draft.value.command).to.size)
        }
    }
}
