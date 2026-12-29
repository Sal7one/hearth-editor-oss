package com.sal7one.heartheditor

import dev.hearth.feature.compare.ComparisonSession
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal data class ComparisonSaveStatus(
    val requested: Long = 0,
    val completed: Long = 0,
    val error: String? = null,
) {
    val saving
        get() = requested > completed
}

/** One ordered writer. Conflating drag updates cannot let an older write replace a newer one. */
internal class ComparisonPersistence(private val files: ComparisonSessionFiles) {
    val status = MutableStateFlow(ComparisonSaveStatus())
    private val queue = Channel<Pair<Long, ComparisonSession>>(Channel.CONFLATED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            try {
                for ((generation, session) in queue) {
                    val error =
                        runCatching { files.save(session) }
                            .exceptionOrNull()
                            ?.let { it.message ?: it.toString() }
                    status.update { it.copy(completed = generation, error = error) }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    fun submit(session: ComparisonSession) {
        val generation = status.value.requested + 1
        status.update { it.copy(requested = generation, error = null) }
        check(queue.trySend(generation to session).isSuccess) { "Comparison writer is closed" }
    }

    suspend fun flush() {
        val generation = status.value.requested
        val result = status.first { it.completed >= generation }
        check(result.error == null) { result.error.orEmpty() }
    }

    /** Complete queued writes after disposal; do not cancel a file replacement mid-write. */
    fun close() {
        queue.close()
    }
}
