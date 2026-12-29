package dev.hearth.core.ai.models

import dev.hearth.core.automation.D3SystemOneCodec
import dev.hearth.core.automation.DecisionBackendInfo
import dev.hearth.core.automation.DecisionProtocol
import dev.hearth.core.automation.DecisionRequest
import dev.hearth.core.automation.DecisionResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class D3BenchmarkResult(
    val backend: String,
    val tier: String,
    val gpuDevice: String,
    val visionBackend: String,
    val layersOffloaded: Int,
    val layersTotal: Int,
    val gpuModelMiB: Double,
    val cpuModelMiB: Double,
    val visionEncodeMs: Double,
    val visionPassMs: Double,
    val cachedVisionPassMs: Double,
    val textPassMs: Double,
    val fastSpliceActive: Boolean,
    val totalTokens: Int,
    val tokPerSec: Double,
    val cpuVariant: String,
    val armIsa: String,
    val kleidiai: Boolean,
    val threads: Int,
    val memAvailableMiB: Long,
) {
    val shortBackendLabel: String
        get() =
            when (backend) {
                "VULKAN" -> "Vulkan GPU"
                "OPENCL" -> "Adreno OpenCL"
                else -> "CPU ${cpuVariant.removePrefix("libggml-cpu-").removeSuffix(".so")}"
            }
}

/**
 * The app's one door to D3. It keeps a single model resident between requests on Vulkan 1.4,
 * Adreno OpenCL, or ARM64 Multi-ISA CPU + KleidiAI (with automatic GPU → CPU recovery), caches
 * image embeddings with verified zero-decode splice across multi-pass plans, and runs one request
 * at a time.
 */
object D3EdgeRuntime {
    private const val DEVICE_AND_PARITY_VERIFIED = false
    private const val MAX_REQUEST_BYTES = 65_536 // d3_session.cpp parse_request
    private const val RUNTIME = "llama.cpp efe3626b119ff81033e309c3ba07a770bef2c546 resident session"

    fun available(): Boolean = unavailableReason() == null
    fun experimental(): Boolean = available() && !DEVICE_AND_PARITY_VERIFIED

    /** Why D3 cannot run here, or null when it can. */
    fun unavailableReason(): String? = when {
        !BuildConfig.D3_PROTOTYPE_BUILT -> "This build does not include the D3 runtime."
        !(DEVICE_AND_PARITY_VERIFIED || BuildConfig.D3_EXPERIMENTAL_ENABLED) -> "D3 inference is not enabled in this build."
        !cpuSupported -> "This phone's processor lacks the instructions the D3 runtime needs."
        else -> null
    }

    // Multi-ISA dynamic CPU backends (android_armv8.0_1 through android_armv9.2_2) score and load
    // the fastest safe ARM64 kernel variant at runtime, so any 64-bit arm64-v8a device is supported.
    private val cpuSupported: Boolean by lazy {
        android.os.Build.SUPPORTED_ABIS.orEmpty().any { it.equals("arm64-v8a", ignoreCase = true) }
    }

    private class Resident(val key: String, val session: D3Session)

    // One inference workload at a time. The lock also guards the resident session.
    private val gate = Mutex()
    @Volatile private var resident: Resident? = null
    @Volatile private var cacheDirConfigured: Boolean = false
    @Volatile private var appCacheDir: File? = null
    private val housekeeping = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Arms persistent Adreno OpenCL `.clbin` kernel binary caching in Android's app cache dir. */
    fun configureCacheDir(cacheDir: File) {
        appCacheDir = cacheDir
        if (!available() || cacheDirConfigured) return
        runCatching {
            D3Session.configureCacheDir(cacheDir)
            cacheDirConfigured = true
        }
    }

    fun clearGpuCrashGuard(cacheDir: File) {
        runCatching { File(cacheDir, ".hearth-d3-gpu-inflight").delete() }
    }

    /** Ranks the offered candidates. No fallback: an unavailable runtime or bundle is an error. */
    suspend fun decide(
        bundle: File,
        request: DecisionRequest,
        preview: File? = null,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): DecisionResult {
        prepare(cacheDir)
        val snapshot = DecisionProtocol.snapshot(request)
        val body = D3SystemOneCodec.request(snapshot).toString()
        requireWireSize(body)
        val image = preview?.let { readPreview(it) }
        val started = System.nanoTime()
        val (raw, deviceLabel) =
            withSession(bundle, computeMode) { session ->
                session.answer(body, image) to describeExecutionDevice(session.executionInfo)
            }
        val elapsed = (System.nanoTime() - started).coerceAtLeast(0) / 1_000_000
        val backend = DecisionBackendInfo(
            D3EdgeModel.repository, D3EdgeModel.revision, D3EdgeModel.modelSha256, RUNTIME, deviceLabel,
        )
        return D3SystemOneCodec.response(raw, snapshot, backend, elapsed)
    }

