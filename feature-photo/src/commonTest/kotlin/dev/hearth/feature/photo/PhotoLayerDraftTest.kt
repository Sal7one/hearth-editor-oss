package dev.hearth.feature.photo

import dev.hearth.editor.core.*
import kotlin.test.*

class PhotoLayerDraftTest {
    private val base =
        EditorProject(
            id = "project",
            title = "Photo",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/source", "photo.png")),
        )
    private val asset = ProjectAsset("sticker", AssetKind.PHOTO, "assets/sticker", "sticker.png")
    private val layer = PhotoLayer("layer", asset.id, 12, 18, 70, true)
    private val saved = AddPhotoLayer(asset, layer).applyTo(base)

    private fun begin(project: EditorProject = saved) = PhotoLayerDraft.begin(project, "saved-r1")

    @Test
    fun repeatedSliderUpdatesOnlyReplaceOneCandidateAndDoNotTouchSavedBytes() {
        val bytes = ProjectCodec.encode(saved)
        var draft = begin().preview(SetPhotoLayerOpacity(layer.id, 70, 40))
        draft = draft.preview(SetPhotoLayerOpacity(layer.id, 40, 25))
        assertEquals(SetPhotoLayerOpacity(layer.id, 70, 25), draft.commandFor(saved, "saved-r1"))
        assertEquals(saved.photoEdits.size + 1, draft.document.photoEdits.size)
        assertEquals(25, draft.document.photoLayers().single().opacityPercent)
        assertEquals(bytes, ProjectCodec.encode(saved))
        val committed = requireNotNull(draft.commandFor(saved, "saved-r1")).applyTo(saved)
        assertEquals(draft.document, committed)
        assertEquals(saved.livePhotoLayers(), committed.undoPhotoEdit().livePhotoLayers())
    }

    @Test
    fun cancelAndReturningToTheSavedValueRestoreTheExactSavedDocument() {
        val draft = begin().preview(SetPhotoLayerOpacity(layer.id, 70, 40))
        assertEquals(saved, draft.cancel().document)
        assertNull(draft.cancel().commandFor(saved, "saved-r1"))
        val restored = draft.preview(SetPhotoLayerOpacity(layer.id, 40, 70))
        assertFalse(restored.dirty)
        assertEquals(saved, restored.document)
    }

    @Test
    fun switchingInspectorsDiscardsTheOldPropertyButKeepsCommittedChanges() {
        val opacity = begin().preview(SetPhotoLayerOpacity(layer.id, 70, 40))
        val moved = opacity.preview(MovePhotoLayer(layer.id, 12, 18, 30, 40))
        assertEquals(LayerDraftKind.POSITION, moved.kind)
        assertEquals(MovePhotoLayer(layer.id, 12, 18, 30, 40), moved.command)
        val result = moved.document.photoLayers().single()
        assertEquals(70, result.opacityPercent)
        assertEquals(30 to 40, result.x to result.y)
        assertEquals(saved.photoEdits.size + 1, moved.document.photoEdits.size)
    }

    @Test
    fun transformBrowsingCombinesTurnsFlipsAndScaleIntoOneAbsoluteCommand() {
        val flipped = PhotoLayerTransform(flipHorizontal = true)
        val final = flipped.copy(quarterTurns = 1, scalePercent = 80)
        val draft =
            begin()
                .preview(SetPhotoLayerTransform(layer.id, layer.transform, flipped))
                .preview(SetPhotoLayerTransform(layer.id, flipped, final))
        assertEquals(SetPhotoLayerTransform(layer.id, layer.transform, final), draft.command)
        assertEquals(final, draft.document.photoLayers().single().transform)
        assertEquals(saved.photoEdits.size + 1, draft.document.photoEdits.size)
        assertEquals(
            saved,
            draft.preview(SetPhotoLayerTransform(layer.id, final, layer.transform)).document,
        )
    }

    @Test
    fun layerFiltersCombineDraftValuesAndPreserveSavedFiltersInOneCommand() {
        val existing = listOf(PhotoLayerFilter(PhotoFilterKind.CONTRAST, 10))
        val filtered = SetPhotoLayerFilters(layer.id, emptyList(), existing).applyTo(saved)
        val sepia = existing.withFilter(PhotoFilterKind.SEPIA, 25)
        val first = begin(filtered).preview(SetPhotoLayerFilters(layer.id, existing, sepia))
        val record = first.document.photoLayers().single()
        val combined = sepia.withFilter(PhotoFilterKind.GRAYSCALE, 40)
        val draft =
            first.preview(requireNotNull(filterCommand(record, PhotoFilterKind.GRAYSCALE, 40)))
        assertEquals(SetPhotoLayerFilters(layer.id, existing, combined), draft.command)
        assertEquals(combined, draft.document.photoLayers().single().filters)
        assertEquals(filtered, draft.cancel().document)
        assertEquals(filtered.livePhotoLayers(), draft.document.undoPhotoEdit().livePhotoLayers())
        val resetSepia =
            draft.preview(
                requireNotNull(
                    filterResetCommand(draft.document.photoLayers().single(), PhotoFilterKind.SEPIA)
                )
            )
        assertEquals(
            existing.withFilter(PhotoFilterKind.GRAYSCALE, 40),
            resetSepia.document.photoLayers().single().filters,
        )
    }

