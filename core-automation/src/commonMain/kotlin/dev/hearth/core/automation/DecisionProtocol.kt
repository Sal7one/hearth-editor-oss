package dev.hearth.core.automation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Models rank descriptions; executable commands never cross this boundary. */
@Serializable data class DecisionCandidate(val id: String, val description: String)

@Serializable
data class DecisionRequest(
    val schemaVersion: Int = 1,
    val requestId: String,
    val projectId: String,
    val baseRevision: String,
    val instruction: String,
    val context: JsonObject,
    val candidates: List<DecisionCandidate>,
) {
    fun validate(): DecisionRequest {
        require(schemaVersion == 1 && requestId.length in 1..128 && projectId.length in 1..128)
        require(
            baseRevision.length in 1..128 && instruction.isNotBlank() && instruction.length <= 4096
        )
        require(
            candidates.size in 2..20 && candidates.map { it.id }.distinct().size == candidates.size
        )
        require(candidates.any { it.id == "keep_current" })
        require(context.toString().length <= 2048)
        candidates.forEach {
            require(it.id.matches(Regex("[A-Za-z0-9._:-]{1,128}")))
            require(it.description.isNotBlank() && it.description.encodeToByteArray().size <= 384)
        }
        return this
    }
}

@Serializable
data class DecisionBackendInfo(
    val modelId: String,
    val revision: String,
    val weightsSha256: String,
    val runtime: String,
    val device: String,
)

@Serializable data class DecisionScore(val candidateId: String, val score: Double)

@Serializable
data class DecisionResult(
    val schemaVersion: Int = 1,
    val requestId: String,
    val projectId: String,
    val baseRevision: String,
    val backend: DecisionBackendInfo,
    val scoreKind: String,
    val ranked: List<DecisionScore>,
    val selectedCandidateId: String? = null,
    val abstentionReason: String? = null,
    val elapsedMs: Long,
)

/** Reject foreign/stale results and invented IDs before a UI can offer Apply. */
object DecisionProtocol {
    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    fun encode(request: DecisionRequest): String =
        json.encodeToString(DecisionRequest.serializer(), request.validate())

    /**
     * Detach caller-owned mutable list/JSON backing collections before an asynchronous decision.
     * The backend must retain this exact snapshot through response validation. This is not a lock
     * on the caller's object; a mutation during copying may fail the request and should be retried.
     */
    fun snapshot(request: DecisionRequest): DecisionRequest {
        request.validate()
        return request.copy(
            context = json.parseToJsonElement(request.context.toString()).jsonObject,
            candidates = request.candidates.map { it.copy() },
        ).validate()
    }

    fun read(text: String, request: DecisionRequest): DecisionResult {
        require(text.encodeToByteArray().size <= 65536) { "Decision result is too large" }
        return validate(json.decodeFromString(DecisionResult.serializer(), text), request)
    }

    fun validate(result: DecisionResult, request: DecisionRequest): DecisionResult {
        request.validate()
        require(
            result.schemaVersion == 1 &&
                result.requestId == request.requestId &&
                result.projectId == request.projectId &&
                result.baseRevision == request.baseRevision
        ) {
            "Decision is for a different document revision"
        }
        val ids = request.candidates.map { it.id }.toSet()
        require(
            result.ranked.size in 1..ids.size &&
                result.ranked.map { it.candidateId }.distinct().size == result.ranked.size
        )
        require(result.scoreKind in setOf("probability", "cosine_similarity"))
        val range = if (result.scoreKind == "probability") 0.0..1.0 else -1.0..1.0
        require(
            result.ranked.all { it.candidateId in ids && it.score.isFinite() && it.score in range }
        )
        require(
            result.selectedCandidateId == null ||
                (result.selectedCandidateId in ids &&
                    result.ranked.any { it.candidateId == result.selectedCandidateId })
        )
        require(result.selectedCandidateId != "keep_current") { "Keep current must abstain" }
        require(result.elapsedMs >= 0 && result.abstentionReason.orEmpty().length <= 2048)
        require(
            result.backend.modelId.length in 1..256 &&
                result.backend.runtime.length in 1..256 &&
                result.backend.device.length in 1..256 &&
                result.backend.revision.matches(Regex("[a-f0-9]{40}")) &&
                result.backend.weightsSha256.matches(Regex("[a-f0-9]{64}"))
        )
        return result
    }
}
