package com.sal7one.heartheditor

import dev.hearth.core.automation.PhotoFrame
import dev.hearth.editor.core.AddPhotoLayer
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.RemovePhotoLayer
import dev.hearth.editor.core.SetPhotoLayerOpacity
import dev.hearth.editor.core.SetPhotoLayerVisibility
import dev.hearth.editor.core.photoLayers
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** P03 layer commands through the same checkpoint/journal files the Android store uses. */
class PhotoLayerPersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    private object PlainFiles : AtomicFiles {
        override fun read(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

        override fun write(file: File, bytes: ByteArray) {
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(bytes)
            java.nio.file.Files.move(
                temporary.toPath(),
                file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private val photo =
        EditorProject(
                id = "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
                title = "red-qa",
                kind = ProjectKind.PHOTO,
                assets =
                    listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red.png")),
            )
            .addPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90))
    private val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
    private val layer = PhotoLayer("l1", image.id, -4, 12, 100, true)

    private fun directory(): File =
        folder.newFolder().also { File(it, "project.json").writeText(ProjectCodec.encode(photo)) }

    private fun files(directory: File) =
        ProjectDocumentFiles(directory, PlainFiles) { 1_790_000_000_000 }

    @Test
    fun layerCommandsAreJournaledAndSurviveReopenAndUndo() {
        val directory = directory()
        var current = files(directory).open().document
        for (command in
            listOf(
                AddPhotoLayer(image, layer),
                SetPhotoLayerOpacity("l1", 100, 40),
                SetPhotoLayerVisibility("l1", true, false),
            )) {
            current = files(directory).commit(current.project, current.revision, command).document
        }
        assertEquals(3L, current.revision)
        val expected = layer.copy(opacityPercent = 40, visible = false)
        assertEquals(listOf(expected), current.project.photoLayers())

        // A fresh reader (a reopen) replays the same document from the journal and mirror.
        val reopened = files(directory).open()
        assertEquals(current, reopened.document)
        assertEquals(
            current.project,
            ProjectCodec.decode(File(directory, "project.json").readText()),
        )

        // Undo across the reopen restores the previous layer state; Redo reapplies it.
        val undone =
            files(directory)
                .commit(reopened.document.project, 3, DocumentCommand.UndoPhotoEdit)
                .document
        assertEquals(listOf(expected.copy(visible = true)), undone.project.photoLayers())
        val redone =
            files(directory).commit(undone.project, 4, DocumentCommand.RedoPhotoEdit).document
        assertEquals(listOf(expected), redone.project.photoLayers())

        val removed =
            files(directory).commit(redone.project, 5, RemovePhotoLayer(expected)).document
        assertEquals(emptyList<PhotoLayer>(), removed.project.photoLayers())
        assertEquals(removed, files(directory).open().document)
    }

    @Test
    fun staleScreensAndStaleValuesAreRefusedWithoutWriting() {
        val directory = directory()
        val start = files(directory).open().document
        val added = files(directory).commit(start.project, 0, AddPhotoLayer(image, layer)).document
        val journal = File(directory, ProjectDocumentFiles.JOURNAL)
        val before = journal.readBytes()

        // A screen still showing the pre-layer photo cannot commit against the new document.
        assertThrows(ProjectChangedException::class.java) {
            files(directory).commit(start.project, null, SetPhotoLayerOpacity("l1", 100, 50))
        }
        assertThrows(ProjectChangedException::class.java) {
            files(directory).commit(added.project, 0, SetPhotoLayerOpacity("l1", 100, 50))
        }
        // The right base with a stale value is refused by the document itself.
        assertThrows(IllegalArgumentException::class.java) {
            files(directory).commit(added.project, 1, SetPhotoLayerOpacity("l1", 80, 50))
        }
        assertTrue(before.contentEquals(journal.readBytes()))
        assertEquals(added, files(directory).open().document)
    }

    @Test
    fun layersAreCenteredOnTheEditedBaseWithFloorRounding() {
        assertEquals(10 to 5, centeredLayerPosition(PhotoFrame(40, 30), PhotoFrame(20, 20)))
        assertEquals(10 to 4, centeredLayerPosition(PhotoFrame(41, 29), PhotoFrame(20, 20)))
        assertEquals(-5 to -3, centeredLayerPosition(PhotoFrame(10, 10), PhotoFrame(20, 15)))
        assertEquals(-6 to 0, centeredLayerPosition(PhotoFrame(10, 11), PhotoFrame(21, 11)))
    }

    @Test
    fun providerNamesBecomeSafeLayerNames() {
        assertEquals("sticker.png", layerImageName(" sticker.png "))
        assertEquals("a_b", layerImageName("a\nb"))
        assertEquals("Layer", layerImageName(null))
        assertEquals("Layer", layerImageName("   "))
        assertEquals(200, layerImageName("x".repeat(500)).length)
    }
}
