package com.sal7one.heartheditor

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Injected in tests. All methods run on the process-owned worker, serially. */
internal interface CraftTraceSink : AutoCloseable {
    fun append(line: String)
    fun flush()
}

private class CraftFileTraceSink(directory: File) : CraftTraceSink {
    private val channel: FileChannel

    init {
        check(!Files.isSymbolicLink(directory.toPath()) &&
            Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            "The project trace directory is unavailable or unsafe"
        }
        val path = File(directory, "interactions.jsonl").toPath()
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            require(!Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                "The existing editing record is unsafe"
            }
            FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                val size = input.size()
                if (size > 0) {
                    val last = ByteBuffer.allocate(1)
                    check(input.read(last, size - 1) == 1 && last.array()[0] == '\n'.code.toByte()) {
                        "The existing editing record has an incomplete final line"
                    }
                }
            }
        }
        channel = FileChannel.open(
            path,
            StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND,
            LinkOption.NOFOLLOW_LINKS,
        )
    }

    override fun append(line: String) {
        val bytes = ByteBuffer.wrap((line + "\n").toByteArray(Charsets.UTF_8))
        // Never delete or rotate a user's history silently. Stop and surface an incident before
        // exceeding the bounded per-project budget; the existing bytes stay available.
        check(CraftTraceStorageLimit.canAppend(channel.size(), bytes.remaining())) {
            "The local editing record has reached its storage limit"
        }
        while (bytes.hasRemaining()) check(channel.write(bytes) > 0) { "Trace write stopped" }
    }

    override fun flush() = channel.force(true)
    override fun close() = channel.close()
}

/**
 * One writer for a project ownership lease. Call [open] only while holding that lease; retire it
 * before releasing the lease. Its process-owned worker outlives the ViewModel. [offer] reports
 * queue saturation synchronously; accepted lines are serialized in order. [flush] is an ordered
 * durability barrier and [retire] closes admission, drains accepted work, syncs and closes.
 * Any worker failure rejects future work and completes retirement exceptionally; the owner must
 * report the failure and must not claim that the accepted trace was persisted.
 */
internal class CraftProjectTraceWriter private constructor(
    capacity: Int,
    private val sinkFactory: () -> CraftTraceSink,
    private val onFailure: (String) -> Unit,
) {
    private sealed interface Entry {
        data class Line(val value: String) : Entry
        data class Barrier(val result: CompletableDeferred<Unit>) : Entry
    }

    private val lock = Any()
    private val queue = Channel<Entry>(capacity)
    private val completion = CompletableDeferred<Unit>()
    private var sealed = false
    private var failure: Throwable? = null

    init {
        require(capacity in 1..4096)
        scope.launch {
            var pendingBarrier: CompletableDeferred<Unit>? = null
            try {
                sinkFactory().use { sink ->
                    for (entry in queue) when (entry) {
                        is Entry.Line -> sink.append(entry.value)
                        is Entry.Barrier -> {
                            pendingBarrier = entry.result
                            sink.flush()
                            entry.result.complete(Unit)
                            pendingBarrier = null
                        }
                    }
                    sink.flush()
                }
                completion.complete(Unit)
            } catch (problem: Throwable) {
                synchronized(lock) {
                    failure = problem
                    sealed = true
                    queue.close(problem)
                }
                pendingBarrier?.completeExceptionally(problem)
                while (true) {
                    val pending = queue.tryReceive().getOrNull() ?: break
                    if (pending is Entry.Barrier) pending.result.completeExceptionally(problem)
                }
                // File-system exception messages can contain paths or other caller-provided text.
                // Only our fixed, non-sensitive diagnostics may enter the persisted incident log.
                val diagnostic = problem.message?.takeIf { it in safeTraceFailureMessages }
                report(if (diagnostic == null) "The local editing record could not be saved: I/O failure"
                    else "The local editing record could not be saved: $diagnostic")
                completion.completeExceptionally(problem)
            }
        }
    }

    fun offer(line: String): Boolean {
        val valid = line.isNotBlank() && line.length <= 65_536 && '\n' !in line && '\r' !in line &&
            line.toByteArray(Charsets.UTF_8).size <= 65_536
        val accepted = synchronized(lock) {
            valid && !sealed && queue.trySend(Entry.Line(line)).isSuccess
        }
        if (!accepted) report(if (!valid) "The editing record is invalid or too large" else "The local editing record could not be queued")
        return accepted
    }

    fun flush(): Deferred<Unit> {
        val result = CompletableDeferred<Unit>()
        val accepted = synchronized(lock) { !sealed && queue.trySend(Entry.Barrier(result)).isSuccess }
        if (!accepted) {
            val problem = synchronized(lock) { failure } ?: IllegalStateException("Trace writer is closed or full")
            result.completeExceptionally(problem)
            report("The local editing record could not be flushed")
        }
        return result
    }

    fun retire(): Deferred<Unit> {
        synchronized(lock) {
            if (!sealed) {
                sealed = true
                queue.close()
            }
        }
        return completion
    }

    private fun report(message: String) { runCatching { onFailure(message) } }

    companion object {
        private val safeTraceFailureMessages = setOf(
            "The project trace directory is unavailable or unsafe",
            "The existing editing record is unsafe",
            "The existing editing record has an incomplete final line",
            "Trace write stopped",
            "The local editing record has reached its storage limit",
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun open(directory: File, onFailure: (String) -> Unit): CraftProjectTraceWriter =
            CraftProjectTraceWriter(256, { CraftFileTraceSink(directory) }, onFailure)

        internal fun withSinkForTest(
            capacity: Int,
            sinkFactory: () -> CraftTraceSink,
            onFailure: (String) -> Unit,
        ) = CraftProjectTraceWriter(capacity, sinkFactory, onFailure)
    }
}
