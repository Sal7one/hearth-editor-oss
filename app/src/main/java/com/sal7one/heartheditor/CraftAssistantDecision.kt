package com.sal7one.heartheditor

import android.content.Context
import dev.hearth.core.ai.models.D3BenchmarkResult
import dev.hearth.core.ai.models.D3EdgeRuntime
import dev.hearth.core.ai.models.EmbeddingGemma2Model
import dev.hearth.core.ai.models.LocalPreviewVerdict
import dev.hearth.core.ai.models.Gemma2BackendMode
import dev.hearth.core.ai.models.Gemma2BenchmarkResult
import dev.hearth.core.ai.models.Gemma2LocalDecisionBackend
import dev.hearth.core.ai.models.UnlimitedSvgComputeMode
import dev.hearth.core.automation.CraftCandidate
import dev.hearth.core.automation.CraftOffer
import dev.hearth.core.automation.DecisionProtocol
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class CraftAssistantBackend(val label: String) {
    EMBEDDING_GEMMA("EmbeddingGemma 2"),
    D3_EDGE("D3 Edge"),
}

internal data class CraftAssistantRanking(
    val result: DecisionResult,
    /** Null means abstain; neither case edits the document. */
    val selected: CraftCandidate?,
)

/**
 * The editor's door to the local decision models. It does not download, preview, apply or
 * publish edits. The caller may supply a private immutable rendered PNG/JPEG; the model
 * adapters enforce the existing 1024-pixel / 4 MiB limits before inference.
 */
internal class CraftAssistantDecision(context: Context) {
    private val appContext = context.applicationContext
    private val credentials = WorkshopProviderCredentials(appContext)
    private val modelFile = File(File(appContext.filesDir, "decision-models"), EmbeddingGemma2Model.fileName)
    private val d3Root = File(appContext.filesDir, "d3-models")
    private val backend = Gemma2LocalDecisionBackend(modelFile, File(appContext.cacheDir, "decision-models"))

    /** Presence/size only; each runtime verifies the pinned hashes before it loads the files. */
    fun modelPresent(selected: CraftAssistantBackend = CraftAssistantBackend.EMBEDDING_GEMMA): Boolean =
        when (selected) {
            CraftAssistantBackend.EMBEDDING_GEMMA -> modelFile.isFile && !Files.isSymbolicLink(modelFile.toPath()) && modelFile.length() == EmbeddingGemma2Model.byteCount
            CraftAssistantBackend.D3_EDGE -> d3PublishedDirectories(d3Root).isNotEmpty()
        }

    fun backendAvailable(selected: CraftAssistantBackend): Boolean =
        when (selected) {
            CraftAssistantBackend.EMBEDDING_GEMMA -> Gemma2LocalDecisionBackend.runtimeSupported
            CraftAssistantBackend.D3_EDGE -> D3EdgeRuntime.available()
        }

    suspend fun rank(offer: CraftOffer, immutablePreview: File? = null,
        selected: CraftAssistantBackend = CraftAssistantBackend.EMBEDDING_GEMMA): CraftAssistantRanking {
        val result = decide(selected, offer.request, immutablePreview)
        return CraftAssistantRanking(result, offer.select(result))
    }

    /** A local model ranks bounded choices. Selecting an ID never executes an edit. */
    suspend fun rankChoices(
        request: DecisionRequest, selected: CraftAssistantBackend = CraftAssistantBackend.EMBEDDING_GEMMA,
        preview: File? = null,
    ): DecisionResult = DecisionProtocol.validate(decide(selected, request.validate(), preview), request)

    /**
     * D3 composes an ordered plan from the offered tools and sets their parameters. The request
     * comes from a `CraftAgentToolbox`; its answer goes back to the same toolbox, which owns the
     * edits. EmbeddingGemma can only rank, so it has no plan.
     */
    suspend fun plan(request: String, immutablePreview: File? = null): String =
        D3EdgeRuntime.plan(
            bundle = d3Bundle(),
            request = request,
            preview = immutablePreview,
            computeMode = credentials.currentD3ComputeMode(),
            cacheDir = appContext.cacheDir,
        )

