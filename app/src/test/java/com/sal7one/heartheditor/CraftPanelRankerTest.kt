package com.sal7one.heartheditor

import dev.hearth.core.automation.DecisionBackendInfo
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.DecisionScore
import dev.hearth.feature.craft.CraftLayer
import dev.hearth.feature.craft.CraftPanel
import dev.hearth.feature.craft.CraftPhotoPanelId
import dev.hearth.feature.craft.CraftPhotoPanelOfferBasis
import dev.hearth.feature.craft.CraftTimelinePanelId
import dev.hearth.feature.craft.CraftTimelinePanelOfferBasis
import dev.hearth.feature.craft.CraftWorkspaceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.*
import org.junit.Test

class CraftPanelRankerTest {
    private val photo = CraftPhotoPanelOfferBasis(
        "photo", "4", CraftPanel.ADJUST, listOf("7"), "7", false, null, null,
        listOf(CraftPhotoPanelId.CROP, CraftPhotoPanelId.TEXT),
    )
    private var selected: CraftAssistantBackend? = CraftAssistantBackend.EMBEDDING_GEMMA
    private val records = mutableListOf<Pair<String, String>>()

    private fun CoroutineScope.photoRanker(
        decide: suspend (DecisionRequest, CraftAssistantBackend) -> DecisionResult,
    ) = CraftPanelRanker<CraftPhotoPanelOfferBasis, CraftPhotoPanelId>(
        this, { selected }, decide,
        { CraftWorkspaceState(layers = listOf(CraftLayer("7", "private", "Text", selected = true))) },
        { "session" }, { photo }, { _, source, outcome -> records.add(source to outcome) },
    )

    @Test fun gemmaUsesSafePhotoContextAndChangingModelsClearsTheOldOrder() = runBlocking {
        val ranker = photoRanker { request, backend ->
            assertEquals(CraftAssistantBackend.EMBEDDING_GEMMA, backend)
            assertEquals(JsonPrimitive("Text"), request.context["activeLayerKind"])
            assertFalse(request.context.toString().contains("private"))
            answer(request, "panel.text")
        }
        ranker.rank(photo)
        yield()
        assertEquals(listOf(CraftPhotoPanelId.TEXT), ranker.ranking.value?.panels)
        assertEquals("gemma2" to "shown", records.last())
        selected = null
        ranker.refreshBackend()
        ranker.rank(photo)
        yield()
        assertNull(ranker.ranking.value)
    }

    @Test fun changingModelsDuringInferenceDiscardsThePreviousAnswer() = runBlocking {
        val pending = CompletableDeferred<Unit>()
        val ranker = photoRanker { request, backend ->
            if (backend == CraftAssistantBackend.EMBEDDING_GEMMA) pending.await()
            answer(request, "panel.crop")
        }
        ranker.rank(photo)
        yield()
        assertTrue(ranker.ranking.value?.pending == true)
        selected = CraftAssistantBackend.D3_EDGE
        pending.complete(Unit)
        yield()
        assertNull(ranker.ranking.value)
        assertEquals("gemma2" to "stale", records.last())
        ranker.rank(photo)
        yield()
        assertEquals("d3" to "shown", records.last())
    }

    @Test fun timelineRankingUsesTheSelectedModelAndRespectsAbstention() = runBlocking {
        val basis = CraftTimelinePanelOfferBasis(
            "film", "1", CraftPanel.TIMELINE, "sequence", "clip", "V1", 11, 55, null, null, 90,
            listOf(CraftTimelinePanelId.TRIM, CraftTimelinePanelId.LOOK),
        )
        val ranker = CraftPanelRanker<CraftTimelinePanelOfferBasis, CraftTimelinePanelId>(
            this, { selected }, { request, backend ->
                assertEquals(selected, backend)
                assertEquals(JsonPrimitive(11L), request.context["selectionStartTicks"])
                assertEquals(JsonPrimitive(55L), request.context["selectionEndExclusiveTicks"])
                answer(request, "panel.trim").copy(selectedCandidateId = null, abstentionReason = "tie")
            },
            { CraftWorkspaceState(photo = false, panel = CraftPanel.TIMELINE) },
            { "session" }, { basis }, { _, source, outcome -> records.add(source to outcome) },
        )
        ranker.rank(basis)
        yield()
        assertEquals("gemma2" to "abstained", records.last())
        assertTrue(ranker.ranking.value?.panels?.isEmpty() == true)
    }

    @Test fun panelTraceOnlyAcceptsFixedSourceIds() {
        fun details(source: String) = buildJsonObject {
            put("source", source)
            put("outcome", "shown")
            putJsonArray("panels") { add(JsonPrimitive("panel.text")) }
        }
        for (source in listOf("context", "d3", "gemma2")) {
            assertEquals(details(source), CraftTracePrivacy.panelSuggestion(details(source)))
        }
        val filtered = CraftTracePrivacy.panelSuggestion(details("gemma2/private"))
        assertNull(filtered["source"])
        assertEquals(JsonPrimitive(true), filtered["redacted"])
    }

    private fun answer(request: DecisionRequest, id: String) = DecisionResult(
        requestId = request.requestId, projectId = request.projectId, baseRevision = request.baseRevision,
        backend = DecisionBackendInfo("sample", "0".repeat(40), "1".repeat(64), "fake", "host"),
        scoreKind = "probability", ranked = listOf(DecisionScore(id, 1.0)), selectedCandidateId = id, elapsedMs = 1,
    )
}
