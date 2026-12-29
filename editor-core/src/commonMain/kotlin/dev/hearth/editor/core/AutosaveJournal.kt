package dev.hearth.editor.core

/** The valid journal prefix after a checkpoint; decides when the next checkpoint is due. */
data class JournalSize(val bytes: Int, val entries: Int) {
    init { require(bytes >= 0 && entries >= 0) }

    companion object {
        val EMPTY = JournalSize(0, 0)
    }
}

sealed interface AppendResult {
    /** Append all of [record] durably, then present [next] as committed; never before. */
    class Ready(val entry: JournalEntry, val record: ByteArray, val next: ProjectCheckpoint) : AppendResult

    /** The edit was based on [expectedRevision]; nothing was prepared. */
    data class Conflict(val expectedRevision: Long, val currentRevision: Long) : AppendResult

    /** The command is invalid for the document or would not change it; nothing was prepared. */
    data class Rejected(val reason: String) : AppendResult

    /** Write a checkpoint of the current state and start an empty journal, then prepare again. */
    data object CheckpointRequired : AppendResult
}

/** Bytes after the last valid record, left by an interrupted append. Truncate them before appending. */
data class TailDamage(val offset: Int, val length: Int, val reason: String)

sealed interface ReplayResult {
    /**
     * [state] is the committed document. [superseded] entries were already covered by the
     * checkpoint (a crash between checkpoint and truncation); they are not re-applied.
     * [previous] is the state before the last applied entry, or null when none was applied; a
     * platform mirror written after each append can only lag by that one entry.
     */
    data class Recovered(
        val state: ProjectCheckpoint,
        val applied: Int,
        val superseded: Int,
        val valid: JournalSize,
        val discardedTail: TailDamage?,
        val previous: ProjectCheckpoint? = null,
    ) : ReplayResult

    /** Keep the checkpoint, preserve the journal bytes for diagnosis and report a recovery incident. */
    data class Rejected(val reason: String, val offset: Int) : ReplayResult
}

/**
 * Pure checkpoint/journal rules; the platform adapter owns files, durability and scheduling.
 * An append that is not completely and correctly written never becomes a committed edit.
 */
object AutosaveJournal {
    const val MAX_JOURNAL_BYTES: Int = 4 * 1024 * 1024
    const val MAX_ENTRIES: Int = 4096

    fun prepareAppend(
        current: ProjectCheckpoint,
        expectedRevision: Long,
        command: DocumentCommand,
        journal: JournalSize = JournalSize.EMPTY,
    ): AppendResult {
        if (expectedRevision != current.revision) return AppendResult.Conflict(expectedRevision, current.revision)
        return try {
            val next = advance(current, command)
            val entry = JournalEntry(JOURNAL_VERSION, current.project.id, current.revision, next.revision, command)
            val record = JournalRecord.encode(entry)
            if (journal.entries >= MAX_ENTRIES || journal.bytes.toLong() + record.size > MAX_JOURNAL_BYTES) {
                AppendResult.CheckpointRequired
            } else {
                AppendResult.Ready(entry, record, next)
            }
        } catch (error: IllegalArgumentException) {
            AppendResult.Rejected(error.message ?: "Command rejected")
        }
    }

    fun replay(checkpoint: ProjectCheckpoint, journal: ByteArray): ReplayResult {
        if (journal.size > MAX_JOURNAL_BYTES) return ReplayResult.Rejected("Journal exceeds its size limit", 0)
        var state = checkpoint
        var previous: ProjectCheckpoint? = null
        var applied = 0
        var superseded = 0
        var lastEntry: JournalEntry? = null
        var offset = 0
        while (offset < journal.size) {
            val start = offset
            val entry = when (val frame = JournalRecord.read(journal, start)) {
                is JournalRecord.Frame.Damaged ->
                    return if (frame.end == journal.size) {
                        ReplayResult.Recovered(
                            state, applied, superseded, JournalSize(start, applied + superseded),
                            TailDamage(start, journal.size - start, frame.reason), previous,
                        )
                    } else {
                        ReplayResult.Rejected("Damaged record before later data: ${frame.reason}", start)
                    }
                is JournalRecord.Frame.Undecodable -> return ReplayResult.Rejected(frame.reason, start)
                is JournalRecord.Frame.Valid -> frame.entry.also { offset = frame.end }
            }
            when {
                entry.projectId != checkpoint.project.id ->
                    return ReplayResult.Rejected("Journal entry belongs to another project", start)
                lastEntry != null && entry.baseRevision != lastEntry.revision ->
                    return ReplayResult.Rejected("Journal revisions are not contiguous", start)
                applied + superseded >= MAX_ENTRIES ->
                    return ReplayResult.Rejected("Journal has too many entries", start)
                entry.revision <= checkpoint.revision -> superseded++
                entry.baseRevision != state.revision ->
                    return ReplayResult.Rejected("Journal does not continue from the checkpoint", start)
                else -> {
                    val before = state
                    state = try {
                        advance(state, entry.command)
                    } catch (error: IllegalArgumentException) {
                        return ReplayResult.Rejected("Replayed command was rejected: ${error.message}", start)
                    }
                    previous = before
                    applied++
                }
            }
            lastEntry = entry
        }
        return ReplayResult.Recovered(state, applied, superseded, JournalSize(offset, applied + superseded), null, previous)
    }

    private fun advance(current: ProjectCheckpoint, command: DocumentCommand): ProjectCheckpoint {
        require(current.revision < Long.MAX_VALUE) { "Revision limit reached" }
        val next = command.applyTo(current.project)
        require(next != current.project) { "Command does not change the document" }
        val checkpoint = ProjectCheckpoint(current.revision + 1, next)
        // A durable record must always lead to a state that can be checkpointed. In particular,
        // bounded undo snapshots can still exceed the byte limit with long asset metadata.
        ProjectDocumentCodec.encode(checkpoint)
        return checkpoint
    }
}
