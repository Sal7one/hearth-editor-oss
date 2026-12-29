package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhotoResizeDocumentTest {
    private val resize =
        PhotoEdit(
            PhotoEditKind.RESIZE,
            width = 480,
            height = 600,
            resizePolicy = PhotoResizePolicy(),
        )

    @Test
    fun legacyPhotosStayByteIdenticalWhileResizePersistsItsPolicy() {
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
        val resized = fixturePhoto.addPhotoEdit(resize)
        val mirror = ProjectCodec.encode(resized)
        assertTrue(mirror.contains("\"kind\": \"RESIZE\""))
        assertTrue(mirror.contains("\"resizePolicy\""))
        assertEquals(resized, ProjectCodec.decode(mirror))
        val checkpoint = ProjectCheckpoint(12, resized)
        assertEquals(
            DocumentRead.Opened(checkpoint, null),
            ProjectDocumentCodec.read(ProjectDocumentCodec.encode(checkpoint)),
        )
    }

    @Test
    fun resizeIsAReplayableUndoableCommandAndBundleCapability() {
        val command = DocumentCommand.AddPhotoEdit(resize)
        val base = fixturePhoto.copy(redoEdits = emptyList())
        val resized = command.applyTo(base)
        assertEquals(
            base,
            DocumentCommand.UndoPhotoEdit.applyTo(resized).copy(redoEdits = emptyList()),
        )
        assertEquals(
            resized,
            DocumentCommand.RedoPhotoEdit.applyTo(DocumentCommand.UndoPhotoEdit.applyTo(resized)),
        )
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE in
                ProjectBundleCodec.requiredCapabilities(resized)
        )
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE in
                ProjectBundleCodec.requiredCapabilities(resized.undoPhotoEdit())
        )
    }

    @Test
    fun unsupportedOrUnversionedResizeCannotEnterTheDocument() {
        assertFailsWith<IllegalArgumentException> {
            PhotoEdit(PhotoEditKind.RESIZE, width = 480, height = 600)
        }
        assertFailsWith<IllegalArgumentException> { PhotoResizePolicy(version = 2) }
        assertFailsWith<IllegalArgumentException> { PhotoResizePolicy(filter = 99) }
        assertFailsWith<IllegalArgumentException> {
            PhotoEdit(
                PhotoEditKind.RESIZE,
                width = 4000,
                height = 4000,
                resizePolicy = PhotoResizePolicy(),
            )
        }
        val good = ProjectCodec.encode(fixturePhoto.addPhotoEdit(resize))
        assertFailsWith<IllegalArgumentException> {
            ProjectCodec.decode(good.replace("\"version\": 1", "\"version\": 2"))
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectCodec.decode(good.replace(Regex(",?\\s*\"resizePolicy\": \\{[^}]+}"), ""))
        }
    }
}