    suspend fun comparePreviews(
        selected: CraftAssistantBackend, instruction: String, before: File, after: File,
    ): LocalPreviewVerdict = when (selected) {
        CraftAssistantBackend.EMBEDDING_GEMMA -> backend.comparePreviews(
            instruction, before, after, credentials.currentGemma2ComputeMode(),
        )
        CraftAssistantBackend.D3_EDGE -> D3EdgeRuntime.comparePreviews(
            bundle = d3Bundle(), instruction = instruction, before = before, after = after,
            computeMode = credentials.currentD3ComputeMode(), cacheDir = appContext.cacheDir,
        )
    }

    /** Loads the active local decision model ahead of time so the first answer is fast. */
    suspend fun warm(
        selected: CraftAssistantBackend = CraftAssistantBackend.D3_EDGE,
        immutablePreview: File? = null,
    ) {
        when (selected) {
            CraftAssistantBackend.D3_EDGE ->
                D3EdgeRuntime.warm(
                    bundle = d3Bundle(),
                    preview = immutablePreview,
                    computeMode = credentials.currentD3ComputeMode(),
                    cacheDir = appContext.cacheDir,
                )
            CraftAssistantBackend.EMBEDDING_GEMMA ->
                backend.warm(credentials.currentGemma2ComputeMode())
        }
    }

    /** Runs the deterministic 3-pass on-device D3 Edge benchmark on [mode]. */
    suspend fun benchmarkD3(mode: UnlimitedSvgComputeMode = credentials.currentD3ComputeMode()): D3BenchmarkResult {
        check(D3EdgeRuntime.available()) { D3EdgeRuntime.unavailableReason() ?: "D3 Edge inference is unavailable" }
        return D3EdgeRuntime.runBenchmark(
            bundle = d3Bundle(),
            computeMode = mode,
            cacheDir = appContext.cacheDir,
        )
    }

    /** Runs the deterministic on-device EmbeddingGemma 2 benchmark on [mode]. */
    suspend fun benchmarkGemma2(mode: Gemma2BackendMode = credentials.currentGemma2ComputeMode()): Gemma2BenchmarkResult =
        backend.benchmark(mode)

    /** Frees resident local decision models; the next request loads them again. */
    fun release() {
        D3EdgeRuntime.release()
        Gemma2LocalDecisionBackend.release()
    }

    // The runtime hashes the bundle before its first load in this process; a bad bundle fails
    // there with the reason, instead of being skipped silently here.
    private suspend fun d3Bundle(): File = withContext(Dispatchers.IO) {
        d3PublishedDirectories(d3Root).maxByOrNull { it.lastModified() }
            ?: error("Install the D3 model in Settings → AI models")
    }

    suspend fun rankDemo(request: DecisionRequest, selected: CraftAssistantBackend, sheet: File): String? =
        DecisionProtocol.validate(decide(selected, request.validate(), sheet), request).selectedCandidateId

    private suspend fun decide(selected: CraftAssistantBackend, request: DecisionRequest, image: File?): DecisionResult =
        when (selected) {
            CraftAssistantBackend.EMBEDDING_GEMMA ->
                backend.decide(request, image, credentials.currentGemma2ComputeMode())
            CraftAssistantBackend.D3_EDGE -> {
                check(D3EdgeRuntime.available()) { D3EdgeRuntime.unavailableReason() ?: "D3 Edge inference is unavailable" }
                D3EdgeRuntime.decide(
                    bundle = d3Bundle(),
                    request = request,
                    preview = image,
                    computeMode = credentials.currentD3ComputeMode(),
                    cacheDir = appContext.cacheDir,
                )
            }
        }
}
