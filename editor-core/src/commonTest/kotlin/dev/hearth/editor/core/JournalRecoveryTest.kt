package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JournalRecoveryTest {
    private val photo = ProjectMigration.fromSchema1(fixturePhoto)
    private val video = ProjectMigration.fromSchema1(fixtureVideo)

    private fun append(state: ProjectCheckpoint, command: DocumentCommand): AppendResult.Ready =
        assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(state, state.revision, command))

    /** Three committed photo commands after [photo]: add a vertical flip, undo it, redo it. */
    private val first = append(photo, DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.FLIP_VERTICAL)))
    private val second = append(first.next, DocumentCommand.UndoPhotoEdit)
    private val third = append(second.next, DocumentCommand.RedoPhotoEdit)

    private fun frame(payload: String): ByteArray {
        val bytes = payload.encodeToByteArray()
        val crc = (Crc32.of(bytes, 0, bytes.size).toLong() and 0xFFFF_FFFFL).toString(16).padStart(8, '0')
        return "$crc ${bytes.size} ".encodeToByteArray() + bytes + 0x0A.toByte()
    }

    private fun recovered(result: ReplayResult) = assertIs<ReplayResult.Recovered>(result)

    @Test fun appendThenReplayReproducesTheCommittedDocument() {
        val journal = first.record + second.record + third.record
        val result = recovered(AutosaveJournal.replay(photo, journal))
        assertEquals(third.next, result.state)
        assertEquals(3L, result.state.revision)
        assertEquals(3, result.applied)
        assertEquals(JournalSize(journal.size, 3), result.valid)
        assertNull(result.discardedTail)
        assertEquals(second.next, result.previous)
        assertEquals(fixturePhoto.photoEdits + PhotoEdit(PhotoEditKind.FLIP_VERTICAL), result.state.project.photoEdits)
        assertEquals(ReplayResult.Recovered(photo, 0, 0, JournalSize.EMPTY, null), AutosaveJournal.replay(photo, ByteArray(0)))
    }

    @Test fun recordFormatAndCommandNamesAreStableJournalData() {
        val text = first.record.decodeToString()
        assertTrue(Regex("[0-9a-f]{8} [1-9][0-9]* \\{.*\\}\n").matches(text), text)
        assertTrue("\"journalVersion\":1,\"projectId\":\"${fixturePhoto.id}\",\"baseRevision\":0,\"revision\":1" in text)
        assertTrue("\"command\":{\"type\":\"photo.add\"" in text)
        assertTrue("{\"type\":\"photo.undo\"}" in second.record.decodeToString())
        assertEquals(0xCBF43926L.toInt(), Crc32.of("123456789".encodeToByteArray(), 0, 9))
    }

    @Test fun videoTrimReplaysWithTheRecordedSourceDuration() {
        val trim = append(video, DocumentCommand.TrimVideo(0, 1_000_000, 3_000_000))
        val result = recovered(AutosaveJournal.replay(video, trim.record))
        assertEquals(VideoTrimPlan(fixtureVideo.assets.single(), 0, 1_000_000), result.state.project.singleVideoTrimPlan())
        assertEquals(1L, result.state.revision)
    }

    @Test fun staleRevisionConflictsWithoutPreparingBytes() {
        assertEquals(AppendResult.Conflict(0, 1), AutosaveJournal.prepareAppend(first.next, 0, DocumentCommand.UndoPhotoEdit))
    }

    @Test fun invalidOrNoOpCommandsAreRefusedBeforeAnyBytesExist() {
        listOf(
            photo to DocumentCommand.TrimVideo(0, 1, 3_000_000),
            video to DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE)),
            video to DocumentCommand.UndoPhotoEdit,
            video to DocumentCommand.TrimVideo(510_000, 1_730_000, 3_000_000),
            video to DocumentCommand.TrimVideo(0, 3_000_001, 3_000_000),
            second.next to DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.CROP, Int.MAX_VALUE - 1, 0, 10, 10)),
            ProjectCheckpoint(0, fixturePhoto.copy(photoEdits = emptyList())) to DocumentCommand.UndoPhotoEdit,
            ProjectCheckpoint(0, fixturePhoto.copy(redoEdits = emptyList())) to DocumentCommand.RedoPhotoEdit,
            ProjectCheckpoint(0, fixtureVideo.copy(tracks = listOf(fixtureVideo.tracks.single().copy(locked = true)))) to
                DocumentCommand.TrimVideo(0, 1_000_000, 3_000_000),
        ).forEach { (state, command) ->
            assertIs<AppendResult.Rejected>(AutosaveJournal.prepareAppend(state, state.revision, command), command.toString())
        }
    }

    @Test fun fullJournalAsksForACheckpointFirst() {
        val command = DocumentCommand.UndoPhotoEdit
        assertEquals(AppendResult.CheckpointRequired,
            AutosaveJournal.prepareAppend(photo, 0, command, JournalSize(AutosaveJournal.MAX_JOURNAL_BYTES - 1, 1)))
        assertEquals(AppendResult.CheckpointRequired,
            AutosaveJournal.prepareAppend(photo, 0, command, JournalSize(0, AutosaveJournal.MAX_ENTRIES)))
    }

    /** Every possible interrupted append of the third record leaves exactly two committed edits. */
    @Test fun interruptedFinalAppendNeverInventsACommittedEdit() {
        val committed = first.record + second.record
        for (written in 0 until third.record.size) {
            val result = recovered(AutosaveJournal.replay(photo, committed + third.record.copyOf(written)))
            assertEquals(second.next, result.state)
            assertEquals(JournalSize(committed.size, 2), result.valid)
            assertEquals(if (written == 0) null else TailDamage(committed.size, written, result.discardedTail!!.reason), result.discardedTail)
        }
        val flipped = third.record.copyOf().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        val damaged = recovered(AutosaveJournal.replay(photo, committed + flipped))
        assertEquals(second.next, damaged.state)
        assertEquals("Record checksum mismatch", damaged.discardedTail?.reason)
    }

    @Test fun damageBeforeALaterRecordRejectsInsteadOfSkipping() {
        val flipped = first.record.copyOf().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        assertEquals(0, assertIs<ReplayResult.Rejected>(AutosaveJournal.replay(photo, flipped + second.record)).offset)
        val garbage = "not a record\n".encodeToByteArray()
        assertEquals(first.record.size,
            assertIs<ReplayResult.Rejected>(AutosaveJournal.replay(photo, first.record + garbage + second.record)).offset)
        assertIs<ReplayResult.Rejected>(AutosaveJournal.replay(photo, first.record + garbage + garbage))
    }

    @Test fun inconsistentButChecksummedRecordsRejectTheReplay() {
        val entry = first.entry
        listOf(
            first.record + third.record,
            second.record + third.record,
            append(video, DocumentCommand.TrimVideo(0, 1_000_000, 3_000_000)).record,
            frame("""{"journalVersion":1,"projectId":"${entry.projectId}","baseRevision":0,"revision":1,"command":{"type":"photo.resize"}}"""),
            frame("""{"journalVersion":2,"projectId":"${entry.projectId}","baseRevision":0,"revision":1,"command":{"type":"photo.undo"}}"""),
            frame("""{"journalVersion":1,"projectId":"${entry.projectId}","baseRevision":0,"revision":2,"command":{"type":"photo.undo"}}"""),
            frame("""{"journalVersion":1,"projectId":"${entry.projectId}","baseRevision":0,"revision":1,"command":{"type":"photo.redo"}}""") +
                frame("""{"journalVersion":1,"projectId":"${entry.projectId}","baseRevision":1,"revision":2,"command":{"type":"photo.redo"}}"""),
            first.record + ByteArray(AutosaveJournal.MAX_JOURNAL_BYTES),
        ).forEach { journal -> assertIs<ReplayResult.Rejected>(AutosaveJournal.replay(photo, journal)) }
    }

    /** A crash after writing a checkpoint but before truncating its journal must not re-apply. */
    @Test fun entriesCoveredByTheCheckpointAreSkippedOnce() {
        val result = recovered(AutosaveJournal.replay(second.next, first.record + second.record + third.record))
        assertEquals(third.next, result.state)
        assertEquals(1, result.applied)
        assertEquals(2, result.superseded)
        assertEquals(second.next, result.previous)
    }
}
