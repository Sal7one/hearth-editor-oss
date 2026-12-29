package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoEditBatchTest {
    private val original = fixturePhoto.copy(photoEdits = emptyList(), redoEdits = emptyList())
    private val grayscale = PhotoEdit(PhotoEditKind.GRAYSCALE)
    private val crop = PhotoEdit(PhotoEditKind.CROP, 0, 0, 300, 600)
    private val flip = PhotoEdit(PhotoEditKind.FLIP_HORIZONTAL)
    private val batch = PhotoEditBatch(listOf(grayscale, crop))

    private fun reopen(project: EditorProject): EditorProject =
        assertIs<DocumentRead.Opened>(
                ProjectDocumentCodec.read(
                    ProjectDocumentCodec.encode(ProjectCheckpoint(3, project))
                )
            )
            .checkpoint
            .project

    private fun append(
        checkpoint: ProjectCheckpoint,
        command: DocumentCommand,
    ): AppendResult.Ready =
        assertIs<AppendResult.Ready>(
            AutosaveJournal.prepareAppend(checkpoint, checkpoint.revision, command)
        )

    @Test
    fun oneInstructionUsesOneRevisionAndOneUndoAfterJournalReplayAndCheckpointReopen() {
        val initial = ProjectCheckpoint(0, original)
        val added = append(initial, batch)
        assertEquals(1L, added.next.revision)
        assertTrue("\"type\":\"photo.batch\"" in added.record.decodeToString())
        val replayed =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(initial, added.record))
        assertEquals(1, replayed.applied)
        assertEquals(listOf(grayscale, crop), replayed.state.project.photoEdits)
        assertEquals(listOf(2), replayed.state.project.photoUndoGroups)
        val opened = ProjectCheckpoint(1, reopen(replayed.state.project))
        val undone = append(opened, DocumentCommand.UndoPhotoEdit)
        assertTrue(undone.next.project.photoEdits.isEmpty())
        assertEquals(listOf(crop, grayscale), undone.next.project.redoEdits)
        assertEquals(listOf(2), undone.next.project.photoRedoGroups)
        val redone = append(undone.next, DocumentCommand.RedoPhotoEdit)
        assertEquals(added.next.project, redone.next.project)
        assertEquals(3L, redone.next.revision)
        assertEquals(
            redone.next,
            assertIs<ReplayResult.Recovered>(
                    AutosaveJournal.replay(initial, added.record + undone.record + redone.record)
                )
                .state,
        )
    }

    @Test
    fun twoBatchesUndoAndRedoWithCorrectInternalAndStackOrder() {
        val secondEdits =
            listOf(
                flip,
                PhotoEdit(PhotoEditKind.CONTRAST, amount = 25),
                PhotoEdit(PhotoEditKind.ROTATE_90),
            )
        val first = batch.applyTo(original)
        val second = PhotoEditBatch(secondEdits).applyTo(first)
        val once = reopen(second.undoPhotoEdit())
        assertEquals(listOf(grayscale, crop), once.photoEdits)
        assertEquals(secondEdits.asReversed(), once.redoEdits)
        val twice = reopen(once.undoPhotoEdit())
        assertEquals(secondEdits.asReversed() + listOf(crop, grayscale), twice.redoEdits)
        assertEquals(listOf(3, 2), twice.photoRedoGroups)
        assertEquals(once, reopen(twice.redoPhotoEdit()))
        assertEquals(second, reopen(twice.redoPhotoEdit().redoPhotoEdit()))
    }

    @Test
    fun existingLegacyEditsBecomeIndividualGroupsAndOldRedoIsDropped() {
        val legacy =
            original
                .addPhotoEdit(flip)
                .addPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_180))
                .undoPhotoEdit()
        val changed = batch.applyTo(legacy)
        assertEquals(listOf(1, 2), changed.photoUndoGroups)
        assertEquals(emptyList(), changed.photoRedoGroups)
        assertEquals(emptyList(), changed.redoEdits)
        val undoBatch = changed.undoPhotoEdit()
        assertEquals(listOf(flip), undoBatch.photoEdits)
        assertTrue(undoBatch.undoPhotoEdit().photoEdits.isEmpty())
        assertEquals(changed, undoBatch.undoPhotoEdit().redoPhotoEdit().redoPhotoEdit())
    }

    @Test
    fun ordinaryEditsAfterBatchUseSingleUndoAndInvalidateGroupedRedo() {
        val changed = batch.applyTo(original).addPhotoEdit(flip)
        assertEquals(listOf(2, 1), changed.photoUndoGroups)
        assertEquals(batch.applyTo(original).photoEdits, changed.undoPhotoEdit().photoEdits)
        val replaced = changed.undoPhotoEdit().undoPhotoEdit().addPhotoEdit(flip)
        assertEquals(listOf(1), replaced.photoUndoGroups)
        assertEquals(emptyList(), replaced.photoRedoGroups)
        assertTrue(replaced.redoEdits.isEmpty())
        assertEquals(replaced, replaced.redoPhotoEdit())
    }

    @Test
    fun legacySingleEditBytesAndBehaviorRemainUnchanged() {
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
        assertEquals(SCHEMA1_VIDEO, ProjectCodec.encode(fixtureVideo))
        val single = original.addPhotoEdit(grayscale)
        assertNull(single.photoUndoGroups)
        assertNull(single.photoRedoGroups)
        assertFalse("photoUndoGroups" in ProjectCodec.encode(single))
        assertFalse("photoRedoGroups" in ProjectDocumentCodec.encode(ProjectCheckpoint(0, single)))
        assertEquals(single, single.undoPhotoEdit().redoPhotoEdit())
    }

    @Test
    fun bothCodecFormsRetainGroupsIncludingAnEmptyAppliedHistory() {
        val undone = batch.applyTo(original).undoPhotoEdit()
        assertEquals(undone, ProjectCodec.decode(ProjectCodec.encode(undone)))
        assertEquals(undone, reopen(undone))
        assertEquals(emptyList(), undone.photoUndoGroups)
        assertEquals(listOf(2), undone.photoRedoGroups)
        assertEquals(batch.applyTo(original), reopen(undone).redoPhotoEdit())
    }

    @Test
    fun invalidGroupMetadataIsRefusedByBothReaders() {
        val valid = batch.applyTo(original)
        listOf(
                valid.copy(photoUndoGroups = null),
                valid.copy(photoRedoGroups = null),
                valid.copy(photoUndoGroups = emptyList()),
                valid.copy(photoUndoGroups = listOf(0, 2)),
                valid.copy(photoUndoGroups = listOf(-1, 3)),
                valid.copy(photoUndoGroups = listOf(3)),
                valid.copy(photoUndoGroups = listOf(Int.MAX_VALUE, Int.MAX_VALUE)),
                valid.copy(photoEdits = List(17) { grayscale }, photoUndoGroups = listOf(17)),
                valid.copy(redoEdits = listOf(flip), photoRedoGroups = emptyList()),
                fixtureVideo.copy(photoUndoGroups = emptyList(), photoRedoGroups = emptyList()),
            )
            .forEach { invalid ->
                assertFailsWith<IllegalArgumentException>(invalid.toString()) { invalid.validate() }
            }
        val encoded =
            ProjectCodec.encode(valid)
                .replace("\"photoUndoGroups\": [\n        2\n    ]", "\"photoUndoGroups\": [3]")
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(encoded) }
        val v2 =
            ProjectDocumentCodec.encode(ProjectCheckpoint(0, valid))
                .replace("\"photoUndoGroups\":[2]", "\"photoUndoGroups\":[3]")
        assertIs<DocumentRead.Invalid>(ProjectDocumentCodec.read(v2))
    }

    @Test
    fun batchIsBoundedAndCannotCarryLayerEditsOrRunOnVideo() {
        assertFailsWith<IllegalArgumentException> { PhotoEditBatch(emptyList()) }
        assertFailsWith<IllegalArgumentException> { PhotoEditBatch(List(17) { grayscale }) }
        val layer =
            PhotoLayer(
                id = "paint",
                x = 0,
                y = 0,
                opacityPercent = 100,
                visible = true,
                kind = PhotoLayerKind.PAINT,
                width = 2,
                height = 2,
            )
        val edit = PhotoEdit(PhotoEditKind.LAYER, layer = PhotoLayerEdit(PhotoLayerOp.ADD, layer))
        assertFailsWith<IllegalArgumentException> { PhotoEditBatch(listOf(grayscale, edit)) }
        val layerProject = original.addGeneratedPhotoLayer(layer)
        assertFailsWith<IllegalArgumentException> {
            layerProject
                .copy(
                    photoEdits = listOf(grayscale, edit),
                    photoUndoGroups = listOf(2),
                    photoRedoGroups = emptyList(),
                )
                .validate()
        }
        assertIs<AppendResult.Rejected>(
            AutosaveJournal.prepareAppend(ProjectCheckpoint(0, fixtureVideo), 0, batch)
        )
        assertEquals(8, PhotoEditBatch(List(8) { grayscale }).applyTo(original).photoEdits.size)
        assertEquals(16, PhotoEditBatch(List(16) { grayscale }).applyTo(original).photoEdits.size)
    }

    @Test
    fun expandedGroupsSurviveJournalReplayAndAdvertiseTheirReaderRequirementIncludingRedo() {
        val eleven = PhotoEditBatch(List(11) { PhotoAdjustments.contrast(1) })
        val initial = ProjectCheckpoint(0, original)
        val ready = append(initial, eleven)
        val saved =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(initial, ready.record))
                .state
                .project
        assertEquals(listOf(11), saved.photoUndoGroups)
        assertEquals(saved, reopen(saved))
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS_V2 in
                ProjectBundleCodec.requiredCapabilities(saved)
        )
        val undone = reopen(saved.undoPhotoEdit())
        assertTrue(undone.photoEdits.isEmpty())
        assertEquals(listOf(11), undone.photoRedoGroups)
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS_V2 in
                ProjectBundleCodec.requiredCapabilities(undone)
        )
        assertEquals(saved, undone.redoPhotoEdit())
        assertFalse(
            ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS_V2 in
                ProjectBundleCodec.requiredCapabilities(batch.applyTo(original))
        )
    }

    @Test
    fun noPartialInstructionSurvivesInvalidGeometryOrInterruptedFinalRecord() {
        val overflow =
            PhotoEditBatch(
                listOf(grayscale, PhotoEdit(PhotoEditKind.CROP, Int.MAX_VALUE - 1, 0, 10, 10))
            )
        val initial = ProjectCheckpoint(0, original)
        assertIs<AppendResult.Rejected>(AutosaveJournal.prepareAppend(initial, 0, overflow))
        val record = append(initial, batch).record
        for (bytesWritten in 0 until record.size) {
            val state =
                assertIs<ReplayResult.Recovered>(
                        AutosaveJournal.replay(initial, record.copyOf(bytesWritten))
                    )
                    .state
            assertEquals(initial, state, "Interrupted at $bytesWritten/${record.size}")
        }
        assertEquals(original, initial.project)
    }

    @Test
    fun groupedHistoryStaysBoundedByTotalEditCount() {
        val full = original.copy(photoEdits = List(DocumentSchema.MAX_PHOTO_HISTORY) { grayscale })
        assertIs<AppendResult.Rejected>(
            AutosaveJournal.prepareAppend(ProjectCheckpoint(0, full), 0, batch)
        )
        val almostFull =
            original.copy(photoEdits = List(DocumentSchema.MAX_PHOTO_HISTORY - 2) { grayscale })
        assertEquals(DocumentSchema.MAX_PHOTO_HISTORY, batch.applyTo(almostFull).photoEdits.size)
    }

    @Test
    fun ordinaryLayerEditsRemainSingleUndoGroupsAndNewBatchDropsUnreachableRedoImages() {
        val asset = ProjectAsset("layer", AssetKind.PHOTO, "assets/layer", "layer.png")
        val layer = PhotoLayer("layer-record", asset.id, 0, 0, 100, true)
        val withLayer = batch.applyTo(original).addPhotoLayer(asset, layer)
        assertEquals(listOf(2, 1), withLayer.photoUndoGroups)
        assertEquals(listOf(layer), withLayer.photoLayers())
        val undone = withLayer.undoPhotoEdit()
        assertTrue(undone.photoLayers().isEmpty())
        assertEquals(listOf(1), undone.photoRedoGroups)
        assertEquals(withLayer, undone.redoPhotoEdit())
        val replaced = PhotoEditBatch(listOf(flip)).applyTo(undone)
        assertEquals(listOf(2, 1), replaced.photoUndoGroups)
        assertEquals(original.assets, replaced.assets)
        assertTrue(replaced.redoEdits.isEmpty())
    }

    @Test
    fun bundlesRequireTheGroupCapabilityWhileAnyGroupedHistoryRemains() {
        val grouped = batch.applyTo(original)
        val capability = ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS
        assertTrue(capability in ProjectBundleFormat.READABLE_CAPABILITIES)
        assertTrue(capability in ProjectBundleCodec.requiredCapabilities(grouped))
        assertTrue(capability in ProjectBundleCodec.requiredCapabilities(grouped.undoPhotoEdit()))
        assertFalse(capability in ProjectBundleCodec.requiredCapabilities(fixturePhoto))
        val manifest =
            ProjectBundleManifest(
                ProjectBundleFormat.FORMAT,
                1,
                1,
                BundleWriter("test", "1"),
                BundleProject(original.id, 1, ProjectKind.PHOTO),
                BundleDocument(ProjectBundleFormat.DOCUMENT, 2, 1, "a".repeat(64)),
                ProjectBundleCodec.requiredCapabilities(grouped),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
            )
        ProjectBundleCodec.checkCapabilities(manifest)
        val rejected =
            assertFailsWith<BundleCapabilityException> {
                ProjectBundleCodec.checkCapabilities(
                    manifest,
                    ProjectBundleFormat.READABLE_CAPABILITIES - capability,
                )
            }
        assertEquals(setOf(capability), rejected.missing)
    }
}
