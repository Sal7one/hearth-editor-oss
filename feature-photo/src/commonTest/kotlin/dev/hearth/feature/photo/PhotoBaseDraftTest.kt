package dev.hearth.feature.photo

import dev.hearth.editor.core.*
import kotlin.test.*

class PhotoBaseDraftTest {
    private val original =
        EditorProject(
            id = "photo-a",
            title = "Photo",
            kind = ProjectKind.PHOTO,
            assets =
                listOf(
                    ProjectAsset("original", AssetKind.PHOTO, "assets/original.png", "photo.png")
                ),
        )
    private val revision = "saved-r0"

    private fun reopen(project: EditorProject): EditorProject =
        assertIs<DocumentRead.Opened>(
                ProjectDocumentCodec.read(
                    ProjectDocumentCodec.encode(ProjectCheckpoint(3, project))
                )
            )
            .checkpoint
            .project

    @Test
    fun blackWhiteAndSliderOnlyConstructAnUnsavedCandidateUntilExplicitApply() {
        val before = ProjectCodec.encode(original)
        val draft =
            PhotoAdjustmentDraft(original.id, revision).withColor(true, false).withAmount(35)
        val preview = assertNotNull(draft.preview(original, revision))
        assertEquals(
            listOf(PhotoEditKind.GRAYSCALE, PhotoEditKind.EXPOSURE),
            preview.photoEdits.map { it.kind },
        )
        assertEquals(35, preview.photoEdits.last().amount)
        assertEquals(listOf(2), preview.photoUndoGroups)
        assertEquals(before, ProjectCodec.encode(original))
        assertNull(draft.reset().preview(original, revision))
        assertEquals(before, ProjectCodec.encode(original))
        val applied = assertNotNull(draft.command(original, revision)).applyTo(original)
        assertEquals(preview, applied)
        assertEquals(original.photoEdits, reopen(applied).undoPhotoEdit().photoEdits)
        assertEquals(applied, reopen(applied).undoPhotoEdit().redoPhotoEdit())
    }

    @Test
    fun repeatedColorClicksNeverDuplicateAnEditAndReturningToSavedChoiceCancelsIt() {
        val first = PhotoAdjustmentDraft(original.id, revision).withColor(true, false)
        val twice = first.withColor(true, false)
        assertEquals(first, twice)
        assertEquals(1, assertNotNull(twice.preview(original, revision)).photoEdits.size)
        assertFalse(twice.withColor(false, false).dirty)
        assertNull(twice.withColor(false, false).command(original, revision))
        val grayscale = SetBlackAndWhite(true).applyTo(original)
        val none = PhotoAdjustmentDraft(original.id, revision).withColor(false, true)
        assertEquals(
            PhotoEditKind.GRAYSCALE_OFF,
            assertNotNull(none.command(grayscale, revision)).edits.single().kind,
        )
        assertFalse(assertNotNull(none.preview(grayscale, revision)).blackAndWhiteEnabled())
        assertTrue(grayscale.blackAndWhiteEnabled())
    }

    @Test
    fun invalidToneDoesNotPreviewOrCommitOnlyTheValidColorPart() {
        val invalid =
            PhotoAdjustmentDraft(original.id, revision).withColor(true, false).withText("-")
        assertTrue(invalid.dirty)
        assertNull(invalid.command(original, revision))
        assertNull(invalid.preview(original, revision))
    }

