package com.sal7one.heartheditor

import dev.hearth.craft.CraftEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

internal interface CraftVideoExportPort {
    suspend fun start(): String
    suspend fun cancel(job: Long)
    suspend fun jobs(): String
}

internal sealed interface CraftVideoExportStatus {
    data object Starting : CraftVideoExportStatus
    data class Running(val job: Long, val cancelling: Boolean, val progress: Float? = null) : CraftVideoExportStatus
    /** No proof of termination: retain the engine, project lease and staging file. */
    data class Waiting(val job: Long?, val message: String) : CraftVideoExportStatus
    /** Native confirmed no export worker was started. */
    data class Rejected(val message: String) : CraftVideoExportStatus
    data class Finished(val job: Long, val record: JsonObject) : CraftVideoExportStatus
    data object CancelledBeforeStart : CraftVideoExportStatus
}

/** FilmCraft reports a fraction or work units. Neither proves that the muxer has closed. */
internal fun craftVideoExportProgress(record: JsonObject): Float? {
    fun number(field: String) = (record[field] as? JsonPrimitive)?.takeUnless { it.isString }
    val total = number("total")?.longOrNull
    val done = number("done")?.longOrNull
    val fraction = when {
        total != null && total <= 0 -> return null
        total != null && done != null && done in 0..total -> done.toDouble() / total
        else -> number("progress")?.doubleOrNull?.takeIf { it in 0.0..1.0 } ?: return null
    }
    return fraction.toFloat().coerceAtMost(0.99f)
}

/**
 * Owns the native job independently of the calling Activity/ViewModel. A cancelled Android
 * coroutine must request cancellation here, then wait for [awaitQuiescent] before closing the
 * engine or deleting its staged output. A failed/unknown job lookup is not proof of termination.
 */
internal class CraftVideoExportGuard private constructor(private val port: CraftVideoExportPort) {
    private val cancelRequested = CompletableDeferred<Unit>()
    private val quiescent = CompletableDeferred<Unit>()
    private val mutableStatus = MutableStateFlow<CraftVideoExportStatus>(CraftVideoExportStatus.Starting)
    val status = mutableStatus.asStateFlow()

    fun requestCancel() { cancelRequested.complete(Unit) }
    suspend fun awaitQuiescent() = quiescent.await()

    private suspend fun run() {
        if (cancelRequested.isCompleted) {
            mutableStatus.value = CraftVideoExportStatus.CancelledBeforeStart
            quiescent.complete(Unit)
            return
        }
        val job = try {
            val response = Json.parseToJsonElement(port.start()).jsonObject
            val version = response["version"] as? JsonPrimitive ?: error("Missing export start version")
            require(!version.isString && version.intOrNull == 1) { "Unknown export start version" }
            val state = response["state"] as? JsonPrimitive ?: error("Missing export start state")
            require(state.isString) { "Invalid export start state" }
            when (state.content) {
                "started" -> {
                    val id = response["job"] as? JsonPrimitive ?: error("Missing export job ID")
                    require(!id.isString)
                    id.longOrNull?.takeIf { it > 0 } ?: error("Invalid export job ID")
                }
                "rejected" -> {
                    val message = response["message"] as? JsonPrimitive ?: error("Missing rejection reason")
                    require(message.isString && message.content.isNotBlank())
                    mutableStatus.value = CraftVideoExportStatus.Rejected(message.content)
                    quiescent.complete(Unit)
                    return
                }
                else -> error("Native export start outcome is unknown")
            }
        } catch (failure: Throwable) {
            // A failed call can have started a writer without returning an ID. Do not guess.
            mutableStatus.value = CraftVideoExportStatus.Waiting(null, failure.message ?: "Export start outcome is unknown")
            return
        }
        var cancelSent = false
        var pollDelay = 120L
        while (true) {
            val cancelling = cancelRequested.isCompleted
            if (cancelling && !cancelSent) {
                try { port.cancel(job); cancelSent = true } catch (_: Exception) { /* Retry; keep polling. */ }
            }
            try {
                val parsed = Json.parseToJsonElement(port.jobs())
                val jobs = when (parsed) {
                    is JsonArray -> parsed
                    is JsonObject -> parsed["jobs"] as? JsonArray ?: error("Invalid native job list")
                    else -> error("Invalid native job list")
                }
                val record = jobs.filterIsInstance<JsonObject>().singleOrNull {
                    // Some engine versions use "job" in place of "id". Conflicting aliases,
                    // quoted IDs and duplicate matches cannot establish safe teardown.
                    val ids = listOfNotNull(it["id"], it["job"])
                    if (ids.none { id -> (id as? JsonPrimitive)?.longOrNull == job }) return@singleOrNull false
                    ids.map { value ->
                        val id = value as? JsonPrimitive ?: error("Invalid job ID")
                        require(!id.isString) { "Invalid job ID" }
                        id.longOrNull ?: error("Invalid job ID")
                    }.distinct().single() == job
                } ?: error("The native export job is unavailable")
                val finished = (record["finished"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                    ?: error("Invalid job completion flag")
                if (finished) {
                    // FilmCraft's Job::to_json sets finished only when its final result exists.
                    require(record["result"] is JsonObject) { "Native export result is not final" }
                    mutableStatus.value = CraftVideoExportStatus.Finished(job, record)
                    quiescent.complete(Unit)
                    return
                }
                mutableStatus.value = CraftVideoExportStatus.Running(job, cancelling, craftVideoExportProgress(record))
                pollDelay = 120L
            } catch (failure: Exception) {
                mutableStatus.value = CraftVideoExportStatus.Waiting(job, failure.message ?: "Could not check the export")
                // Keep the lease, but avoid hammering an unavailable native session.
                pollDelay = minOf(pollDelay * 2, 2_000L)
            }
            if (cancelling) delay(pollDelay) else withTimeoutOrNull(pollDelay) { cancelRequested.await() }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun start(port: CraftVideoExportPort): CraftVideoExportGuard = CraftVideoExportGuard(port).also { guard ->
            scope.launch { guard.run() }
        }

        fun start(engine: CraftEngine, target: String, options: String): CraftVideoExportGuard =
            start(object : CraftVideoExportPort {
                // The native implementation forces asynchronous operation before validating.
                override suspend fun start() = engine.startVideoExport(target, options)
                override suspend fun cancel(job: Long) {
                    engine.execute("jobs.cancel", "{\"job\":$job}")
                }
                override suspend fun jobs() = engine.execute("jobs.list", "{}")
            })
    }
}
