package com.sal7one.heartheditor

import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.DocumentRead
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.TimelineClip
import dev.hearth.editor.core.TimelineTrack
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.singleVideoTrimPlan
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectDocumentFilesTest {
    @get:Rule val folder = TemporaryFolder()

    /** Plain temp-file-and-rename stand-in for Android's AtomicFile. */
    private object PlainFiles : AtomicFiles {
        override fun read(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

        override fun write(file: File, bytes: ByteArray) {
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(bytes)
            check(temporary.renameTo(file))
        }
    }

    private val photo =
        EditorProject(
            id = "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
            title = "red-qa",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red.png")),
        )
    private val rotate = DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90))
    private val gray = DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE))

    private fun directory(project: EditorProject = photo): File =
        folder.newFolder().also { File(it, "project.json").writeText(ProjectCodec.encode(project)) }

    private fun files(directory: File) =
        ProjectDocumentFiles(directory, PlainFiles) { 1_790_000_000_000 }

    private fun legacyOf(directory: File) =
        ProjectCodec.decode(File(directory, "project.json").readText())

    private fun recovery(directory: File): List<String> =
        File(directory, "recovery").list()?.filter { it != "incidents.log" }?.sorted().orEmpty()

    @Test
    fun legacyProjectOpensAtRevisionZeroAndLoadingWritesNothing() {
        val directory = directory()
        val before = File(directory, "project.json").readBytes()
        val opened = files(directory).open()
        assertEquals(StoredDocument(photo, 0), opened.document)
        assertTrue(opened.notices.isEmpty())
        assertArrayEquals(before, File(directory, "project.json").readBytes())
        assertEquals(listOf("project.json"), directory.list()!!.toList())
    }

    @Test
    fun commitsAreJournaledAndProjectJsonStaysTheLatestSchema1Document() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate)
        val second =
            files(directory).commit(first.document.project, 1, DocumentCommand.UndoPhotoEdit)
        val third =
            files(directory).commit(second.document.project, null, DocumentCommand.RedoPhotoEdit)
        assertEquals(3L, third.document.revision)
        assertEquals(photo.addPhotoEdit(rotate.edit), third.document.project)
        // An older build reads project.json with the unchanged schema-1 codec.
        assertEquals(third.document.project, legacyOf(directory))
        assertEquals(third.document, files(directory).open().document)
        val checkpoint =
            ProjectDocumentCodec.read(File(directory, ProjectDocumentFiles.CHECKPOINT).readText())
        assertEquals(0L, (checkpoint as DocumentRead.Opened).checkpoint.revision)
        assertTrue(File(directory, ProjectDocumentFiles.JOURNAL).length() > 0)
    }

    @Test
    fun staleBaseOrRevisionIsRefusedWithoutWriting() {
        val directory = directory()
        files(directory).commit(photo, 0, rotate)
        val journal = File(directory, ProjectDocumentFiles.JOURNAL).readBytes()
        assertThrows(ProjectChangedException::class.java) {
            files(directory).commit(photo, null, gray)
        }
        assertThrows(ProjectChangedException::class.java) {
            files(directory).commit(photo.addPhotoEdit(rotate.edit), 0, gray)
        }
        assertArrayEquals(journal, File(directory, ProjectDocumentFiles.JOURNAL).readBytes())
    }

    @Test
    fun unchangedCommandIsSuccessWithoutJournalOrCheckpoint() {
        val directory = directory()
        val result = files(directory).commit(photo, 0, DocumentCommand.UndoPhotoEdit)
        assertFalse(result.changed)
        assertEquals(StoredDocument(photo, 0), result.document)
        assertEquals(listOf("project.json"), directory.list()!!.toList())
    }

    /**
     * A crash after the journal append but before project.json: the next open finishes the save.
     */
    @Test
    fun tornDualWriteIsCompletedFromTheJournalWithoutRecoveryCopies() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate).document
        files(directory).commit(first.project, 1, gray)
        File(directory, "project.json").writeText(ProjectCodec.encode(first.project))
        val opened = files(directory).open()
        assertEquals(2L, opened.document.revision)
        assertEquals(first.project.addPhotoEdit(gray.edit), legacyOf(directory))
        assertTrue(recovery(directory).isEmpty())
    }

    /** An older build edited project.json after this build's last save: keep both documents. */
    @Test
    fun olderBuildWriteIsAdoptedAndNewerHistoryIsPreserved() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate).document
        val newer = files(directory).commit(first.project, 1, gray).document
        val older = photo.addPhotoEdit(PhotoEdit(PhotoEditKind.FLIP_VERTICAL))
        File(directory, "project.json").writeText(ProjectCodec.encode(older))
        val opened = files(directory).open()
        assertEquals(StoredDocument(older, 3), opened.document)
        assertTrue(opened.notices.single().contains("older Hearth version"))
        assertEquals(older, legacyOf(directory))
        val kept = recovery(directory).single()
        assertTrue(kept.endsWith("newer-history-r2.json"))
        val preserved = ProjectDocumentCodec.read(File(directory, "recovery/$kept").readText())
        assertEquals(
            newer,
            (preserved as DocumentRead.Opened).checkpoint.let {
                StoredDocument(it.project, it.revision)
            },
        )
        // Editing continues from the adopted document; the preserved one is untouched.
        assertEquals(4L, files(directory).commit(older, 3, gray).document.revision)
        assertEquals(listOf(kept), recovery(directory))
    }

    @Test
    fun interruptedAppendIsIgnoredTruncatedAndKept() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate).document
        val journal = File(directory, ProjectDocumentFiles.JOURNAL)
        val valid = journal.length()
        journal.appendBytes("0000abcd 99 {\"journalVersion\":1".encodeToByteArray())
        val opened = files(directory).open()
        assertEquals(first, opened.document)
        assertEquals(valid, journal.length())
        assertTrue(recovery(directory).single().endsWith("interrupted-append"))
        assertEquals(1, opened.notices.size)
    }

    @Test
    fun unreadableProjectJsonIsRebuiltAndItsBytesKept() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate).document
        File(directory, "project.json").writeText("{ not json")
        assertEquals(first, files(directory).open().document)
        assertEquals(first.project, legacyOf(directory))
        assertTrue(recovery(directory).single().endsWith("unreadable-project-json"))
    }

    @Test
    fun damagedHistoryKeepsTheLastSavedDocumentAndPreservesTheJournal() {
        val directory = directory()
        val first = files(directory).commit(photo, 0, rotate).document
        val second = files(directory).commit(first.project, 1, gray).document
        val journal = File(directory, ProjectDocumentFiles.JOURNAL)
        val bytes = journal.readBytes().also { it[20] = (it[20] + 1).toByte() }
        journal.writeBytes(bytes)
        val opened = files(directory).open()
        assertEquals(second.project, opened.document.project)
        assertTrue(opened.document.revision > second.revision)
        assertEquals(second.project, legacyOf(directory))
        assertTrue(recovery(directory).any { it.endsWith("rejected-journal") })
    }

    @Test
    fun newerSchemaCheckpointOpensReadOnlyAndRefusesEdits() {
        val directory = directory()
        files(directory).commit(photo, 0, rotate)
        val checkpoint = File(directory, ProjectDocumentFiles.CHECKPOINT)
        checkpoint.writeText(
            checkpoint.readText().replace("\"schemaVersion\":2", "\"schemaVersion\":3")
        )
        val before =
            directory.walk().filter { it.isFile }.associate { it.path to it.readBytes().toList() }
        val opened = files(directory).open()
        assertFalse(opened.editable)
        assertThrows(IllegalStateException::class.java) {
            files(directory).commit(opened.document.project, null, gray)
        }
        assertEquals(
            before,
            directory.walk().filter { it.isFile }.associate { it.path to it.readBytes().toList() },
        )
    }

    @Test
    fun checkpointRotatesAndReplayStaysConsistent() {
        val directory = directory()
        var current = StoredDocument(photo, 0)
        repeat(ProjectDocumentFiles.CHECKPOINT_EVERY + 3) {
            val command = if (it % 2 == 0) rotate else DocumentCommand.UndoPhotoEdit
            current = files(directory).commit(current.project, current.revision, command).document
        }
        val checkpoint =
            ProjectDocumentCodec.read(File(directory, ProjectDocumentFiles.CHECKPOINT).readText())
        assertEquals(
            ProjectDocumentFiles.CHECKPOINT_EVERY.toLong(),
            (checkpoint as DocumentRead.Opened).checkpoint.revision,
        )
        assertEquals(current, files(directory).open().document)
        assertEquals(current.project, legacyOf(directory))
    }

    @Test
    fun trimSaveGoesThroughTheJournal() {
        val video =
            EditorProject(
                id = "5d1e8a42-93c7-4b0f-a6e2-7c4f1b9d0e36",
                title = "qa-clip",
                kind = ProjectKind.VIDEO,
                assets =
                    listOf(ProjectAsset("source", AssetKind.VIDEO, "assets/original", "clip.mp4")),
                tracks =
                    listOf(
                        TimelineTrack(
                            "v1",
                            TrackKind.VIDEO,
                            listOf(TimelineClip("clip-1", "source", 0, 0, 3_000_000)),
                        )
                    ),
            )
        val directory = directory(video)
        val saved =
            files(directory)
                .commit(video, null, DocumentCommand.TrimVideo(510_000, 1_730_000, 3_000_000))
                .document
        assertEquals(1L, saved.revision)
        val plan = files(directory).open().document.project.singleVideoTrimPlan()
        assertEquals(510_000L to 1_730_000L, plan.inUs to plan.outUs)
        assertEquals(saved.project, legacyOf(directory))
    }

    @Test
    fun wholeDocumentReplaceAdvancesTheCheckpointAfterWritingProjectJson() {
        val directory = directory()
        files(directory).commit(photo, 0, rotate)
        val replacement = photo.copy(title = "Renamed")
        assertTrue(files(directory).replace(replacement).isEmpty())
        assertEquals(StoredDocument(replacement, 2), files(directory).open().document)
        assertEquals(replacement, legacyOf(directory))
    }
}
