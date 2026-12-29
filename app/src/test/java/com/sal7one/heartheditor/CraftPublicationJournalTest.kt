package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftPublicationJournalTest {
    @get:Rule val temporary = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val stagedName = "${UUID.randomUUID()}.png"
    private val exports by lazy {
        File(temporary.root, "craft-projects/$id/exports").apply { check(mkdirs()) }
    }
    private val manifest get() = File(exports, "pending-publication.json")
    private val staged get() = File(exports, stagedName)
    private val writer = CraftPublicationAtomicWriter { file, bytes ->
        val next = File(file.parentFile, file.name + ".new")
        Files.write(next.toPath(), bytes)
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
    private fun journal() = CraftPublicationJournal(exports, writer)
    private fun ready() = CraftPublicationRecord(id, stagedName, "image/png", "edited.png", CraftPublicationPhase.READY)
    private fun makeStage() = staged.writeBytes(byteArrayOf(1, 2, 3))

    @Test
    fun completedRenderSurvivesRecreationAndCopyingIsExplicitlyUncertain() {
        makeStage()
        val journal = journal()
        assertEquals(CraftPublicationRecovery.None, journal.inspect())
        journal.prepare(ready())
        assertEquals(CraftPublicationRecovery.Ready(ready(), staged), journal().inspect())
        val copying = journal.markCopying(ready())
        assertEquals(CraftPublicationPhase.COPYING, copying.phase)
        assertEquals(CraftPublicationRecovery.Copying(copying, staged), journal().inspect())
        assertThrows(IllegalStateException::class.java) { journal.prepare(ready()) }
        journal().clearAfterSuccessfulCopy(copying)
        assertEquals(CraftPublicationRecovery.None, journal().inspect())
        assertArrayEquals(byteArrayOf(1, 2, 3), staged.readBytes())
    }

    @Test
    fun changedOrReplayedRecordsCannotAdvanceOrClearAnotherPublication() {
        makeStage()
        val journal = journal()
        journal.prepare(ready())
        assertThrows(IllegalStateException::class.java) {
            journal.markCopying(ready().copy(displayName = "different.png"))
        }
        assertThrows(IllegalArgumentException::class.java) { journal.clearAfterSuccessfulCopy(ready()) }
        val copying = journal.markCopying(ready())
        assertThrows(IllegalStateException::class.java) { journal.markCopying(ready()) }
        assertThrows(IllegalStateException::class.java) {
            journal.clearAfterSuccessfulCopy(copying.copy(displayName = "different.png"))
        }
        assertEquals(CraftPublicationRecovery.Copying(copying, staged), journal.inspect())
    }

    @Test
    fun explicitCancelAndRetryRequireExactCurrentRecordAndKeepStagedBytes() {
        makeStage()
        val journal = journal()
        journal.prepare(ready())
        assertThrows(IllegalStateException::class.java) {
            journal.cancelReady(ready().copy(displayName = "another.png"))
        }
        val copying = journal.markCopying(ready())
        assertThrows(IllegalStateException::class.java) {
            journal.retryUncertain(copying.copy(displayName = "another.png"))
        }
        val retried = journal.retryUncertain(copying)
        assertEquals(ready(), retried)
        assertEquals(CraftPublicationRecovery.Ready(ready(), staged), journal.inspect())
        journal.cancelReady(retried)
        assertEquals(CraftPublicationRecovery.None, journal.inspect())
        assertArrayEquals(byteArrayOf(1, 2, 3), staged.readBytes())
    }

    @Test
    fun failedAtomicTransitionLeavesTheLastReadyRecordAndStagedBytes() {
        makeStage()
        journal().prepare(ready())
        val bytes = manifest.readBytes()
        val failing = CraftPublicationJournal(exports, CraftPublicationAtomicWriter { _, _ -> error("disk full") })
        assertThrows(IllegalStateException::class.java) { failing.markCopying(ready()) }
        assertArrayEquals(bytes, manifest.readBytes())
        assertEquals(CraftPublicationRecovery.Ready(ready(), staged), journal().inspect())
        assertArrayEquals(byteArrayOf(1, 2, 3), staged.readBytes())
    }

    @Test
    fun interruptedMetadataIsReportedAndNeverRepaired() {
        makeStage()
        journal().prepare(ready())
        val original = manifest.readBytes()
        val interrupted = File(exports, "pending-publication.json.new").apply { writeText("partial") }
        assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
        assertThrows(IllegalStateException::class.java) { journal().markCopying(ready()) }
        assertArrayEquals(original, manifest.readBytes())
        assertEquals("partial", interrupted.readText())
    }

    @Test
    fun invalidUnsupportedAndOversizedMetadataIsPreserved() {
        makeStage()
        journal().prepare(ready())
        val valid = manifest.readText()
        val samples = listOf(
            valid.replace("\"version\":1", "\"version\":2"),
            valid.replace("\"phase\":\"ready\"", "\"phase\":\"future\""),
            valid.dropLast(1) + ",\"future\":true}",
            "{not json}",
            "x".repeat(16 * 1024 + 1),
        )
        samples.forEach { sample ->
            manifest.writeText(sample)
            assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
            assertEquals(sample, manifest.readText())
        }
        val invalidUtf8 = byteArrayOf(0xc3.toByte(), 0x28)
        manifest.writeBytes(invalidUtf8)
        assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
        assertArrayEquals(invalidUtf8, manifest.readBytes())
    }

    @Test
    fun unsafeNamesAndForeignProjectsAreRejectedBeforeWriting() {
        makeStage()
        val journal = journal()
        listOf(
            ready().copy(stagedName = "../$stagedName"),
            ready().copy(stagedName = "other.png"),
            ready().copy(projectId = UUID.randomUUID().toString()),
            ready().copy(mime = "image/png\nother"),
            ready().copy(displayName = "bad\u0000name.png"),
        ).forEach { invalid -> assertThrows(IllegalArgumentException::class.java) { journal.prepare(invalid) } }
        assertFalse(manifest.exists())
        assertArrayEquals(byteArrayOf(1, 2, 3), staged.readBytes())
    }

    @Test
    fun missingEmptyAndSymlinkedStagedFilesNeverBecomePublishable() {
        val journal = journal()
        assertThrows(IllegalStateException::class.java) { journal.prepare(ready()) }
        staged.writeBytes(byteArrayOf())
        assertThrows(IllegalStateException::class.java) { journal.prepare(ready()) }
        staged.delete()
        val outside = temporary.newFile("outside").apply { writeText("preserve") }
        Files.createSymbolicLink(staged.toPath(), outside.toPath())
        assertThrows(IllegalStateException::class.java) { journal.prepare(ready()) }
        assertEquals("preserve", outside.readText())
        assertFalse(manifest.exists())
    }

    @Test
    fun danglingInterruptedOrManifestSymlinksAreIncidents() {
        val missing = File(temporary.root, "missing")
        val interrupted = File(exports, "pending-publication.json.new")
        Files.createSymbolicLink(interrupted.toPath(), missing.toPath())
        assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
        assertTrue(Files.isSymbolicLink(interrupted.toPath()))
        Files.delete(interrupted.toPath())
        Files.createSymbolicLink(manifest.toPath(), missing.toPath())
        assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
        assertTrue(Files.isSymbolicLink(manifest.toPath()))
    }

    @Test
    fun missingStageAfterJournalCreationIsAnIncidentNotSilentSuccess() {
        makeStage()
        journal().prepare(ready())
        val savedManifest = manifest.readBytes()
        staged.delete()
        assertTrue(journal().inspect() is CraftPublicationRecovery.Incident)
        assertArrayEquals(savedManifest, manifest.readBytes())
    }
}
