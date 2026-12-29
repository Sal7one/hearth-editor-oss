package com.sal7one.heartheditor

import dev.hearth.editor.core.AppendResult
import dev.hearth.editor.core.AutosaveJournal
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.DocumentRead
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.JournalSize
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ReplayResult
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Whole-file atomic replacement. Android uses AtomicFile, as older builds do for project.json. */
internal interface AtomicFiles {
    /** Null when the file does not exist. */
    fun read(file: File): ByteArray?

    fun write(file: File, bytes: ByteArray)
}

internal data class StoredDocument(val project: EditorProject, val revision: Long)

/** The caller's base document or revision is no longer the committed one; nothing was written. */
internal class ProjectChangedException(message: String) : IllegalStateException(message)

/**
 * One project's files. `project.json` stays the schema-1 document every Hearth build reads; this
 * build also keeps a schema-2 checkpoint plus an append-only journal and reconciles them on open.
 * Anything it cannot reconcile is copied into `recovery/` before it is replaced, never dropped.
 * Callers serialize access; see ProjectStore.
 */
internal class ProjectDocumentFiles(
    directory: File,
    private val files: AtomicFiles,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val legacy = File(directory, "project.json")
    private val checkpoint = File(directory, CHECKPOINT)
    private val journal = File(directory, JOURNAL)
    private val recovery = File(directory, "recovery")

    class Opened(
        val document: StoredDocument,
        val notices: List<String>,
        val editable: Boolean,
        val journaled: Boolean,
        val entries: Int,
    )

    class Commit(val document: StoredDocument, val changed: Boolean, val notices: List<String>)

    fun open(): Opened {
        val notices = mutableListOf<String>()
        val legacyBytes = files.read(legacy)
        val legacyResult = legacyBytes?.let { bytes -> runCatching { decodeLegacy(bytes) } }
        val checkpointBytes = files.read(checkpoint)
        if (checkpointBytes == null) {
            if (journal.isFile && journal.length() > 0) {
                preserve("orphan-journal", journal.readBytes(), "journal without a checkpoint")
                check(journal.delete()) { "Cannot remove an orphaned edit history" }
                notices += "An edit history without its starting point was moved to recovery."
            }
            return Opened(StoredDocument(requireLegacy(legacyResult), 0), notices, true, false, 0)
        }
        val base =
            when (val read = readCheckpoint(checkpointBytes)) {
                is DocumentRead.Opened -> read.checkpoint
                is DocumentRead.Unsupported -> {
                    notices +=
                        "A newer Hearth version saved this project's history, so it is read-only here."
                    return Opened(
                        StoredDocument(requireLegacy(legacyResult), -1),
                        notices,
                        false,
                        true,
                        0,
                    )
                }
                is DocumentRead.Invalid,
                is DocumentRead.MigrationRefused -> {
                    preserve("unreadable-checkpoint", checkpointBytes, read.toString())
                    if (journal.isFile)
                        preserve("unreadable-checkpoint-journal", journal.readBytes(), "")
                    check(checkpoint.delete() && (!journal.exists() || journal.delete())) {
                        "Cannot remove a damaged edit history"
                    }
                    notices +=
                        "This project's edit history was damaged and moved to recovery. The last saved version is open."
                    return Opened(
                        StoredDocument(requireLegacy(legacyResult), 0),
                        notices,
                        true,
                        false,
                        0,
                    )
                }
            }
        val history = if (journal.isFile) journal.readBytes() else ByteArray(0)
        var state = base
        var previous: ProjectCheckpoint? = null
        var entries = 0
        var historyRejected = false
        when (val replay = AutosaveJournal.replay(base, history)) {
            is ReplayResult.Recovered -> {
                state = replay.state
                previous = replay.previous
                entries = replay.valid.entries
                replay.discardedTail?.let { tail ->
                    preserve(
                        "interrupted-append",
                        history.copyOfRange(tail.offset, history.size),
                        tail.reason,
                    )
                    truncateJournal(tail.offset.toLong())
                    notices +=
                        "An edit that was interrupted before it finished saving was not applied."
                }
            }
            is ReplayResult.Rejected -> {
                preserve("rejected-journal", history, "${replay.reason} at byte ${replay.offset}")
                truncateJournal(0)
                historyRejected = true
                notices +=
                    "This project's edit history was damaged and moved to recovery. The last saved version is open."
            }
        }
        val mirror = legacyResult?.getOrNull()
        when {
            mirror == state.project -> Unit
            mirror == null -> {
                if (legacyBytes != null)
                    preserve(
                        "unreadable-project-json",
                        legacyBytes,
                        legacyResult?.exceptionOrNull().toString(),
                    )
                writeMirror(state.project)
                notices +=
                    "project.json was missing or unreadable and was rebuilt from the edit history."
            }
            // The journal is written before the mirror, so a crash can leave the mirror one entry
            // behind.
            previous != null && mirror == previous.project -> writeMirror(state.project)
            else -> {
                // project.json changed without this history: an older Hearth build (or another
                // tool) wrote it.
                val label = if (historyRejected) "checkpoint-before-damage" else "newer-history"
                preserve(
                    "$label-r${state.revision}.json",
                    ProjectDocumentCodec.encode(state).encodeToByteArray(),
                    "",
                )
                // A rejected journal may have reached any revision up to its bound; stay above all
                // of them.
                val revision =
                    state.revision + if (historyRejected) AutosaveJournal.MAX_ENTRIES + 1L else 1L
                val adopted = runCatching { ProjectCheckpoint(revision, mirror) }.getOrNull()
                if (!historyRejected) {
                    notices +=
                        "An older Hearth version changed this project. That version is open; this " +
                            "version's newer history (revision ${state.revision}) was kept in recovery."
                }
                if (adopted == null) {
                    check(checkpoint.delete() && (!journal.exists() || journal.delete())) {
                        "Cannot reset the edit history"
                    }
                    return Opened(StoredDocument(mirror, 0), notices, true, false, 0)
                }
                files.write(checkpoint, ProjectDocumentCodec.encode(adopted).encodeToByteArray())
                truncateJournal(0)
                state = adopted
                entries = 0
            }
        }
        return Opened(StoredDocument(state.project, state.revision), notices, true, true, entries)
    }

    /**
     * Applies [command] to the committed document if it still equals [base] (and [expectedRevision]
     * when given). The journal record is durable before project.json is rewritten.
     */
    fun commit(base: EditorProject, expectedRevision: Long?, command: DocumentCommand): Commit {
        val opened = open()
        check(opened.editable) {
            "A newer Hearth version saved this project's history. Edit it in that version."
        }
        val current = opened.document
        if (
            current.project != base ||
                (expectedRevision != null && expectedRevision != current.revision)
        ) {
            throw ProjectChangedException(
                "This project changed after it was shown. Review it again before saving."
            )
        }
        val next = command.applyTo(current.project)
        if (next == current.project) return Commit(current, false, opened.notices)
        val start = runCatching { ProjectCheckpoint(current.revision, current.project) }.getOrNull()
        if (start == null) {
            // Schema-2 rules refuse this older document; keep the pre-journal whole-document save.
            next.validate()
            writeMirror(next)
            return Commit(StoredDocument(next, current.revision), true, opened.notices)
        }
        if (!opened.journaled) {
            files.write(checkpoint, ProjectDocumentCodec.encode(start).encodeToByteArray())
            truncateJournal(0)
        }
        var size =
            JournalSize(
                if (opened.journaled && journal.isFile) journal.length().toInt() else 0,
                opened.entries,
            )
        var prepared = AutosaveJournal.prepareAppend(start, start.revision, command, size)
        if (prepared == AppendResult.CheckpointRequired) {
            files.write(checkpoint, ProjectDocumentCodec.encode(start).encodeToByteArray())
            truncateJournal(0)
            size = JournalSize.EMPTY
            prepared = AutosaveJournal.prepareAppend(start, start.revision, command, size)
        }
        val ready =
            when (prepared) {
                is AppendResult.Ready -> prepared
                is AppendResult.Rejected -> throw IllegalArgumentException(prepared.reason)
                else -> error("Cannot prepare this edit: $prepared")
            }
        FileOutputStream(journal, true).use { out ->
            out.write(ready.record)
            out.fd.sync()
        }
        val notices = opened.notices.toMutableList()
        try {
            writeMirror(ready.next.project)
            if (size.entries + 1 >= CHECKPOINT_EVERY) {
                files.write(checkpoint, ProjectDocumentCodec.encode(ready.next).encodeToByteArray())
                truncateJournal(0)
            }
        } catch (error: Exception) {
            // The edit is committed in the journal; the next open finishes the mirror.
            notices +=
                "The edit was saved, but the copy older versions read could not be updated yet: ${error.message}"
        }
        return Commit(StoredDocument(ready.next.project, ready.next.revision), true, notices)
    }

    /**
     * Whole-document replacement for new projects and tests. A journaled project gets a new
     * checkpoint.
     */
    fun replace(project: EditorProject): List<String> {
        project.validate()
        if (!checkpoint.exists()) {
            writeMirror(project)
            return emptyList()
        }
        val opened = runCatching { open() }.getOrNull()
        val notices = opened?.notices.orEmpty().toMutableList()
        val next =
            opened
                ?.takeIf { it.editable }
                ?.let {
                    runCatching { ProjectCheckpoint(it.document.revision + 1, project) }.getOrNull()
                }
        // project.json first: if the checkpoint write is lost, reconciliation adopts this document.
        writeMirror(project)
        if (next != null) {
            files.write(checkpoint, ProjectDocumentCodec.encode(next).encodeToByteArray())
            truncateJournal(0)
        } else {
            files.read(checkpoint)?.let {
                preserve("replaced-checkpoint", it, "whole-document save")
            }
            if (journal.isFile)
                preserve("replaced-journal", journal.readBytes(), "whole-document save")
            check(checkpoint.delete() && (!journal.exists() || journal.delete())) {
                "Cannot reset the edit history"
            }
            notices += "The previous edit history was moved to recovery."
        }
        return notices
    }

    // Lenient UTF-8, exactly like the reader that predates the journal.
    private fun decodeLegacy(bytes: ByteArray): EditorProject =
        ProjectCodec.decode(bytes.decodeToString())

    private fun requireLegacy(result: Result<EditorProject>?): EditorProject =
        result?.getOrThrow() ?: throw FileNotFoundException("project.json is missing")

    private fun readCheckpoint(bytes: ByteArray): DocumentRead =
        try {
            ProjectDocumentCodec.read(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (error: CharacterCodingException) {
            DocumentRead.Invalid("Checkpoint is not UTF-8")
        }

    private fun writeMirror(project: EditorProject) {
        files.write(legacy, ProjectCodec.encode(project).encodeToByteArray())
    }

    private fun truncateJournal(length: Long) {
        if (!journal.exists()) {
            check(length == 0L) { "Edit history is missing" }
            return
        }
        RandomAccessFile(journal, "rw").use {
            it.setLength(length)
            it.fd.sync()
        }
    }

    private fun preserve(label: String, bytes: ByteArray, reason: String) {
        check(recovery.isDirectory || recovery.mkdirs()) { "Cannot create recovery storage" }
        val stamp =
            SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(Date(now()))
        var target = File(recovery, "$stamp-$label")
        var suffix = 1
        while (target.exists()) target = File(recovery, "$stamp-${suffix++}-$label")
        FileOutputStream(target).use {
            it.write(bytes)
            it.fd.sync()
        }
        FileOutputStream(File(recovery, "incidents.log"), true).use {
            val line =
                "$stamp ${target.name} ${bytes.size} bytes ${reason.replace('\n', ' ').take(500)}\n"
            it.write(line.encodeToByteArray())
            it.fd.sync()
        }
    }

    companion object {
        const val CHECKPOINT = "document.checkpoint.json"
        const val JOURNAL = "document.journal"
        const val CHECKPOINT_EVERY = 32
    }
}
