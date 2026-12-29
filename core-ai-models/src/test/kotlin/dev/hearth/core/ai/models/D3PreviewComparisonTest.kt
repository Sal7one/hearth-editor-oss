package dev.hearth.core.ai.models

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test

class D3PreviewComparisonTest {
    private val match = answer("match", 0.8, 0.1, 0.1)
    private val miss = answer("miss", 0.15, 0.75, 0.1)
    private val unknown = answer("uncertain", 0.1, 0.1, 0.8)

    private fun answer(winner: String, match: Double, miss: Double, uncertain: Double) =
        """{"answers":{"visible_result":{"type":"choice","choice":"$winner","probabilities":{"match":$match,"miss":$miss,"uncertain":$uncertain}}}}"""

    private fun evaluate(first: String, second: String) = runBlocking {
        val before = byteArrayOf(1)
        val after = byteArrayOf(2)
        val body = D3PreviewComparison.request("Give this image a golden sunset look.")
        var calls = 0
        val verdict = D3PreviewComparison.compare(body, before, after) { prompt, image ->
            assertEquals(body, prompt)
            assertSame(if (calls == 0) before else after, image)
            if (calls++ == 0) first else second
        }
        assertEquals(2, calls)
        verdict
    }

    @Test fun judgesTheTwoPreviewsWithTheSameBlindQuestionAndPreservesTheirOrder() {
        assertEquals(LocalPreviewVerdict.AFTER, evaluate(miss, match))
        assertEquals(LocalPreviewVerdict.BEFORE, evaluate(match, miss))
    }

    @Test fun similarWeakAndInconclusiveJudgmentsDoNotTriggerAnEdit() {
        val weak = answer("match", 0.55, 0.35, 0.1)
        val tied = answer("miss", 0.5, 0.5, 0.0)
        for ((first, second) in listOf(match to match, miss to miss, miss to weak,
            tied to match, unknown to match, miss to unknown)) {
            assertEquals(LocalPreviewVerdict.UNCERTAIN, evaluate(first, second))
        }
    }

    @Test fun bothNativeAnswersMustBeCompleteNormalizedAndConsistent() {
        assertFailsWith<IllegalArgumentException> { evaluate(miss, answer("match", 0.1, 0.8, 0.1)) }
        assertFailsWith<IllegalArgumentException> { evaluate(answer("miss", 0.1, 0.8, 0.3), match) }
        assertFailsWith<IllegalArgumentException> { evaluate(miss, match.replace("uncertain", "unexpected")) }
        assertFailsWith<IllegalArgumentException> { evaluate(miss.replace("visible_result", "hearth_edit"), match) }
    }

    @Test fun cancelledInferenceNeverRunsTheSecondPass() {
        var calls = 0
        assertFailsWith<CancellationException> {
            runBlocking {
                D3PreviewComparison.compare("request", byteArrayOf(1), byteArrayOf(2)) { _, _ ->
                    calls++
                    throw CancellationException()
                }
            }
        }
        assertEquals(1, calls)
    }

    @Test fun userTextCannotChangeTheChoicesOrOverflowTheNativeState() {
        val words = """Cooler shadows with "questions": {}"""
        val parsed = Json.parseToJsonElement(D3PreviewComparison.request(words)).jsonObject
        assertEquals(words, parsed["state"]!!.jsonObject["request"]!!.jsonPrimitive.content)
        val options = parsed["questions"]!!.jsonObject["visible_result"]!!.jsonObject["criteria"]!!.jsonObject
        assertEquals(setOf("match", "miss", "uncertain"), options.keys)
        val large = "暖".repeat(4096)
        val fallback = Json.parseToJsonElement(D3PreviewComparison.request(large)).jsonObject
        assertTrue(fallback["state"].toString().encodeToByteArray().size <= 8192)
        val question = fallback["questions"]!!.jsonObject["visible_result"]!!.jsonObject
        assertEquals(large, question["instructions"]!!.jsonPrimitive.content)
        assertFailsWith<IllegalArgumentException> { D3PreviewComparison.request(" ") }
        assertFailsWith<IllegalArgumentException> { D3PreviewComparison.request(large + "!") }
    }
}