    @Test
    fun staleDocumentOrRevisionCannotProduceAnApplyCommand() {
        val draft = begin().preview(SetPhotoLayerOpacity(layer.id, 70, 40))
        assertNull(draft.commandFor(saved, "saved-r2"))
        assertNull(
            draft.commandFor(
                SetPhotoLayerVisibility(layer.id, true, false).applyTo(saved),
                "saved-r1",
            )
        )
        assertEquals(saved, draft.cancel().document)
    }

    @Test
    fun rotationRestoresTheTemporaryCandidateWithoutWritingOrRebasingIt() {
        val draft = begin().preview(MovePhotoLayer(layer.id, 12, 18, 30, 50))
        val restored = PhotoLayerDraft.restore(draft.save())
        assertEquals(draft.command, restored.command)
        assertEquals(draft.baseRevision, restored.baseRevision)
        assertEquals(draft.document, restored.document)
        assertEquals(saved, restored.cancel().document)
        assertFailsWith<IllegalArgumentException> { PhotoLayerDraft.restore(listOf("bad")) }
    }

    @Test
    fun maskVisibilityBlendAndReorderCanAllBeCancelledWithoutSaving() {
        val paint =
            PhotoLayer(
                "paint",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
            )
        val two = AddGeneratedPhotoLayer(paint).applyTo(saved)
        listOf<DocumentCommand>(
                SetPhotoLayerMask(layer.id, true),
                SetPhotoLayerVisibility(layer.id, true, false),
                SetPhotoLayerBlend(layer.id, PhotoBlendMode.NORMAL, PhotoBlendMode.SCREEN),
                ReorderPhotoLayer(layer.id, 0, 1),
            )
            .forEach { command ->
                val draft = begin(two).preview(command)
                assertTrue(draft.dirty)
                assertEquals(two, draft.cancel().document)
                assertEquals(two.photoEdits.size + 1, draft.document.photoEdits.size)
            }
    }

    @Test
    fun onePaintGestureRemainsTemporaryAndUndoRemovesTheAppliedStroke() {
        val paint =
            PhotoLayer(
                "paint",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
            )
        val painted = AddGeneratedPhotoLayer(paint).applyTo(saved)
        val command =
            requireNotNull(
                strokeCommand(
                    paint,
                    PhotoStrokeTarget.PAINT,
                    PhotoStrokeMode.PAINT,
                    BrushSettings(radiusPx = 2),
                    listOf(1f to 2f, 6f to 7f),
                )
            )
        val draft = begin(painted).preview(command)
        assertEquals(1, draft.document.livePhotoLayers().last().paintStrokes.size)
        assertEquals(painted, draft.cancel().document)
        val applied = requireNotNull(draft.commandFor(painted, "saved-r1")).applyTo(painted)
        assertEquals(painted.livePhotoLayers(), applied.undoPhotoEdit().livePhotoLayers())
    }

    @Test
    fun structuralChangesPreviewAndCancelWithoutWriting() {
        val removed = begin().preview(RemovePhotoLayer(layer))
        assertTrue(removed.document.photoLayers().isEmpty())
        assertEquals(saved, removed.cancel().document)
        assertEquals(RemovePhotoLayer(layer), removed.commandFor(saved, "saved-r1"))
        val paint =
            PhotoLayer(
                "paint",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
            )
        val added = begin().preview(AddGeneratedPhotoLayer(paint))
        assertEquals(listOf(layer, paint), added.document.photoLayers())
        assertEquals(saved, added.cancel().document)
        val duplicated = begin().preview(DuplicatePhotoLayer(layer.id, "copy", 16, 22))
        assertEquals(2, duplicated.document.photoLayers().size)
        assertEquals(saved, duplicated.cancel().document)
        assertEquals(saved.livePhotoLayers(), duplicated.document.undoPhotoEdit().livePhotoLayers())
    }

    @Test
    fun unverifiedImageIntakeAndInvalidLayerTargetsCannotMasqueradeAsPreviews() {
        assertFailsWith<IllegalArgumentException> { begin().preview(AddPhotoLayer(asset, layer)) }
        assertFailsWith<IllegalArgumentException> {
            begin().preview(SetPhotoLayerOpacity("missing", 70, 30))
        }
        assertFailsWith<IllegalArgumentException> {
            begin().preview(SetPhotoLayerOpacity(layer.id, 70, 120))
        }
    }
}