    /**
     * Both previews use the same blind visual question in one resident session. D3 video
     * encoding merges frame pairs into temporal patches, which cannot supply separate
     * judgments about the original and edited stills. It remains disabled.
     */
    suspend fun comparePreviews(
        bundle: File,
        instruction: String,
        before: File,
        after: File,
        computeMode: UnlimitedSvgComputeMode,
        cacheDir: File,
    ): LocalPreviewVerdict {
        prepare(cacheDir)
        val question = D3PreviewComparison.request(instruction)
        requireWireSize(question)
        // Validate each preview independently. A crop can legitimately change dimensions.
        val original = readPreview(before)
        val edited = readPreview(after)
        if (original.contentEquals(edited)) return LocalPreviewVerdict.UNCERTAIN
        return withSession(bundle, computeMode) { session ->
            D3PreviewComparison.compare(question, original, edited, session::answer)
        }
    }

    /**
     * The model composes an ordered plan from the tools in [request] and sets their parameters.
     * The request and response shapes are documented in d3_session.h; the caller maps the chosen
     * tools back to its own edits and still requires review and Apply.
     */
    suspend fun plan(
        bundle: File,
        request: String,
        preview: File? = null,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): String {
        requireWireSize(request)
        prepare(cacheDir)
        val image = preview?.let { readPreview(it) }
        return withSession(bundle, computeMode) { it.plan(request, image) }
    }

    /**
     * Does the slow part of the next request ahead of time: loads the model, pages its weights
     * in and encodes [preview]. Call it when the assistant opens.
     */
    suspend fun warm(
        bundle: File,
        preview: File? = null,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ) {
        prepare(cacheDir)
        val image = preview?.let { readPreview(it) }
        withSession(bundle, computeMode) { it.warm(image) }
    }

    /** What the loaded library reports about itself; loads the model if it is not resident. */
    suspend fun executionInfo(
        bundle: File,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): String {
        prepare(cacheDir)
        return withSession(bundle, computeMode) { it.executionInfo }
    }

    /** Runs the deterministic 3-pass on-device D3 Edge benchmark (Cold Vision + Cached Splice + Text). */
    suspend fun runBenchmark(
        bundle: File,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): D3BenchmarkResult {
        prepare(cacheDir)
        val raw = withSession(bundle, computeMode) { it.benchmark() }
        val json = JSONObject(raw)
        return D3BenchmarkResult(
            backend = json.optString("backend", "CPU"),
            tier = json.optString("tier", "CPU_MULTI_ISA"),
            gpuDevice = json.optString("gpuDevice", ""),
            visionBackend = json.optString("visionBackend", "CPU"),
            layersOffloaded = json.optInt("layersOffloaded", 0),
            layersTotal = json.optInt("layersTotal", 0),
            gpuModelMiB = json.optDouble("gpuModelMiB", 0.0),
            cpuModelMiB = json.optDouble("cpuModelMiB", 0.0),
            visionEncodeMs = json.optDouble("visionEncodeMs", 0.0),
            visionPassMs = json.optDouble("visionPassMs", 0.0),
            cachedVisionPassMs = json.optDouble("cachedVisionPassMs", 0.0),
            textPassMs = json.optDouble("textPassMs", 0.0),
            fastSpliceActive = json.optBoolean("fastSpliceActive", false),
            totalTokens = json.optInt("totalTokens", 0),
            tokPerSec = json.optDouble("tokPerSec", 0.0),
            cpuVariant = json.optString("cpuVariant", "arm64"),
            armIsa = json.optString("armIsa", "neon"),
            kleidiai = json.optBoolean("kleidiai", false),
            threads = json.optInt("threads", 4),
            memAvailableMiB = json.optLong("memAvailableMiB", -1L),
        )
    }

    /** Frees the resident model without blocking the caller, after any running request ends. */
    fun release() {
        housekeeping.launch { releaseAndWait() }
    }

