package com.sal7one.heartheditor

import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectRecoveryFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private object PlainFiles : AtomicFiles {
        override fun read(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

        override fun write(file: File, bytes: ByteArray) {
            val pending = File(file.path + ".pending")
            pending.writeBytes(bytes)
            check(pending.renameTo(file))
        }
    }

    private val original =
        EditorProject(
            id = "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
            title = "recovery-qa",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red.png")),
        )
    private val rotate = DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90))
    private val gray = DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE))

    private fun fixture(): Pair<File, ProjectRecoveryFiles> {
        val directory = temporary.newFolder(original.id)
        File(directory, "assets").mkdir()
        File(directory, "assets/original").writeBytes(byteArrayOf(1, 2, 3))
        File(directory, "project.json").writeText(ProjectCodec.encode(original))
        val documents = ProjectDocumentFiles(directory, PlainFiles) { 1_790_000_000_000 }
        val first = documents.commit(original, 0, rotate).document
        documents.commit(first.project, 1, gray)
        // An older APK changed only the schema-1 mirror. Opening adopts that version and preserves
        // the newer revision-2 document as a reviewable recovery item.
        File(directory, "project.json").writeText(ProjectCodec.encode(original))
        documents.open()
        return directory to ProjectRecoveryFiles(directory, PlainFiles)
    }

    @Test
    fun reviewedOlderVersionRestoresAsNewRevisionAndKeepsBothStates() {
        val (directory, recovery) = fixture()
        val currentMirror = File(directory, "project.json").readBytes()
        val currentCheckpoint = File(directory, ProjectDocumentFiles.CHECKPOINT).readBytes()
        val currentJournal = File(directory, ProjectDocumentFiles.JOURNAL).readBytes()
        val review = recovery.list().single()
        assertEquals(2L, review.savedRevision)
        assertEquals(3L, review.currentRevision)
        assertEquals(2, review.savedEdits)
        assertEquals(0, review.currentEdits)
        val preserved = File(directory, "recovery/${review.fileName}").readBytes()

        val restored = recovery.restore(review)
        assertEquals(4L, restored.revision)
        assertEquals(original.addPhotoEdit(rotate.edit).addPhotoEdit(gray.edit), restored.project)
        assertEquals(
            restored.project,
            ProjectCodec.decode(File(directory, "project.json").readText()),
        )
        assertArrayEquals(preserved, File(directory, "recovery/${review.fileName}").readBytes())
        val snapshot =
            File(directory, "recovery").listFiles()!!.single {
                it.name.startsWith("restore-before-")
            }
        assertArrayEquals(currentMirror, File(snapshot, "project.json").readBytes())
        assertArrayEquals(
            currentCheckpoint,
            File(snapshot, ProjectDocumentFiles.CHECKPOINT).readBytes(),
        )
        assertArrayEquals(currentJournal, File(snapshot, ProjectDocumentFiles.JOURNAL).readBytes())
        assertTrue(File(snapshot, "current-document.json").isFile)
        assertTrue(recovery.list().isEmpty())
    }

    @Test
    fun staleRevisionRefusesWithoutCreatingRestoreSnapshot() {
        val (directory, recovery) = fixture()
        val review = recovery.list().single()
        val documents = ProjectDocumentFiles(directory, PlainFiles)
        val current = documents.open().document
        documents.commit(current.project, current.revision, rotate)
        val mirror = File(directory, "project.json").readBytes()
        assertThrows(ProjectChangedException::class.java) { recovery.restore(review) }
        assertArrayEquals(mirror, File(directory, "project.json").readBytes())
        assertFalse(
            File(directory, "recovery").listFiles()!!.any { it.name.startsWith("restore-before-") }
        )
    }

    @Test
    fun changedCandidateBytesRefuseWithoutWriting() {
        val (directory, recovery) = fixture()
        val review = recovery.list().single()
        val candidate = File(directory, "recovery/${review.fileName}")
        candidate.appendText(" ")
        val mirror = File(directory, "project.json").readBytes()
        assertThrows(ProjectChangedException::class.java) { recovery.restore(review) }
        assertArrayEquals(mirror, File(directory, "project.json").readBytes())
        assertFalse(
            File(directory, "recovery").listFiles()!!.any { it.name.startsWith("restore-before-") }
        )
    }

    @Test
    fun foreignOrMissingSourceDocumentNeverAppearsAsRestorable() {
        val (directory, recovery) = fixture()
        val valid = recovery.list().single()
        val file = File(directory, "recovery/${valid.fileName}")
        File(directory, "recovery/20260927T000000Z-newer-history-r1.json")
            .writeText(file.readText().replace(original.id, "11111111-1111-4111-8111-111111111111"))
        assertEquals(listOf(valid.fileName), recovery.list().map { it.fileName })
        File(directory, "assets/original").delete()
        assertTrue(recovery.list().isEmpty())
    }

    @Test
    fun arbitraryRecoveryNameAndPathTraversalAreRefused() {
        val (_, recovery) = fixture()
        val review = recovery.list().single()
        assertThrows(IllegalArgumentException::class.java) {
            recovery.restore(review.copy(fileName = "../project.json"))
        }
    }

    @Test
    fun failedPixelValidationLeavesTheCurrentProjectUntouched() {
        val (directory, recovery) = fixture()
        val review = recovery.list().single()
        val before = File(directory, "project.json").readBytes()
        assertThrows(IllegalStateException::class.java) {
            recovery.restore(review) { throw IllegalStateException("invalid crop pixels") }
        }
        assertArrayEquals(before, File(directory, "project.json").readBytes())
        assertFalse(
            File(directory, "recovery").listFiles()!!.any { it.name.startsWith("restore-before-") }
        )
    }

    @Test
    fun failureAfterMirrorWriteReportsIndeterminateCommitAndKeepsCurrentBytes() {
        val (directory, recovery) = fixture()
        val review = recovery.list().single()
        val before = File(directory, "project.json").readBytes()
        val failingFiles =
            object : AtomicFiles {
                override fun read(file: File): ByteArray? = PlainFiles.read(file)

                override fun write(file: File, bytes: ByteArray) {
                    if (
                        file.parentFile == directory && file.name == ProjectDocumentFiles.CHECKPOINT
                    )
                        throw IllegalStateException("injected checkpoint write failure")
                    PlainFiles.write(file, bytes)
                }
            }
        val error =
            assertThrows(RecoveryCommittedException::class.java) {
                ProjectRecoveryFiles(directory, failingFiles).restore(review)
            }
        assertTrue(error.message!!.contains("could not be verified"))
        val snapshot =
            File(directory, "recovery").listFiles()!!.single {
                it.name.startsWith("restore-before-")
            }
        assertArrayEquals(before, File(snapshot, "project.json").readBytes())
        assertTrue(File(directory, "recovery/${review.fileName}").isFile)
    }
}
