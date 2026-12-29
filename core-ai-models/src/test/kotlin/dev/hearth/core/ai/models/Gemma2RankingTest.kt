package dev.hearth.core.ai.models

import dev.hearth.core.automation.DecisionCandidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class Gemma2RankingTest {
    @Test fun emulatorAutoUsesCpuWithoutChangingExplicitGpuOrPhonePreferences() {
        assertEquals(Gemma2BackendMode.CPU, Gemma2BackendMode.AUTO.effectiveMode("ranchu"))
        assertEquals(Gemma2BackendMode.GPU, Gemma2BackendMode.GPU.effectiveMode("ranchu"))
        assertEquals(Gemma2BackendMode.CPU, Gemma2BackendMode.GPU.effectiveMode("ranchu", cpuRetry = true))
        for (mode in Gemma2BackendMode.entries) {
            assertEquals(mode, mode.effectiveMode("qcom"))
            assertEquals(Gemma2BackendMode.CPU, mode.effectiveMode("qcom", cpuRetry = true))
        }
    }


    @Test fun explicitPlaybackRatesGetTheSameHintInTheQuestionAndTheMenu() {
        assertEquals(50, EmbeddingEditPrompt.speedPercent("Play it at half speed"))
        assertEquals(50, EmbeddingEditPrompt.speedPercent("50% speed · selected clip. Half speed"))
        assertEquals(200, EmbeddingEditPrompt.speedPercent("2× playback"))
        assertEquals(125, EmbeddingEditPrompt.speedPercent("1.25x speed"))
        assertEquals(25, EmbeddingEditPrompt.speedPercent("A quarter of normal speed"))
        assertEquals(400, EmbeddingEditPrompt.speedPercent("400% speed"))
        for (other in listOf("2x zoom", "Crop the left half", "Not half speed", "Double speed ramp",
            "Half speed then double speed", "12x speed", "0.25x zoom", "1500% speed")) {
            assertEquals(0, EmbeddingEditPrompt.speedPercent(other), other)
        }
    }

    private val choices = listOf(
        DecisionCandidate("keep_current", "Leave the clip alone"),
        DecisionCandidate("fade", "Fade the audio out"),
        DecisionCandidate("boost", "Make the sound louder"),
    )

    @Test fun symmetricPromptsRetainTheInstructionAndOnlyMeaningfulEditorFacts() {
        val context = buildJsonObject {
            put("ui", buildJsonObject {
                put("editor", "VIDEO")
                put("selection", "ONE_AUDIO_CLIP")
                put("panel", "AUDIO")
                put("positionTicks", 123456789)
                put("path", "/private/audio")
            })
            put("category", "unknown")
            put("name", "x".repeat(1300))
        }
        assertEquals("task: classification | query: Fade the audio out", Gemma2Ranking.prompt(" Fade the audio out "))
        assertEquals(
            "task: classification | query: خفّض الصوت\nselected audio clip",
            Gemma2Ranking.query("خفّض الصوت", context),
        )
        assertEquals(
            Gemma2Ranking.prompt("Slow down") + "\nspeed edit, FilmCraft",
            Gemma2Ranking.query("Slow down", buildJsonObject {
                put("editor", "FilmCraft")
                put("category", "speed")
                put("clips", 14)
            }),
        )
    }

    @Test fun selectionTakesPriorityOverLayerTypeAndLayerNamesStayPrivate() {
        fun query(selection: Boolean) = Gemma2Ranking.query("Make it pop", buildJsonObject {
            put("editor", "photo")
            put("activeLayerKind", "Text")
            put("layerName", "private headline")
            put("hasSelection", selection)
        })
        val prefix = Gemma2Ranking.prompt("Make it pop")
        assertEquals("$prefix\nselected text layer", query(false))
        assertEquals("$prefix\nselected photo area", query(true))
    }

    @Test fun optionalContextYieldsToTheUtf8BudgetWithoutTruncatingTheRequest() {
        val instruction = "🎞".repeat(248)
        val context = buildJsonObject { put("editor", "PHOTO") }
        assertEquals(Gemma2Ranking.prompt(instruction), Gemma2Ranking.query(instruction, context))
        assertFailsWith<IllegalArgumentException> { Gemma2Ranking.query(instruction + "🎞", context) }
    }

    @Test fun previewSearchContainsOnlyTheGoalAndUsesTheSameByteLimit() {
        val request = "اجعل الصورة بالأبيض والأسود"
        assertEquals("task: search result | query: $request", Gemma2Ranking.previewQuery(" $request "))
        assertFailsWith<IllegalArgumentException> { Gemma2Ranking.previewQuery(" ") }
        assertFailsWith<IllegalArgumentException> { Gemma2Ranking.previewQuery("🎞".repeat(256)) }
    }

    private fun vector(x: Float, y: Float) = FloatArray(EmbeddingSimilarity.DIMENSION).apply {
        this[0] = x
        this[1] = y
    }

    @Test fun previewPreferenceFollowsTheImageWhenOrderReverses() {
        val goal = vector(1f, 0f)
        val closer = vector(4f, 3f)
        val distant = vector(0f, 20f)
        assertEquals(LocalPreviewVerdict.AFTER, Gemma2Ranking.previewVerdict(goal, distant, closer))
        assertEquals(LocalPreviewVerdict.BEFORE, Gemma2Ranking.previewVerdict(goal, closer, distant))
    }

    @Test fun identicalNearTieAndUnrelatedPreviewsCannotTriggerAPreference() {
        val goal = vector(1f, 0f)
        val uncertain = LocalPreviewVerdict.UNCERTAIN
        assertEquals(uncertain, Gemma2Ranking.previewVerdict(goal, goal, goal.copyOf()))
        assertEquals(uncertain, Gemma2Ranking.previewVerdict(goal, vector(0.99f, 0.1f), goal))
        assertEquals(uncertain, Gemma2Ranking.previewVerdict(goal, vector(0f, 1f), vector(0.1f, 1f)))
        assertFailsWith<IllegalArgumentException> {
            Gemma2Ranking.previewVerdict(goal, vector(Float.NaN, 1f), goal)
        }
    }

    @Test fun sortedCosineScoresOnlySelectAClearOfferedEdit() {
        val result = Gemma2Ranking.rank(choices, doubleArrayOf(-0.8, 0.55, 0.85))
        assertEquals(listOf("boost", "fade", "keep_current"), result.ranked.map { it.candidateId })
        assertEquals("boost", result.selected)
        assertNull(result.abstentionReason)
        for (scores in listOf(
            doubleArrayOf(0.9, 0.55, 0.05),
            doubleArrayOf(0.1, 0.24, 0.0),
            doubleArrayOf(0.1, 0.65, 0.63),
            doubleArrayOf(0.1, 0.65, 0.65),
        )) {
            val abstention = Gemma2Ranking.rank(choices, scores)
            assertNull(abstention.selected)
            assertNotNull(abstention.abstentionReason)
            assertEquals(choices.size, abstention.ranked.size)
        }
    }

    @Test fun malformedScoresCannotBecomeASelection() {
        for (scores in listOf(
            doubleArrayOf(0.0, 0.8),
            doubleArrayOf(0.0, 0.8, Double.NaN),
            doubleArrayOf(0.0, 1.2, 0.1),
        )) {
            assertFailsWith<IllegalArgumentException> { Gemma2Ranking.rank(choices, scores) }
        }
    }

    @Test fun gpuEmbeddingFailureRetriesOnceWithCpu() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        val actual = withGemmaDelegateFallback(gpuActive = true) { retry ->
            attempts += retry
            if (!retry) error("Delegate rejected the preview")
            "result"
        }
        assertEquals("result", actual)
        assertEquals(listOf(false, true), attempts)
    }

    @Test fun cpuFailuresAndCancelledWorkDoNotTriggerAnotherInference() {
        for (gpu in listOf(true, false)) {
            var attempts = 0
            assertFailsWith<CancellationException> {
                runBlocking { withGemmaDelegateFallback(gpu) { attempts++; throw CancellationException() } }
            }
            assertEquals(1, attempts)
            attempts = 0
            assertFailsWith<IllegalStateException> {
                runBlocking { withGemmaDelegateFallback(gpu) { attempts++; error("Unavailable") } }
            }
            assertEquals(if (gpu) 2 else 1, attempts)
        }
    }
}