    suspend fun releaseAndWait() {
        gate.withLock {
            val current = resident ?: return@withLock
            resident = null
            withContext(NonCancellable + Dispatchers.IO) { current.session.close() }
        }
    }

    // Avoid reading a preview or loading the model for a request JNI would reject on size.
    private fun requireWireSize(body: String) {
        require(body.length in 1..MAX_REQUEST_BYTES && body.isNotBlank() &&
            body.encodeToByteArray().size <= MAX_REQUEST_BYTES) {
            "D3 needs a non-empty request of at most 64 KiB. Try a shorter edit."
        }
    }

    private suspend fun prepare(cacheDir: File?) {
        currentCoroutineContext().ensureActive()
        unavailableReason()?.let { error(it) }
        if (cacheDir != null) configureCacheDir(cacheDir)
    }

    private suspend fun <T> withSession(
        bundle: File,
        computeMode: UnlimitedSvgComputeMode,
        block: suspend (D3Session) -> T,
    ): T {
        // Finish releasing peer models before paging in another large checkpoint. Wait
        // outside our gate so a peer can finish a pending release without lock inversion.
        currentCoroutineContext().ensureActive()
        UnlimitedSvgLocalRuntime.releaseAndWait()
        Gemma2LocalDecisionBackend.releaseAndWait()
        return gate.withLock {
            currentCoroutineContext().ensureActive()
            val breadcrumb = appCacheDir?.let { File(it, ".hearth-d3-gpu-inflight") }
            val effectiveMode =
                if (computeMode == UnlimitedSvgComputeMode.AUTO && breadcrumb?.isFile == true) {
                    UnlimitedSvgComputeMode.CPU_ONLY
                } else {
                    computeMode
                }

            val key = "${bundle.absolutePath}|${effectiveMode.wireId}"
            var current = resident
            if (current != null && current.key != key) {
                val stale = current.session
                resident = null
                current = null
                withContext(NonCancellable + Dispatchers.IO) { stale.close() }
            }
            val armedGuard = effectiveMode != UnlimitedSvgComputeMode.CPU_ONLY && breadcrumb != null
            if (armedGuard) {
                runCatching { breadcrumb!!.writeText("inflight:${effectiveMode.name}") }
            }
            try {
                val session = current?.session ?: run {
                    val job = currentCoroutineContext()[Job]
                    // Not cancellable as a whole: a model that finished loading must be kept, not
                    // leaked. Hashing still stops early through the cancellation probe.
                    val opened = withContext(NonCancellable + Dispatchers.IO) {
                        D3Session.open(bundle, threads = 0, computeMode = effectiveMode) { job?.isActive == false }
                    }
                    resident = Resident(key, opened)
                    opened
                }
                // Loading is non-cancellable once native open starts. Retain the resident
                // session for the next call, but never enqueue a stale warmup or plan.
                currentCoroutineContext().ensureActive()
                val result = block(session)
                currentCoroutineContext().ensureActive()
                result
            } finally {
                if (armedGuard) {
                    runCatching { breadcrumb?.delete() }
                }
            }
        }
    }

    private fun describeExecutionDevice(executionInfoJson: String): String =
        runCatching {
            val json = JSONObject(executionInfoJson)
            val backend = json.optString("backend", "CPU")
            val gpu = json.optString("gpuDevice", "").trim()
            val vision = json.optString("visionBackend", "CPU")
            val cpuVar =
                json.optString("cpuVariant", "arm64")
                    .removePrefix("libggml-cpu-")
                    .removeSuffix(".so")
            when (backend) {
                "VULKAN" -> "Android Vulkan GPU (${gpu.ifBlank { "Vulkan" }}, Vision $vision)"
                "OPENCL" -> "Android Adreno OpenCL (${gpu.ifBlank { "OpenCL" }}, Vision $vision)"
                else -> "Android ARM64 CPU ($cpuVar)"
            }
        }.getOrDefault("Android ARM64")

    private suspend fun readPreview(file: File): ByteArray {
        val bytes = withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val path = file.toPath()
            require(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "Local preview is unavailable" }
            val out = ByteArrayOutputStream()
            Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { stream ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    require(out.size().toLong() + count <= 4 * 1024 * 1024) { "Local preview is too large" }
                    out.write(buffer, 0, count)
                }
            }
            out.toByteArray()
        }
        return D3DecisionImage.freeze(bytes).copyBytes()
    }
}
