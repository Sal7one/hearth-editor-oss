package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftPendingPickerJournalTest {
    @get:Rule val temporary = TemporaryFolder()
    private val token = UUID.randomUUID().toString()
    private val project = UUID.randomUUID().toString()
    private val manifest get() = File(temporary.root, "pending-picker.json")
    private val writer = CraftPublicationAtomicWriter { file, bytes ->
        val next = File(file.parentFile, file.name + ".new")
        Files.write(next.toPath(), bytes)
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
    private fun journal() = CraftPendingPickerJournal(manifest, writer)
    private fun waiting(kind: CraftPendingPickerKind = CraftPendingPickerKind.OPEN_PHOTO) =
        CraftPendingPickerRecord(
            token, kind, project, CraftPendingPickerPhase.WAITING,
            sessionId = if (kind == CraftPendingPickerKind.ADD_ANY || kind == CraftPendingPickerKind.ADD_PHOTO)
                "00000000-0000-0000-0000-000000000001" else null,
        )
    private val source = "content://example.documents/document/photo%201"

    @Test
    fun selectedUriAndTargetSurviveRecreationAndProcessingIsNeverAutoReplayed() {
        journal().begin(waiting())
        assertEquals(CraftPendingPickerRecovery.Waiting(waiting()), journal().inspect())
        val delivered = (journal().deliver(token, listOf(source)) as CraftPickerDelivery.Accepted).record
        assertEquals(project, delivered.projectId)
        assertEquals(listOf(source), delivered.uris)
        assertEquals(CraftPendingPickerRecovery.Delivered(delivered), journal().inspect())
        val processing = journal().markProcessing(delivered)
        assertEquals(CraftPendingPickerRecovery.Processing(processing), journal().inspect())
        assertEquals(CraftPickerDelivery.Duplicate(processing), journal().deliver(token, listOf(source)))
        journal().finishProcessing(processing)
        assertEquals(CraftPendingPickerRecovery.None, journal().inspect())
    }

    @Test
    fun staleResultsReturnTheirUrisWithoutChangingThePendingRequest() {
        journal().begin(waiting())
        val before = manifest.readBytes()
        val received = listOf(source)
        assertEquals(
            CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, received),
            journal().deliver(UUID.randomUUID().toString(), received),
        )
        assertArrayEquals(before, manifest.readBytes())
        assertEquals(CraftPendingPickerRecovery.Waiting(waiting()), journal().inspect())
    }

    @Test
    fun unsafeUriAndWrongCardinalityAreReportedWithoutDroppingTheCallback() {
        journal().begin(waiting())
        val bad = listOf("file:///tmp/private.png")
        assertEquals(CraftPickerDelivery.Rejected(CraftPickerRejection.UNSAFE, bad), journal().deliver(token, bad))
        val multiple = listOf(source, "content://example.documents/document/other")
        assertEquals(CraftPickerDelivery.Rejected(CraftPickerRejection.UNSAFE, multiple), journal().deliver(token, multiple))
        assertEquals(CraftPendingPickerRecovery.Waiting(waiting()), journal().inspect())
    }

    @Test
    fun addManyAcceptsUpTo64DistinctContentUris() {
        journal().begin(waiting(CraftPendingPickerKind.ADD_ANY))
        val uris = (1..64).map { "content://example.documents/document/$it" }
        val result = journal().deliver(token, uris) as CraftPickerDelivery.Accepted
        assertEquals(uris, result.record.uris)
        assertEquals(project, result.record.projectId)
        assertEquals(waiting(CraftPendingPickerKind.ADD_ANY).sessionId, result.record.sessionId)
    }

    @Test
    fun addingMediaRequiresARealSessionIdentity() {
        val add = waiting(CraftPendingPickerKind.ADD_ANY)
        assertThrows(IllegalArgumentException::class.java) { journal().begin(add.copy(sessionId = null)) }
        assertThrows(IllegalArgumentException::class.java) { journal().begin(add.copy(sessionId = "bad")) }
        assertThrows(IllegalArgumentException::class.java) {
            journal().begin(waiting().copy(sessionId = UUID.randomUUID().toString()))
        }
        assertEquals(CraftPendingPickerRecovery.None, journal().inspect())
    }

    @Test
    fun persistenceFailureReturnsTheUrisAndLeavesRecoveryForTheAdapter() {
        journal().begin(waiting())
        val failing = CraftPendingPickerJournal(manifest, CraftPublicationAtomicWriter { _, _ -> error("disk full") })
        assertEquals(
            CraftPickerDelivery.Rejected(CraftPickerRejection.PERSISTENCE_FAILED, listOf(source)),
            failing.deliver(token, listOf(source)),
        )
        assertEquals(CraftPendingPickerRecovery.Waiting(waiting()), journal().inspect())
    }

    @Test
    fun duplicateCallbacksAreIdempotentButDifferentResultsAreNotConsumed() {
        journal().begin(waiting())
        val first = (journal().deliver(token, listOf(source)) as CraftPickerDelivery.Accepted).record
        assertEquals(CraftPickerDelivery.Duplicate(first), journal().deliver(token, listOf(source)))
        val second = listOf("content://example.documents/document/other")
        assertEquals(CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, second), journal().deliver(token, second))
        assertEquals(CraftPendingPickerRecovery.Delivered(first), journal().inspect())
    }

    @Test
    fun cancellationAndDiscardRequireExactCurrentRecord() {
        journal().begin(waiting())
        assertEquals(CraftPickerDelivery.Cancelled(waiting()), journal().deliver(token, emptyList()))
        assertThrows(IllegalStateException::class.java) {
            journal().cancelWaiting(waiting().copy(projectId = UUID.randomUUID().toString()))
        }
        journal().cancelWaiting(waiting())
        journal().begin(waiting())
        val delivered = (journal().deliver(token, listOf(source)) as CraftPickerDelivery.Accepted).record
        assertThrows(IllegalStateException::class.java) {
            journal().discardDelivered(delivered.copy(uris = listOf("content://example.documents/document/other")))
        }
        journal().discardDelivered(delivered)
        assertEquals(CraftPendingPickerRecovery.None, journal().inspect())
    }

    @Test
    fun unknownMalformedOrInterruptedMetadataIsReportedWithoutRepair() {
        journal().begin(waiting())
        val original = manifest.readText()
        listOf(
            original.replace("\"version\":1", "\"version\":2"),
            original.replace("\"phase\":\"WAITING\"", "\"phase\":\"FUTURE\""),
            "broken",
            "x".repeat(512 * 1024 + 1),
        ).forEach { raw ->
            manifest.writeText(raw)
            assertTrue(journal().inspect() is CraftPendingPickerRecovery.Incident)
            assertEquals(raw, manifest.readText())
        }
        manifest.writeText(original)
        val partial = File(temporary.root, "pending-picker.json.new").apply { writeText("partial") }
        assertTrue(journal().inspect() is CraftPendingPickerRecovery.Incident)
        assertEquals("partial", partial.readText())
        assertEquals(original, manifest.readText())
    }

    @Test
    fun linksToMetadataAreRefusedWithoutModifyingTheirTargets() {
        val outside = temporary.newFile("outside").apply { writeText("keep") }
        Files.createSymbolicLink(manifest.toPath(), outside.toPath())
        assertTrue(journal().inspect() is CraftPendingPickerRecovery.Incident)
        assertThrows(IllegalStateException::class.java) { journal().begin(waiting()) }
        assertEquals("keep", outside.readText())
    }

    @Test
    fun malformedTokenOrTargetCannotCreateARequest() {
        assertThrows(IllegalArgumentException::class.java) { journal().begin(waiting().copy(projectId = "../other")) }
        assertThrows(IllegalArgumentException::class.java) { journal().begin(waiting().copy(token = "bad")) }
        assertFalse(manifest.exists())
        assertEquals(
            CraftPickerDelivery.Rejected(CraftPickerRejection.STALE, listOf(source)),
            journal().deliver("bad", listOf(source)),
        )
    }

    @Test fun overlayAndSoundtrackKeepTheirLaneAndPlayheadAcrossDelivery() {
        for (kind in listOf(CraftPendingPickerKind.ADD_OVERLAY, CraftPendingPickerKind.ADD_SOUNDTRACK)) {
            val request = waiting(CraftPendingPickerKind.ADD_ANY).copy(
                kind = kind, sequenceId = "21", placementTick = 254_016_000_000L)
            journal().begin(request)
            assertEquals(CraftPendingPickerRecovery.Waiting(request), journal().inspect())
            assertTrue(journal().deliver(token, listOf(source, "content://media/other")) is CraftPickerDelivery.Rejected)
            val delivered = journal().deliver(token, listOf(source)) as CraftPickerDelivery.Accepted
            assertEquals(request.copy(phase = CraftPendingPickerPhase.DELIVERED, uris = listOf(source)), delivered.record)
            journal().finishProcessing(journal().markProcessing(delivered.record))
        }
    }
}