    @Test
    fun stalePhotoIdentityNeverRebasesAPreviewOrCommand() {
        val draft = PhotoAdjustmentDraft(original.id, revision).withColor(true, false)
        assertNull(draft.preview(original, "changed"))
        assertNull(draft.command(original.copy(id = "another"), revision))
        val saved = listOf(original.id, revision, "EXPOSURE", "0.35", "true")
        assertTrue(PhotoAdjustmentDraft.restore(saved, original.id, revision).dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved, original.id, "changed").dirty)
        assertFalse(PhotoAdjustmentDraft.restore(saved, "another", revision).dirty)
        assertFalse(
            PhotoAdjustmentDraft.restore(saved.dropLast(1) + "invalid", original.id, revision).dirty
        )
    }

    @Test
    fun changingFiltersCombinesAllTemporaryAmountsAndKeepsTheColorChoice() {
        val exposure =
            PhotoAdjustmentDraft(original.id, revision).withColor(true, false).withAmount(35)
        val sepia = exposure.select(PhotoFilterKind.SEPIA).withAmount(25)
        val invert = sepia.select(PhotoFilterKind.INVERT).withAmount(40)
        assertEquals(
            listOf(
                PhotoEditKind.GRAYSCALE,
                PhotoEditKind.EXPOSURE,
                PhotoEditKind.SEPIA,
                PhotoEditKind.INVERT,
            ),
            assertNotNull(invert.command(original, revision)).edits.map { it.kind },
        )
        assertTrue(original.photoEdits.isEmpty())
        assertEquals(
            listOf(PhotoEditKind.GRAYSCALE, PhotoEditKind.EXPOSURE, PhotoEditKind.SEPIA),
            assertNotNull(sepia.command(original, revision)).edits.map { it.kind },
        )
        val applied = assertNotNull(invert.command(original, revision)).applyTo(original)
        assertEquals(invert.preview(original, revision), applied)
        assertTrue(reopen(applied).undoPhotoEdit().photoEdits.isEmpty())
        assertEquals(applied, reopen(applied).undoPhotoEdit().redoPhotoEdit())
    }

    @Test
    fun allAvailableFiltersCanApplyAsOneReopenedUndoGroupInCanonicalOrder() {
        fun draft(order: List<PhotoFilterKind>): PhotoAdjustmentDraft =
            order.fold(PhotoAdjustmentDraft(original.id, revision).withColor(true, false)) { d, kind
                ->
                d.select(kind).withAmount(10)
            }
        val forward = draft(BASE_ADJUST_KINDS)
        val backward = draft(BASE_ADJUST_KINDS.reversed())
        val command = assertNotNull(forward.command(original, revision))
        assertEquals(command, backward.command(original, revision))
        assertEquals(11, command.edits.size)
        val saved = reopen(command.applyTo(original))
        assertEquals(listOf(11), saved.photoUndoGroups)
        assertTrue(saved.undoPhotoEdit().photoEdits.isEmpty())
        assertEquals(saved, reopen(saved.undoPhotoEdit()).redoPhotoEdit())
        assertNull(forward.reset().command(original, revision))
    }

    @Test
    fun invalidInactiveSettingBlocksTheWholeBatchRatherThanSavingAPartialResult() {
        val draft =
            PhotoAdjustmentDraft(original.id, revision)
                .select(PhotoFilterKind.INVERT)
                .withAmount(30)
                .select(PhotoFilterKind.EXPOSURE)
                .withText("-")
                .select(PhotoFilterKind.BLUR)
                .withAmount(20)
        assertEquals(20, draft.amount)
        assertNull(draft.command(original, revision))
        assertNull(draft.preview(original, revision))
        val fixed = draft.select(PhotoFilterKind.EXPOSURE).withAmount(-50)
        assertEquals(3, assertNotNull(fixed.command(original, revision)).edits.size)
        assertEquals(30, fixed.amountFor(PhotoFilterKind.INVERT))
        assertEquals(20, fixed.amountFor(PhotoFilterKind.BLUR))
    }

    @Test
    fun cropThenTransformsUseSavedPixelCoordinatesAndCommitAsOneUndo() {
        val selection = CropSelection.fromPixels(600, 400, 100, 50, 300, 200)
        val draft =
            PhotoCropDraft(
                original.id,
                revision,
                crop = CropDraft(CropRatio.FREE, selection),
                turns = 1,
                flipHorizontal = true,
                straighten = 1250,
            )
        val command = assertNotNull(draft.command(600, 400))
        assertEquals(
            listOf(
                PhotoEditKind.CROP,
                PhotoEditKind.ROTATE_90,
                PhotoEditKind.FLIP_HORIZONTAL,
                PhotoEditKind.STRAIGHTEN,
            ),
            command.edits.map { it.kind },
        )
        assertEquals(PhotoEdit(PhotoEditKind.CROP, 100, 50, 300, 200), command.edits.first())
        assertEquals(PhotoAdjustments.straighten(200, 300, 1250), command.edits.last())
        val preview = assertNotNull(draft.preview(original, revision, 600, 400))
        assertTrue(original.photoEdits.isEmpty())
        assertEquals(listOf(4), preview.photoUndoGroups)
        assertEquals(original.photoEdits, reopen(preview).undoPhotoEdit().photoEdits)
        assertEquals(preview, reopen(preview).undoPhotoEdit().redoPhotoEdit())
        assertNull(draft.reset().preview(original, revision, 600, 400))
    }

    @Test
    fun maximumCropTransactionIsBoundedAndNetIdentityCannotApply() {
        val full =
            PhotoCropDraft(
                original.id,
                revision,
                crop =
                    CropDraft(
                        CropRatio.FREE,
                        CropSelection.fromPixels(600, 400, 10, 10, 300, 200),
                    ),
                turns = 3,
                flipHorizontal = true,
                flipVertical = true,
                straighten = 4500,
            )
        assertEquals(7, assertNotNull(full.command(600, 400)).edits.size)
        val initial = PhotoCropDraft(original.id, revision)
        assertFalse((1..4).fold(initial) { draft, _ -> draft.rotate() }.dirty)
        assertNull((1..4).fold(initial) { draft, _ -> draft.rotate() }.command(600, 400))
        assertNull(initial.command(600, 400))
        assertFailsWith<IllegalArgumentException> { initial.copy(turns = 4) }
        assertFailsWith<IllegalArgumentException> { initial.copy(straighten = 4501) }
    }

    @Test
    fun cropRestorationChecksRevisionAndRejectsMalformedGeometry() {
        val saved =
            listOf(original.id, revision, "FREE", 0.1f, 0.2f, 0.8f, 0.9f, 1, true, false, 100)
        assertTrue(PhotoCropDraft.restore(saved, original.id, revision).dirty)
        assertFalse(PhotoCropDraft.restore(saved, original.id, "changed").dirty)
        assertFalse(PhotoCropDraft.restore(saved, "another", revision).dirty)
        assertFalse(PhotoCropDraft.restore(saved.take(3), original.id, revision).dirty)
        val damaged = saved.toMutableList().apply { this[3] = Float.NaN }
        assertFalse(PhotoCropDraft.restore(damaged, original.id, revision).dirty)
        assertNull(
            PhotoCropDraft.restore(saved, original.id, revision)
                .preview(original, "changed", 600, 400)
        )
    }

    @Test
    fun resizeRestorationNeverAdoptsOldDimensionsForANewBase() {
        val saved = listOf(original.id, revision, 600, 400, 300, 200, true)
        assertTrue(ResizeDraft.restore(saved, original.id, revision, 600, 400).valid)
        assertFalse(ResizeDraft.restore(saved, original.id, "changed", 600, 400).valid)
        assertFalse(ResizeDraft.restore(saved, "another", revision, 600, 400).valid)
        assertFalse(ResizeDraft.restore(saved, original.id, revision, 400, 600).valid)
        assertFalse(ResizeDraft.restore(saved.take(2), original.id, revision, 600, 400).valid)
    }
}
