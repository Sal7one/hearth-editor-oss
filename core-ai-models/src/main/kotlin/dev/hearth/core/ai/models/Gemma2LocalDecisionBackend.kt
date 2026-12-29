package dev.hearth.core.ai.models

import android.graphics.BitmapFactory
import android.os.Build
import dev.hearth.core.automation.DecisionBackendInfo
import dev.hearth.core.automation.DecisionCandidate
import dev.hearth.core.automation.DecisionProtocol
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.DecisionScore
import dev.hearth.core.automation.craftDecisionEditorFacts
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val LITERT_VERSION = "0.19.1"

/**
 * Accelerator policy for EmbeddingGemma 2 (LiteRT-LM).
 * Wire IDs match `LiteRtEmbeddingSession.MODE_*`.
 */
enum class Gemma2BackendMode(
    val wireId: Int,
    val shortLabel: String,
    val detail: String,
) {
    AUTO(
        wireId = LiteRtEmbeddingSession.MODE_AUTO,
        shortLabel = "Auto",
        detail = "Prefer GPU on phones. Use CPU on the Android emulator or if GPU inference fails.",
    ),
    GPU(
        wireId = LiteRtEmbeddingSession.MODE_GPU,
        shortLabel = "LiteRT GPU (FP16)",
        detail = "Prefer FP16 GPU with CPU fallback if the delegate fails",
    ),
    CPU(
        wireId = LiteRtEmbeddingSession.MODE_CPU,
        shortLabel = "LiteRT CPU",
        detail = "CPU inference only with local cosine scoring",
    );

    // The Android emulator can expose WebGPU through software rendering. Its shader
    // compilation alone can outlast interactive requests. Keep explicit GPU available for tests.
    internal fun effectiveMode(hardware: String?, cpuRetry: Boolean = false): Gemma2BackendMode =
        if (cpuRetry || (this == AUTO && hardware == "ranchu")) CPU else this

    companion object {
        fun fromNameOrDefault(raw: String?): Gemma2BackendMode =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

data class Gemma2BenchmarkResult(
    val activeBackend: String,
    val usedGpu: Boolean,
    val fallbackReason: String,
    val neonActive: Boolean,
    val perfThreads: Int,
    val initMs: Double,
    val queryMs: Double,
    val batchCandidatesMs: Double,
    val batchCount: Int,
    val cosineMicros: Double,
    val cachedEntries: Int,
)

/** Same classification prompt for both sides, as specified by the EmbeddingGemma 2 model card. */
internal object Gemma2Ranking {
    private const val QUERY_BYTES = 1024

    fun prompt(text: String) = EmbeddingEditPrompt.classification(text)

    /** Text-to-image retrieval uses only the requested outcome. Neither frame gets a text label. */
    fun previewQuery(instruction: String): String {
        require(instruction.isNotBlank() && instruction.length <= 4096) { "Describe the requested visual change" }
        val query = "task: search result | query: ${instruction.trim()}"
        require(query.encodeToByteArray().size <= QUERY_BYTES) {
            "Shorten the instruction to fit the 1,024-byte local prompt"
        }
        return query
    }

    fun previewVerdict(query: FloatArray, before: FloatArray, after: FloatArray): LocalPreviewVerdict {
        val (first, second) = EmbeddingSimilarity.batchCosine(query, listOf(before, after))
        // Conservative retrieval heuristics. Similarity to a visual request cannot establish
        // the exact settings, timing, audio, or overall quality of an edit.
        return when {
            maxOf(first, second) < 0.15 -> LocalPreviewVerdict.UNCERTAIN
            second - first >= 0.02 -> LocalPreviewVerdict.AFTER
            first - second >= 0.02 -> LocalPreviewVerdict.BEFORE
            else -> LocalPreviewVerdict.UNCERTAIN
        }
    }

    fun query(instruction: String, context: JsonObject): String {
        val text = prompt(instruction)
        require(text.encodeToByteArray().size <= QUERY_BYTES) {
            "Shorten the instruction to fit the 1,024-byte local prompt"
        }
        // Metadata must never crowd out the request. Keep only semantic hints, rather than
        // serializing paths, tick counts, UI state flags and opaque IDs into the embedding.
        val facts = craftDecisionEditorFacts(context)
        val ui = facts["ui"] as? JsonObject
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content
        val hints = buildList<String> {
            facts.text("sheet")?.let(::add)
            facts.text("category")?.let { add("${it.replace('_', ' ')} edit") }
            val photoTarget = when {
                facts.text("hasSelection") == "true" -> "selected photo area"
                facts.text("activeLayerKind") in setOf("Type", "Text") -> "selected text layer"
                facts.text("activeLayerKind") == "Shape" -> "selected shape layer"
                else -> null
            }
            val target = facts.text("target") ?: photoTarget ?: when (ui?.text("selection")) {
                "ONE_PHOTO_LAYER" -> "selected photo layer"
                "ONE_VIDEO_CLIP" -> "selected video clip"
                "ONE_AUDIO_CLIP" -> "selected audio clip"
                else -> null
            }
            (target ?: ui?.text("editor")?.lowercase() ?: facts.text("editor"))?.let(::add)
        }
        if (hints.isEmpty()) return text
        val enriched = text + "\n" + hints.joinToString(", ")
        return enriched.takeIf { it.encodeToByteArray().size <= QUERY_BYTES } ?: text
    }

    data class Result(val ranked: List<DecisionScore>, val abstentionReason: String?) {
        val selected: String? get() = if (abstentionReason == null) ranked.first().candidateId else null
    }

    fun rank(candidates: List<DecisionCandidate>, scores: DoubleArray): Result {
        require(candidates.size >= 2 && scores.size == candidates.size && scores.all { it in -1.0..1.0 }) {
            "Invalid embedding similarity scores"
        }
        val ranked = candidates.mapIndexed { idx, candidate -> DecisionScore(candidate.id, scores[idx]) }
            .sortedByDescending { it.score }
        val winner = ranked.first()
        // Similarity and separation are conservative review gates, not calibrated confidence.
        val reason = when {
            winner.candidateId == "keep_current" -> "Keep current or clarify the request"
            winner.score < 0.25 -> "No close match. Try naming a specific edit."
            winner.score - ranked[1].score < 0.04 -> "Several edits match. Choose one or add more detail."
            else -> null
        }
        return Result(ranked, reason)
    }
}

/** A delegate may initialize successfully but fail when it sees a real image or batch. */
internal suspend fun <T> withGemmaDelegateFallback(
    gpuActive: Boolean,
    run: suspend (cpuRetry: Boolean) -> T,
): T {
    return try {
        run(false)
    } catch (failure: RuntimeException) {
        if (!gpuActive || failure is CancellationException) throw failure
        coroutineContext.ensureActive()
        run(true)
    }
}

/** Resident local text/vision engine. Only app-supplied candidate vectors enter the disk cache. */
class Gemma2LocalDecisionBackend(
    private val modelFile: File,
    private val cacheDirectory: File,
) {
    private class ResidentEngine(
        val key: String,
        val session: LiteRtEmbeddingSession,
        val candidateCache: CandidateEmbeddingCache,
        val fallbackReason: String,
    )

    companion object {
        // Some ARM64 virtual devices advertise SME2 without SME. LiteRT 0.18's
        // XNNPACK delegate then executes RDSVL and terminates the process with SIGILL.
        val runtimeSupported: Boolean by lazy {
            android.os.Build.HARDWARE != "ranchu" || runCatching {
                File("/proc/cpuinfo").useLines { lines ->
                    lines.filter { it.startsWith("Features") }.none { line ->
                        val flags = line.substringAfter(':').trim().split(Regex("\\s+"))
                        incompatibleVirtualCpu(flags)
                    }
                }
            }.getOrDefault(true)
        }

        internal fun incompatibleVirtualCpu(flags: Collection<String>) =
            "sme2" in flags && "sme" !in flags

        // Bound memory across callers even if the application creates separate adapters.
        private val mutex = Mutex()
        private val housekeeping = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile private var verifiedIdentity: String? = null
        @Volatile private var resident: ResidentEngine? = null

        /** Releases the resident LiteRT-LM embedding engine without blocking the caller. */
        fun release() {
            housekeeping.launch { releaseAndWait() }
        }

        suspend fun releaseAndWait() {
            mutex.withLock {
                val current = resident ?: return@withLock
                resident = null
                withContext(NonCancellable + Dispatchers.IO) {
                    current.candidateCache.persistIfDirty()
                    runCatching { current.session.close() }
                }
            }
        }
    }

    /** Pre-loads the resident LiteRT engine + persistent candidate cache ahead of user requests. */
    suspend fun warm(mode: Gemma2BackendMode = Gemma2BackendMode.AUTO) {
        withContext(Dispatchers.Default) {
            mutex.withLock {
                ensureResident(mode).candidateCache.ensureLoaded()
            }
        }
    }

    private suspend fun <T> infer(mode: Gemma2BackendMode, block: suspend (ResidentEngine) -> T): T {
        val engine = ensureResident(mode)
        return withGemmaDelegateFallback(engine.session.isUsingGpu) { cpuRetry ->
            block(if (cpuRetry) ensureResident(mode, cpuRetry = true) else engine)
        }
    }

    /** Runs a deterministic on-device benchmark of LiteRT engine init, query embed, batch embed & NEON cosine. */
    suspend fun benchmark(mode: Gemma2BackendMode = Gemma2BackendMode.AUTO): Gemma2BenchmarkResult =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val initStart = System.nanoTime()
                infer(mode) { res ->
                    val initMs = (System.nanoTime() - initStart) / 1_000_000.0

                    val queryStart = System.nanoTime()
                    val qVec =
                        res.session.embed(
                            Gemma2Ranking.prompt("Make this portrait warm, golden and dramatic"),
                            null,
                        )
                    val queryMs = (System.nanoTime() - queryStart) / 1_000_000.0

                    val benchCandidates =
                        listOf(
                            "Keep the photo unchanged",
                            "Convert to high-contrast black and white",
                            "Add warm cinematic golden highlights",
                            "Crop to a centered 1:1 square",
                            "Remove background and create transparent cutout",
                            "Sharpen fine edges and boost micro-clarity",
                            "Add studio portrait bokeh background blur",
                            "Vectorize into editable SVG paths",
                        ).map(Gemma2Ranking::prompt)
                    coroutineContext.ensureActive()
                    val batchStart = System.nanoTime()
                    val candVecs = res.session.embedBatch(benchCandidates)
                    val batchMs = (System.nanoTime() - batchStart) / 1_000_000.0

                    coroutineContext.ensureActive()
                    require(candVecs.size == benchCandidates.size) { "Incomplete embedding batch" }
                    val cosStart = System.nanoTime()
                    EmbeddingSimilarity.batchCosine(qVec, candVecs, candidatesAreUnit = false)
                    val cosMicros = (System.nanoTime() - cosStart) / 1_000.0

                    Gemma2BenchmarkResult(
                        activeBackend = res.session.activeBackendLabel,
                        usedGpu = res.session.isUsingGpu,
                        fallbackReason = res.fallbackReason,
                        neonActive = HearthEmbeddingNative.isAvailable,
                        perfThreads = HearthEmbeddingNative.perfThreadsOrDefault(),
                        initMs = initMs,
                        queryMs = queryMs,
                        batchCandidatesMs = batchMs,
                        batchCount = benchCandidates.size,
                        cosineMicros = cosMicros,
                        cachedEntries = res.candidateCache.size,
                    )
                }
            }
        }

    /**
     * Compare two private rendered frames with the same user request. Image embeddings are
     * ephemeral. A delegate retry recomputes all three vectors on one backend.
     */
    suspend fun comparePreviews(
        instruction: String,
        before: File,
        after: File,
        mode: Gemma2BackendMode = Gemma2BackendMode.AUTO,
    ): LocalPreviewVerdict = withContext(Dispatchers.Default) {
        val query = Gemma2Ranking.previewQuery(instruction)
        mutex.withLock {
            val first = readImage(before)
            val second = readImage(after)
            coroutineContext.ensureActive()
            if (first.contentEquals(second)) return@withLock LocalPreviewVerdict.UNCERTAIN
            infer(mode) { res ->
                coroutineContext.ensureActive()
                val goal = res.session.embed(query, null)
                coroutineContext.ensureActive()
                val firstVector = res.session.embedImage(first)
                coroutineContext.ensureActive()
                val secondVector = res.session.embedImage(second)
                coroutineContext.ensureActive()
                Gemma2Ranking.previewVerdict(goal, firstVector, secondVector)
            }
        }
    }

    suspend fun decide(
        request: DecisionRequest,
        image: File?,
        mode: Gemma2BackendMode = Gemma2BackendMode.AUTO,
    ): DecisionResult {
        // Detach caller-owned backing collections before work is dispatched to another thread.
        val snapshot = DecisionProtocol.snapshot(request)
        return withContext(Dispatchers.Default) {
            mutex.withLock {
                val context = coroutineContext
                context.ensureActive()
                val query = Gemma2Ranking.query(snapshot.instruction, snapshot.context)
                val descriptions = snapshot.candidates.map { Gemma2Ranking.prompt(it.description) }
                val imageBytes = image?.let { readImage(it) }
                val start = System.nanoTime()
                val (engine, ranking) = infer(mode) { res ->
                    context.ensureActive()
                    val queryVector = res.session.embed(query, imageBytes)
                    context.ensureActive()
                    val vectors = res.candidateCache.resolve(descriptions) { missing ->
                        res.session.embedBatch(missing).also { context.ensureActive() }
                    }
                    val scores = EmbeddingSimilarity.batchCosine(queryVector, vectors, candidatesAreUnit = true)
                    res.session to Gemma2Ranking.rank(snapshot.candidates, scores)
                }
                context.ensureActive()
                val accelerator = when {
                    engine.isUsingGpu -> "gpu-fp16"
                    HearthEmbeddingNative.isAvailable -> "cpu-neon"
                    else -> "cpu"
                }
                val runtimeTag = "litert-lm-$LITERT_VERSION-android-$accelerator"
                DecisionProtocol.validate(
                    DecisionResult(
                        schemaVersion = 1,
                        requestId = snapshot.requestId,
                        projectId = snapshot.projectId,
                        baseRevision = snapshot.baseRevision,
                        backend =
                            DecisionBackendInfo(
                                modelId = EmbeddingGemma2Model.repository,
                                revision = EmbeddingGemma2Model.revision,
                                weightsSha256 = EmbeddingGemma2Model.sha256,
                                runtime = runtimeTag,
                                device =
                                    "${Build.MANUFACTURER} ${Build.MODEL} / API ${Build.VERSION.SDK_INT} (${engine.activeBackendLabel})",
                            ),
                        scoreKind = "cosine_similarity",
                        ranked = ranking.ranked,
                        selectedCandidateId = ranking.selected,
                        abstentionReason = ranking.abstentionReason,
                        elapsedMs = (System.nanoTime() - start) / 1_000_000,
                    ),
                    snapshot,
                )
            }
        }
    }

    private suspend fun ensureResident(mode: Gemma2BackendMode, cpuRetry: Boolean = false): ResidentEngine {
        check(runtimeSupported) { "EmbeddingGemma 2 is incompatible with this emulator's CPU. Use D3 Edge or a physical Android device." }
        val context = coroutineContext
        context.ensureActive()
        require(!Files.isSymbolicLink(modelFile.toPath())) { "Expected a private model file" }
        val identity = "${modelFile.absolutePath}:${modelFile.length()}:${modelFile.lastModified()}"
        if (verifiedIdentity != identity) {
            EmbeddingGemma2Model.verify(modelFile) {
                !context[kotlinx.coroutines.Job]!!.isActive
            }
            verifiedIdentity = identity
        }
        check(cacheDirectory.isDirectory || cacheDirectory.mkdirs()) {
            "Model cache unavailable"
        }

        val key = "$identity|mode=${mode.wireId}"
        val existing = resident
        if (!cpuRetry && existing != null && existing.key == key && existing.session.isInitialized) {
            return existing
        }

        // Release stale EmbeddingGemma session & large peer runtimes before initializing a new engine.
        if (existing != null) {
            resident = null
            existing.candidateCache.persistIfDirty()
            runCatching { existing.session.close() }
        }
        UnlimitedSvgLocalRuntime.release()
        D3EdgeRuntime.release()

        val perfThreads = HearthEmbeddingNative.perfThreadsOrDefault()
        val session =
            LiteRtEmbeddingSession(
                modelFile.absolutePath,
                cacheDirectory.absolutePath,
                mode.effectiveMode(android.os.Build.HARDWARE, cpuRetry).wireId,
                perfThreads,
            )
        try {
            session.initialize()
        } catch (failure: Throwable) {
            runCatching { session.close() }
            throw failure
        }

        val dtypeKey = if (session.isUsingGpu) "gpu-fp16-768" else "cpu-f32-768"
        val cacheId = "${EmbeddingGemma2Model.sha256}:litert-lm-$LITERT_VERSION:$dtypeKey"
        val cacheFile = File(cacheDirectory, "gemma2-candidates-$dtypeKey-v2.bin")
        val cache = CandidateEmbeddingCache(cacheId, capacity = 256, backingFile = cacheFile)
        // Keep the CPU session under the requested mode until release or a user mode change.
        val reason = if (cpuRetry) "GPU embedding failed. Retried on CPU." else session.fallbackReason
        val created = ResidentEngine(key, session, cache, reason)
        resident = created
        return created
    }

    private suspend fun readImage(image: File): ByteArray {
        val context = coroutineContext
        context.ensureActive()
        require(
            image.isFile &&
                !Files.isSymbolicLink(image.toPath()) &&
                image.length() in 1..4L * 1024 * 1024
        ) {
            "Supply one local PNG/JPEG preview up to 4 MiB"
        }
        val bytes =
            image.inputStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 4 * 1024 * 1024) {
                        "Preview changed while reading"
                    }
                    if (count > 0) output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(
            options.outWidth in 1..1024 &&
                options.outHeight in 1..1024 &&
                options.outWidth.toLong() * options.outHeight <= 1024 * 1024 &&
                options.outMimeType in setOf("image/png", "image/jpeg")
        ) {
            "Local vision accepts one PNG/JPEG preview up to 1024 pixels per side"
        }
        return bytes
    }
}
