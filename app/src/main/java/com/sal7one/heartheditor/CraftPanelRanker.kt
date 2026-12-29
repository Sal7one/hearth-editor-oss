package com.sal7one.heartheditor

import dev.hearth.core.automation.DecisionCandidate
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.craftDecisionEditorFacts
import dev.hearth.feature.craft.CraftPanelOfferBasis
import dev.hearth.feature.craft.CraftPanelRanking
import dev.hearth.feature.craft.CraftPanelSuggestion
import dev.hearth.feature.craft.CraftPhotoPanelOfferBasis
import dev.hearth.feature.craft.CraftTimelinePanelOfferBasis
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.craft.craftAgentContextJson
import dev.hearth.feature.craft.craftAgentContextSnapshot
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Owns only navigation suggestions. The workspace and engine stay usable during inference. */
internal class CraftPanelRanker<B : CraftPanelOfferBasis<P>, P : CraftPanelSuggestion>(
    private val scope: CoroutineScope,
    private val selectedBackend: () -> CraftAssistantBackend?,
    private val rankChoices: suspend (DecisionRequest, CraftAssistantBackend) -> DecisionResult,
    private val workspace: () -> CraftWorkspaceState?,
    private val sessionId: () -> String?,
    private val capture: (CraftWorkspaceState) -> B?,
    private val record: (B, String, String) -> Unit,
) {
    constructor(
        scope: CoroutineScope,
        decision: CraftAssistantDecision,
        workspace: () -> CraftWorkspaceState?,
        sessionId: () -> String?,
        capture: (CraftWorkspaceState) -> B?,
        record: (B, String, String) -> Unit,
    ) : this(
        scope, { AiModelDownloads.state.value.preferredLocalModel(decision::backendAvailable) },
        { request, backend -> decision.rankChoices(request, backend) },
        workspace, sessionId, capture, record,
    )

    private data class Offer<B>(val basis: B, val session: String, val backend: CraftAssistantBackend?)

    private val CraftAssistantBackend.source: String get() = when (this) {
        CraftAssistantBackend.D3_EDGE -> "d3"
        CraftAssistantBackend.EMBEDDING_GEMMA -> "gemma2"
    }

    private var offer: Offer<B>? = null
    private var active: Job? = null
    private val _ranking = MutableStateFlow<CraftPanelRanking<B, P>?>(null)
    val ranking = _ranking.asStateFlow()

    fun context(basis: B?) {
        val next = sessionId()?.let { session ->
            basis?.takeIf { it == workspace()?.let(capture) }?.let { Offer(it, session, selectedBackend()) }
        }
        if (offer == next) return
        if (_ranking.value?.pending == true) offer?.let { prior ->
            prior.backend?.let { record(prior.basis, it.source, "stale") }
        }
        active?.cancel()
        active = null
        _ranking.value = null
        offer = next
        next?.let { record(it.basis, "context", "shown") }
    }

    /** Invalidate a completed or pending order even when the editor selection has not changed. */
    fun refreshBackend() {
        offer?.let { if (it.backend != selectedBackend()) context(it.basis) }
    }

    fun rank(basis: B) {
        this.context(basis)
        val captured = offer ?: return
        val backend = captured.backend ?: return
        val snapshot = workspace() ?: return
        if (basis != captured.basis || !current(captured) || active?.isActive == true) return
        val request = DecisionRequest(
            requestId = UUID.randomUUID().toString(),
            projectId = basis.projectId,
            baseRevision = basis.revision,
            instruction = "Which available tool fits the current editor selection best?",
            context = craftDecisionEditorFacts(buildJsonObject {
                put("ui", craftAgentContextJson(craftAgentContextSnapshot(snapshot)))
                if (basis is CraftPhotoPanelOfferBasis) {
                    put("editor", "photo")
                    put("layers", snapshot.layers.size)
                    basis.hasSelection?.let { put("hasSelection", it) }
                    snapshot.layers.singleOrNull { it.id == basis.activeLayerId }?.let { layer ->
                        put("activeLayerKind", layer.type)
                        put("hasLayerMask", layer.hasMask)
                    }
                } else if (basis is CraftTimelinePanelOfferBasis) {
                    put("selectionStartTicks", basis.start)
                    put("selectionEndExclusiveTicks", basis.endExclusive)
                }
            }),
            candidates = basis.candidates.map { DecisionCandidate(it.id, it.description) } +
                DecisionCandidate("keep_current", "Keep the existing suggestions when no panel clearly fits."),
        ).validate()
        _ranking.value = CraftPanelRanking(basis = basis, pending = true)
        active = scope.launch {
            var outcome = "unavailable"
            var panels = emptyList<P>()
            try {
                val result = rankChoices(request, backend)
                if (result.selectedCandidateId == null) {
                    outcome = "abstained"
                } else {
                    val byId = basis.candidates.associateBy { it.id }
                    val ranked = result.ranked.sortedByDescending { it.score }.mapNotNull { byId[it.candidateId] }
                    panels = ranked
                    outcome = "shown"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalArgumentException) {
                outcome = "unsupported"
            } catch (_: Exception) {
                // A missing/failed local runtime leaves the contextual list in place.
            } catch (_: OutOfMemoryError) {
                // Model loading can fail on memory-constrained devices.
            }
            if (!current(captured)) {
                if (offer === captured) {
                    record(basis, backend.source, "stale")
                    _ranking.value = null
                }
                return@launch
            }
            _ranking.value = CraftPanelRanking(basis = basis, panels = panels)
            record(basis, backend.source, outcome)
        }
    }

    private fun current(captured: Offer<B>): Boolean =
        offer === captured && sessionId() == captured.session &&
            selectedBackend() == captured.backend && workspace()?.let(capture) == captured.basis
}
