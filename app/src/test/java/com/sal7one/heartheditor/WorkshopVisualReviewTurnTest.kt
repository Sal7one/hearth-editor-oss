package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.AppLanguage
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkshopVisualReviewTurnTest {
    private val flash = WorkshopCloudModel(WorkshopProvider.DEEPSEEK, "deepseek-flash", "Flash", true)
    private val original = byteArrayOf(1, 2, 3)
    private val edited = byteArrayOf(4, 5, 6)
    private val response =
        """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"Better contrast."}}]}"""

    @Test fun isolatedComparisonUsesExactlyTwoOrderedImagesAndTheQuestion() = runBlocking {
        var count = 0
        val result = WorkshopVisualReviewTurn.compare(flash, original, edited, "  How is the contrast?  ",
            AppLanguage.AR, false) { payload ->
            count++
            assertEquals(JsonPrimitive("deepseek-flash"), payload["model"])
            assertFalse("tools" in payload)
            val turns = payload.getValue("messages").jsonArray
            assertEquals(2, turns.size)
            val system = turns.first().jsonObject.getValue("content").jsonPrimitive.content
            assertTrue(system.contains("single frames"))
            assertTrue(system.contains("Arabic"))
            val blocks = turns.last().jsonObject.getValue("content").jsonArray
            assertEquals(3, blocks.size)
            assertEquals(JsonPrimitive("How is the contrast?"), blocks[0].jsonObject["text"])
            assertEquals(
                listOf("data:image/png;base64,AQID", "data:image/png;base64,BAUG"),
                blocks.drop(1).map { it.jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content }
            )
            response
        }
        assertEquals("Better contrast.", result)
        assertEquals(1, count)
    }

    @Test fun wrongProviderUnknownModelAndInvalidInputsNeverReachTransport() = runBlocking {
        var sends = 0
        suspend fun rejected(model: WorkshopCloudModel, bytes: ByteArray = original, question: String = "") {
            val failure = runCatching {
                WorkshopVisualReviewTurn.compare(model, bytes, edited, question, AppLanguage.EN, true) {
                    sends++
                    response
                }
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }
        rejected(flash.copy(id = "deepseek-v4-pro"))
        rejected(flash.copy(provider = WorkshopProvider.OPENROUTER))
        rejected(flash, byteArrayOf())
        rejected(flash, ByteArray(3 * 1024 * 1024 + 1))
        rejected(flash, question = "x".repeat(501))
        assertEquals(0, sends)
    }

    @Test fun toolCallsEmptyAndIncompleteRepliesAreRejectedWithoutRetries() = runBlocking {
        val responses = listOf(
            response.replace("stop", "length"),
            response.replace("assistant", "user"),
            response.replace("Better contrast.", " "),
            response.replace("\"content\"", "\"tool_calls\":[{}],\"content\""),
            "invalid",
        )
        var sends = 0
        for (raw in responses) {
            val result = runCatching {
                WorkshopVisualReviewTurn.compare(flash, original, edited, "", AppLanguage.ZH, true) {
                    sends++
                    raw
                }
            }
            assertTrue(result.isFailure)
        }
        assertEquals(responses.size, sends)
    }

    @Test fun lateAnswerAfterCancellationIsDropped() = runBlocking {
        var delivered = false
        val task = launch {
            WorkshopVisualReviewTurn.compare(flash, original, edited, "", AppLanguage.EN, true) {
                currentCoroutineContext().cancel()
                response
            }
            delivered = true
        }
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(delivered)
    }
}
