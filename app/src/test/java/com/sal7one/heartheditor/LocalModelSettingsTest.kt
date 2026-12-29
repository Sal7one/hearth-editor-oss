package com.sal7one.heartheditor

import dev.hearth.core.automation.DecisionBackendInfo
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.DecisionScore
import dev.hearth.core.model.AppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalModelSettingsTest {
    private val d3 = CraftAssistantBackend.D3_EDGE
    private val gemma = CraftAssistantBackend.EMBEDDING_GEMMA
    private val installed = AiModelSetupState(
        preferred = gemma,
        models = mapOf(
            d3 to CraftAssistantModelStatus.PRESENT_UNVERIFIED,
            gemma to CraftAssistantModelStatus.VERIFIED,
        ),
    )

    @Test fun unsupportedOrMissingModelCannotMaskAnInstalledAlternative() {
        assertEquals(gemma, installed.preferredLocalModel { true })
        assertEquals(d3, installed.preferredLocalModel { it != gemma })
        assertEquals(d3, installed.copy(preferred = null).preferredLocalModel { true })
        val missingD3 = installed.copy(preferred = d3, models = installed.models - d3)
        assertEquals(gemma, missingD3.preferredLocalModel { true })
        assertNull(missingD3.preferredLocalModel { it == d3 })
        assertNull(AiModelSetupState().preferredLocalModel { true })
        assertNull(installed.preferredLocalModel { false })
    }

    @Test fun modelCapabilitiesAndIncompatibilityAreDistinctInAllLanguages() {
        AppLanguage.entries.forEach { language ->
            val copy = LocalAssistantCopy(language)
            assertNotEquals(copy.capability(gemma), copy.capability(d3))
            assertTrue(copy.incompatible(gemma).contains(gemma.label))
            assertTrue(copy.incompatible(d3).contains(d3.label))
            assertFalse(copy.experimental.contains("D1"))
        }
    }

    @Test fun settingsSendsTwoSyntheticTextOnlyRequestsToTheChosenRanker() = runBlocking {
        val seen = mutableListOf<DecisionRequest>()
        val results = checkLocalEdits { request ->
            seen += request.validate()
            answer(request, if (request.requestId == "settings.photo") "mono" else "slow")
        }
        assertEquals(listOf("sample-photo", "sample-video"), seen.map { it.projectId })
        assertTrue(seen.all { it.context.values.all { value -> value.toString().toLongOrNull() != null } })
        assertEquals(listOf("mono", "slow"), results.map { it.expected.id })
        assertTrue(results.all { it.matched && it.elapsedMs == 21L && it.device == "host" })
    }

    @Test fun incorrectChoiceAndAbstentionAreBothReportedAsMisses() = runBlocking {
        val results = checkLocalEdits { request ->
            answer(request, if (request.requestId == "settings.photo") "crop" else null)
        }
        assertTrue(results.none { it.matched })
        assertEquals("crop", results.first().selected?.id)
        assertNull(results.last().selected)
    }

    @Test fun mismatchedOrCancelledResultsCannotProduceACheckReport() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { checkLocalEdits { answer(it, "mono").copy(projectId = "another-project") } }
        }
        var calls = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                checkLocalEdits {
                    calls++
                    throw CancellationException("cancelled")
                }
            }
        }
        assertEquals(1, calls)
    }

    private fun answer(request: DecisionRequest, id: String?) = DecisionResult(
        requestId = request.requestId,
        projectId = request.projectId,
        baseRevision = request.baseRevision,
        backend = DecisionBackendInfo("sample", "0".repeat(40), "1".repeat(64), "fake", "host"),
        scoreKind = "probability",
        ranked = listOf(DecisionScore(id ?: "keep_current", 1.0)),
        selectedCandidateId = id,
        elapsedMs = 21,
    )
}
