package dev.hearth.core.ai.models

import dev.hearth.core.automation.D3SystemOneCodec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A one-frame judgment has no information about which version is newer. */
internal object D3PreviewComparison {
    private const val QUESTION = "visible_result"
    private const val MATCH = "match"
    private const val MISS = "miss"
    private const val UNKNOWN = "uncertain"
    private val options = listOf(MATCH, MISS, UNKNOWN)
    private const val ASSESS =
        "Does the image visibly show the requested result? Judge only the appearance in this still image."

    fun request(instruction: String): String {
        require(instruction.isNotBlank() && instruction.length <= 4096) { "Invalid visual review request" }
        val state = buildJsonObject { put("request", instruction) }
        // Preserve a long multilingual instruction even when it cannot fit in D3's 8 KiB state.
        val fits = state.toString().encodeToByteArray().size <= 8192
        return buildJsonObject {
            put("state", if (fits) state else buildJsonObject { put("task", ASSESS) })
            putJsonObject("questions") {
                putJsonObject(QUESTION) {
                    put("type", "choice")
                    put("instructions", if (fits) ASSESS else instruction)
                    putJsonObject("criteria") {
                        put(MATCH, "The requested visual result is clearly present in the image.")
                        put(MISS, "The requested visual result is clearly missing or contradicted.")
                        put(UNKNOWN, "Unclear from one still image, including sound, motion, timing or playback.")
                    }
                }
            }
        }.toString()
    }

    suspend fun compare(
        question: String,
        original: ByteArray,
        edited: ByteArray,
        answer: suspend (String, ByteArray) -> String,
    ): LocalPreviewVerdict {
        suspend fun judge(image: ByteArray): String? {
            currentCoroutineContext().ensureActive()
            val ranked = D3SystemOneCodec.choiceScores(answer(question, image), QUESTION, options)
            // Conservative heuristic, not a calibrated probability of edit quality. A
            // small change between two similar scores must never trigger a revision.
            return ranked.first().takeIf { it.score >= 0.6 }?.candidateId
        }
        val before = judge(original)
        val after = judge(edited)
        return when {
            before == MATCH && after == MISS -> LocalPreviewVerdict.BEFORE
            before == MISS && after == MATCH -> LocalPreviewVerdict.AFTER
            else -> LocalPreviewVerdict.UNCERTAIN
        }
    }
}
