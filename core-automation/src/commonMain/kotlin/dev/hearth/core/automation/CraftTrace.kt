package dev.hearth.core.automation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Semantic interaction record: UI adapters supply events; this type does not observe the device.
 */
@Serializable
enum class CraftTracePhase {
    OPENED,
    SELECTED,
    DRAFT_CHANGED,
    PREVIEW_RENDERED,
    PREVIEW_FAILED,
    APPLIED,
    CANCELLED,
    FAILED,
    EXPORTED,
    CLOSED,
    PANEL_SUGGESTION,
}

@Serializable
enum class CraftTraceOrigin {
    USER,
    TEMPLATE,
    ASSISTANT,
}

@Serializable
data class CraftTraceEvent(
    val schemaVersion: Int = 1,
    val sessionId: String,
    val sequence: Long,
    val timestampMs: Long,
    val backend: String,
    val engineBuild: String,
    val projectId: String,
    val beforeRevision: String,
    val afterRevision: String? = null,
    val contextToken: String,
    val phase: CraftTracePhase,
    val origin: CraftTraceOrigin,
    /** Actual native command ID when this event corresponds to one. */
    val commandId: String? = null,
    /** Structured event parameters, supplied and privacy-filtered by the caller. */
    val details: JsonObject,
) {
    fun validate(): CraftTraceEvent {
        require(schemaVersion == 1 && sequence >= 0 && timestampMs >= 0)
        require(sessionId.length in 1..128 && projectId.length in 1..128)
        require(backend in setOf("photo", "video") && engineBuild.length in 1..256)
        require(
            beforeRevision.length in 1..128 &&
                (afterRevision == null || afterRevision.length in 1..128)
        )
        require(contextToken.length in 1..512)
        require(commandId == null || commandId.matches(Regex("[A-Za-z0-9._:-]{1,256}")))
        require(details.toString().encodeToByteArray().size <= 65536)
        return this
    }
}

/**
 * Validates strict per-session order; persistence, redaction, retention and consent are adapters.
 */
class CraftTraceSequence(private val sessionId: String) {
    private var next = 0L

    init {
        require(sessionId.length in 1..128)
    }

    fun accept(event: CraftTraceEvent): String {
        event.validate()
        require(event.sessionId == sessionId && event.sequence == next) {
            "Trace is out of order or belongs to another session"
        }
        check(next < Long.MAX_VALUE) { "Trace sequence exhausted" }
        val encoded = Json.encodeToString(CraftTraceEvent.serializer(), event)
        next++
        return encoded
    }
}
