package dev.hearth.core.automation

import kotlin.math.abs
import kotlinx.serialization.json.*

/**
 * Typed adapter for the D3/System One choice contract. This is not an inference runtime.
 * Only caller-created candidate descriptions cross the model boundary; edits remain in CraftOffer.
 * The runtime passes a bounded private preview separately when the user enables it.
 */
object D3SystemOneCodec {
    private const val QUESTION = "hearth_edit"

    private const val MAX_STATE_BYTES = 8192 // Session::answer / bounded_state
    private const val CHOICE_EPSILON = 1e-9
    private const val CHOOSE =
        "Choose the option that best matches the request. Keep the current choice if nothing fits."

    fun request(decision: DecisionRequest): JsonObject {
        decision.validate()
        val facts = craftDecisionEditorFacts(decision.context)
        // Use the same request/choice roles as Session::plan and the native benchmark.
        // A legal 4096-character instruction can exceed the 8 KiB state limit in UTF-8.
        // In that case retain the full question in the original instructions field.
        val state = buildJsonObject {
            put("request", decision.instruction)
            facts.forEach { (key, value) -> put(key, value) }
        }
        val fits = state.toString().encodeToByteArray().size <= MAX_STATE_BYTES
        return buildJsonObject {
            put("state", if (fits) state else facts)
            put("questions", buildJsonObject {
                put(QUESTION, buildJsonObject {
                    put("type", "choice")
                    put("instructions", if (fits) CHOOSE else decision.instruction)
                    put("criteria", buildJsonObject {
                        decision.candidates.forEach { put(it.id, it.description) }
                    })
                })
            })
        }
    }

    /**
     * Validate a complete probability vector against the original options. System One does not
     * echo our request identity; the runtime must associate this response with its exact call and
     * discard stale/cancelled generations. A winner is only a suggestion: the caller must still
     * require explicit selection, preview and Apply.
     */
    fun response(
        raw: String,
        request: DecisionRequest,
        backend: DecisionBackendInfo,
        elapsedMs: Long,
    ): DecisionResult {
        request.validate()
        val ranked = choiceScores(raw, QUESTION, request.candidates.map { it.id })
        val selected = ranked.first()
        // A tie is resolved by option order in native code. Keep manual choices visible
        // but do not preselect an arbitrary edit (including a tie with keep_current).
        val abstention = when {
            selected.score <= ranked[1].score + CHOICE_EPSILON -> "No clear match. Choose an option or refine the request."
            selected.candidateId == "keep_current" -> "Keep the current project unchanged"
            else -> null
        }
        val result = DecisionResult(
            requestId = request.requestId,
            projectId = request.projectId,
            baseRevision = request.baseRevision,
            backend = backend,
            scoreKind = "probability",
            ranked = ranked,
            selectedCandidateId = selected.candidateId.takeIf { abstention == null },
            abstentionReason = abstention,
            elapsedMs = elapsedMs,
        )
        return DecisionProtocol.validate(result, request)
    }

    /** Verify the complete answer, including the native winner, for both ranking and preview review. */
    fun choiceScores(raw: String, question: String, ids: List<String>): List<DecisionScore> {
        require(ids.size in 2..20 && ids.distinct().size == ids.size)
        require(raw.encodeToByteArray().size <= 65_536) { "Decision response is too large" }
        val root = Json.parseToJsonElement(raw) as? JsonObject ?: error("Invalid decision response")
        val answers = root["answers"] as? JsonObject ?: error("Missing decision answers")
        require(answers.keys == setOf(question)) { "Unexpected decision questions" }
        val answer = answers[question] as? JsonObject ?: error("Invalid decision answer")
        val type = (answer["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        require(type == "choice") { "Unexpected decision type" }
        val choice = (answer["choice"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: error("Missing decision choice")
        val probabilities = answer["probabilities"] as? JsonObject ?: error("Missing probabilities")
        require(probabilities.keys == ids.toSet()) { "Decision options changed" }
        val scores = ids.map { id ->
            val value = (probabilities[id] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?: error("Invalid decision probability")
            require(value.isFinite() && value in 0.0..1.0) { "Invalid decision probability" }
            DecisionScore(id, value)
        }
        require(abs(scores.sumOf { it.score } - 1.0) <= 0.001) { "Decision probabilities do not sum to one" }
        val selected = scores.singleOrNull { it.candidateId == choice } ?: error("Unknown decision choice")
        val runnerUp = scores.filter { it.candidateId != choice }.maxOf { it.score }
        require(selected.score >= runnerUp - CHOICE_EPSILON) { "Choice does not match the probabilities" }
        return scores.sortedByDescending { it.score }
    }
}
