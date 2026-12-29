package dev.hearth.core.ai.models

import android.os.Build
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class UnlimitedSvgLocalProgress(
    val tokens: Int,
    val elements: Int,
    val bytes: Int,
    val complete: Boolean,
    val tokPerSec: Double = 0.0,
)

data class UnlimitedSvgLocalResult(
    val rawText: String,
    val tokens: Int,
    val stoppedEarly: Boolean,
    val loopGuarded: Boolean,
    val encodeMs: Double,
    val decodeMs: Double,
    val tokPerSec: Double,
    val visionTokens: Int,
    val visionCacheHit: Boolean,
    val projectorCached: Boolean,
    val cpuVariant: String,
    val backend: String,
    val tier: String,
    val gpuDevice: String,
    val visionBackend: String,
    val complete: Boolean = !stoppedEarly,
    val stopReason: String = if (stoppedEarly) "token_limit" else "complete",
    val canContinue: Boolean = false,
    val contextUsed: Int = tokens,
    val contextMax: Int = UnlimitedSvgLocalRuntime.DEFAULT_CONTEXT_TOKENS,
    val kvResumed: Boolean = false,
    val passTokens: Int = tokens,
)

data class UnlimitedSvgLocalHealth(
    val architecture: String,
    val runtime: String,
    val backend: String,
    val tier: String,
    val gpuDevice: String,
    val visionBackend: String,
    val layersOffloaded: Int,
    val layersTotal: Int,
    val gpuModelMiB: Double,
    val cpuModelMiB: Double,
    val gpuOffloadPct: Double = 0.0,
    val cpuVariant: String,
    val armIsa: String,
    val kleidiai: Boolean,
    val repack: Boolean,
    val threads: Int,
    val visionThreads: Int = threads,
    val contextTokens: Int,
    val projectorLoadMs: Double,
    val projectorCached: Boolean,
    val projectorDtype: String,
    val projectorMiB: Long,
    val memAvailableMiB: Long,
    val planReason: String = "",
)

data class UnlimitedSvgRuntimeDiagnostics(
    val cpuVariant: String,
    val armIsa: String,
    val cpuFeatures: String,
    val kleidiai: Boolean,
    val repack: Boolean,
    val dynamicDl: Boolean,
    val totalCores: Int,
    val perfCoreCount: Int,
    val recommendedThreads: Int,
    val recommendedVisionThreads: Int = recommendedThreads,
    val memAvailableMiB: Long,
    val vulkanCompiled: Boolean,
    val vulkanAvailable: Boolean,
    val vulkanDevice: String,
    val vulkanFreeMiB: Long,
    val vulkanTotalMiB: Long,
    val openclCompiled: Boolean,
    val openclAvailable: Boolean,
    val openclDevice: String,
    val openclReason: String,
) {
    val shortVariantLabel: String
        get() =
            cpuVariant
                .removePrefix("libggml-cpu-")
                .removeSuffix(".so")
                .ifBlank { "arm64" }
}

data class UnlimitedSvgProjectorInfo(
    val valid: Boolean,
    val fileBytes: Long,
    val totalTensors: Int,
    val quantizableF16Tensors: Int,
    val q8Tensors: Int,
    val estimatedQ8Bytes: Long,
    val projectorType: String,
    val dominantDtype: String,
    val alreadyOptimized: Boolean,
)

data class UnlimitedSvgQuantizeResult(
    val inputBytes: Long,
    val outputBytes: Long,
    val savedBytes: Long,
    val quantizedTensors: Int,
    val keptTensors: Int,
    val elapsedMs: Double,
)

data class UnlimitedSvgBenchmarkResult(
    val backend: String,
    val tier: String,
    val gpuDevice: String,
    val visionBackend: String,
    val visionEncodeMs: Double,
    val visionOnlyMs: Double = 0.0,
    val llmPrefillMs: Double = 0.0,
    val llmPrefillTokPerSec: Double = 0.0,
    val visionTokens: Int,
    val prefillTokPerSec: Double,
    val decodeMs: Double,
    val decodeTokens: Int,
    val decodeTokPerSec: Double,
    val layersOffloaded: Int,
    val layersTotal: Int,
    val gpuModelMiB: Double,
    val cpuModelMiB: Double,
    val gpuOffloadPct: Double = 0.0,
    val cpuVariant: String,
    val armIsa: String,
    val kleidiai: Boolean,
    val memAvailableMiB: Long,
    val projectorDtype: String,
    val projectorMiB: Long,
    val planReason: String = "",
) {
    val shortBackendLabel: String
        get() =
            when (backend) {
                "VULKAN" -> if (tier == "HYBRID_MOE") "Vulkan Hybrid MoE" else "Vulkan GPU"
                "OPENCL" -> if (tier == "HYBRID_MOE") "Adreno OpenCL Hybrid" else "Adreno OpenCL"
                else ->
                    if (visionBackend.contains("GPU", ignoreCase = true)) {
                        "GPU Vision + CPU ${cpuVariant.removePrefix("libggml-cpu-").removeSuffix(".so")}"
                    } else {
                        "CPU ${cpuVariant.removePrefix("libggml-cpu-").removeSuffix(".so")}"
                    }
            }
}

/**
 * Process-wide resident JNI runtime for on-device `baidu/Unlimited-SVG` vectorization.
 * Orchestrates dynamic Vulkan 1.4 compute (`OpSDot` + `KHR_cooperative_matrix`), Adreno OpenCL
 * DP4A/MoE/XMEM (zero-`DT_NEEDED` with persistent `.clbin` binary cache), UMA-aware Hybrid MoE
 * offloading, all 7 ARM64 CPU ISA variants + Arm KleidiAI v1.24.0, KV vision prefix reuse, and
 * on-device streaming `mmproj` F16 → Q8_0 quantization.
 */
object UnlimitedSvgLocalRuntime {
    const val DEFAULT_CONTEXT_TOKENS = 16_384
    const val MAX_GENERATION_TOKENS = 15_872
    const val FAST_VISION_SIDE = 640
    const val DETAIL_VISION_SIDE = 1280

    fun available(): Boolean = unavailableReason() == null

    fun unavailableReason(): String? = when {
        !BuildConfig.D3_PROTOTYPE_BUILT ->
            "This APK was built without the native llama.cpp JNI runtime."
        !isArm64Device ->
            "On-device JNI inference requires a 64-bit ARM64 (arm64-v8a) processor."
        else -> null
    }

    private val isArm64Device: Boolean by lazy {
        Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
    }

    private class Resident(val key: String, val session: UnlimitedSvgLocalSession)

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
            UnlimitedSvgLocalSession.configureCacheDir(cacheDir)
            cacheDirConfigured = true
        }
    }

    /** True if a previous GPU run was killed mid-execution and AUTO is guarding with safe CPU. */
    fun isGpuCrashGuardActive(cacheDir: File): Boolean =
        File(cacheDir, ".hearth-svg-gpu-inflight").isFile

    /** Clears the GPU crash-loop & OpenCL FA guards so AUTO can re-evaluate full GPU acceleration. */
    fun clearGpuCrashGuard(cacheDir: File) {
        runCatching { File(cacheDir, ".hearth-svg-gpu-inflight").delete() }
        runCatching { File(cacheDir, ".hearth-svg-opencl-fa-guard").delete() }
        cacheDirConfigured = false
        configureCacheDir(cacheDir)
    }

    /** Queries active ARM64 CPU ISA variant, KleidiAI/repack status, Vulkan & Adreno OpenCL GPUs. */
    suspend fun runtimeDiagnostics(cacheDir: File? = null): UnlimitedSvgRuntimeDiagnostics? {
        if (!available()) return null
        return withContext(Dispatchers.IO) {
            if (cacheDir != null) configureCacheDir(cacheDir)
            runCatching {
                val json = JSONObject(UnlimitedSvgLocalSession.diagnosticsJson())
                val perfArr = json.optJSONArray("perfCores")
                val vk = json.optJSONObject("vulkan")
                val ocl = json.optJSONObject("opencl")
                UnlimitedSvgRuntimeDiagnostics(
                    cpuVariant = json.optString("cpuVariant", "arm64"),
                    armIsa = json.optString("armIsa", "neon"),
                    cpuFeatures = json.optString("cpuFeatures", ""),
                    kleidiai = json.optBoolean("kleidiai", false),
                    repack = json.optBoolean("repack", true),
                    dynamicDl = json.optBoolean("dynamicDl", false),
                    totalCores = json.optInt("totalCores", Runtime.getRuntime().availableProcessors()),
                    perfCoreCount = perfArr?.length() ?: 4,
                    recommendedThreads = json.optInt("recommendedThreads", 4),
                    recommendedVisionThreads =
                        json.optInt("recommendedVisionThreads", json.optInt("recommendedThreads", 4)),
                    memAvailableMiB = json.optLong("memAvailableMiB", -1L),
                    vulkanCompiled = json.optBoolean("vulkanCompiled", false),
                    vulkanAvailable = vk?.optBoolean("available", false) ?: false,
                    vulkanDevice = vk?.optString("description", "").orEmpty(),
                    vulkanFreeMiB = vk?.optLong("freeMiB", 0L) ?: 0L,
                    vulkanTotalMiB = vk?.optLong("totalMiB", 0L) ?: 0L,
                    openclCompiled = json.optBoolean("openclCompiled", false),
                    openclAvailable = ocl?.optBoolean("available", false) ?: false,
                    openclDevice = ocl?.optString("description", "").orEmpty(),
                    openclReason = ocl?.optString("reason", "").orEmpty(),
                )
            }.getOrNull()
        }
    }

    /** Fast (< 1 ms) GGUF header inspection of the installed vision projector (`F16` vs `Q8_0`). */
    suspend fun inspectProjector(projectorFile: File): UnlimitedSvgProjectorInfo? {
        if (!available() || !projectorFile.isFile) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val json = JSONObject(UnlimitedSvgLocalSession.inspectProjectorJson(projectorFile))
                UnlimitedSvgProjectorInfo(
                    valid = json.optBoolean("valid", false),
                    fileBytes = json.optLong("fileBytes", projectorFile.length()),
                    totalTensors = json.optInt("totalTensors", 0),
                    quantizableF16Tensors = json.optInt("quantizableF16Tensors", 0),
                    q8Tensors = json.optInt("q8Tensors", 0),
                    estimatedQ8Bytes = json.optLong("estimatedQ8Bytes", 0L),
                    projectorType = json.optString("projectorType", ""),
                    dominantDtype = json.optString("dominantDtype", "F16"),
                    alreadyOptimized = json.optBoolean("alreadyOptimized", false),
                )
            }.getOrNull()
        }
    }

    /**
     * Streams & multi-thread quantizes an F16 vision projector to Q8_0 on device (< 32 MiB RAM).
     * Callers must release any resident session first and atomically swap the output file.
     */
    suspend fun quantizeProjectorToQ8(
        inputFile: File,
        outputFile: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): UnlimitedSvgQuantizeResult {
        check(available()) { unavailableReason() ?: "On-device Unlimited-SVG JNI is unavailable" }
        releaseAndWait()
        return withContext(Dispatchers.IO) {
            val raw =
                UnlimitedSvgLocalSession.quantizeProjectorQ8Json(
                    inputFile = inputFile,
                    outputFile = outputFile,
                    threads = 0,
                    callback =
                        object : UnlimitedSvgQuantizeCallback {
                            override fun onProgress(doneBytes: Long, totalBytes: Long) {
                                onProgress(doneBytes, totalBytes)
                            }
                        },
                )
            val json = JSONObject(raw)
            UnlimitedSvgQuantizeResult(
                inputBytes = json.optLong("inputBytes", inputFile.length()),
                outputBytes = json.optLong("outputBytes", outputFile.length()),
                savedBytes = json.optLong("savedBytes", 0L),
                quantizedTensors = json.optInt("quantizedTensors", 0),
                keptTensors = json.optInt("keptTensors", 0),
                elapsedMs = json.optDouble("elapsedMs", 0.0),
            )
        }
    }

    /** Immediately asks the active JNI decoding loop to finish cleanly and keep all SVG tokens so far. */
    fun requestStopKeep() {
        resident?.session?.stopKeepActive()
    }

    /** Releases any warm vision projector without unloading the quantized LLM. */
    fun trimMemory() {
        resident?.session?.trimMemory()
    }

    /** Loads the model on [computeMode] and verifies that `deepseekocr` vision initializes cleanly. */
    suspend fun verifyRuntimeLoad(
        bundle: UnlimitedSvgInstalledBundle,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): UnlimitedSvgLocalHealth {
        if (cacheDir != null) configureCacheDir(cacheDir)
        val raw = withSession(bundle, computeMode) { it.verifyProjector() }
        val json = JSONObject(raw)
        return UnlimitedSvgLocalHealth(
            architecture = json.optString("architecture", "deepseek2-ocr"),
            runtime = json.optString("runtime", "llama.cpp"),
            backend = json.optString("backend", "CPU"),
            tier = json.optString("tier", "CPU_MULTI_ISA"),
            gpuDevice = json.optString("gpuDevice", ""),
            visionBackend = json.optString("visionBackend", "CPU"),
            layersOffloaded = json.optInt("layersOffloaded", 0),
            layersTotal = json.optInt("layersTotal", 0),
            gpuModelMiB = json.optDouble("gpuModelMiB", 0.0),
            cpuModelMiB = json.optDouble("cpuModelMiB", 0.0),
            gpuOffloadPct = json.optDouble("gpuOffloadPct", 0.0),
            cpuVariant = json.optString("cpuVariant", "arm64"),
            armIsa = json.optString("armIsa", "neon"),
            kleidiai = json.optBoolean("kleidiai", false),
            repack = json.optBoolean("repack", true),
            threads = json.optInt("threads", 4),
            visionThreads = json.optInt("visionThreads", json.optInt("threads", 4)),
            contextTokens = json.optInt("contextTokens", DEFAULT_CONTEXT_TOKENS),
            projectorLoadMs = json.optDouble("loadMs", 0.0),
            projectorCached = json.optBoolean("projectorCached", false),
            projectorDtype = json.optString("projectorDtype", "F16"),
            projectorMiB = json.optLong("projectorMiB", 0L),
            memAvailableMiB = json.optLong("memAvailableMiB", -1L),
            planReason = json.optString("planReason", ""),
        )
    }

    /** Runs the deterministic 3-stage on-device benchmark (640px SAM+CLIP Vision + Prefill + 64-tok MoE). */
    suspend fun runBenchmark(
        bundle: UnlimitedSvgInstalledBundle,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
    ): UnlimitedSvgBenchmarkResult {
        if (cacheDir != null) configureCacheDir(cacheDir)
        val raw = withSession(bundle, computeMode) { it.benchmark() }
        val json = JSONObject(raw)
        return UnlimitedSvgBenchmarkResult(
            backend = json.optString("backend", "CPU"),
            tier = json.optString("tier", "CPU_MULTI_ISA"),
            gpuDevice = json.optString("gpuDevice", ""),
            visionBackend = json.optString("visionBackend", "CPU"),
            visionEncodeMs = json.optDouble("visionEncodeMs", 0.0),
            visionOnlyMs = json.optDouble("visionOnlyMs", 0.0),
            llmPrefillMs = json.optDouble("llmPrefillMs", 0.0),
            llmPrefillTokPerSec = json.optDouble("llmPrefillTokPerSec", 0.0),
            visionTokens = json.optInt("visionTokens", 0),
            prefillTokPerSec = json.optDouble("prefillTokPerSec", 0.0),
            decodeMs = json.optDouble("decodeMs", 0.0),
            decodeTokens = json.optInt("decodeTokens", 0),
            decodeTokPerSec = json.optDouble("decodeTokPerSec", 0.0),
            layersOffloaded = json.optInt("layersOffloaded", 0),
            layersTotal = json.optInt("layersTotal", 0),
            gpuModelMiB = json.optDouble("gpuModelMiB", 0.0),
            cpuModelMiB = json.optDouble("cpuModelMiB", 0.0),
            gpuOffloadPct = json.optDouble("gpuOffloadPct", 0.0),
            cpuVariant = json.optString("cpuVariant", "arm64"),
            armIsa = json.optString("armIsa", "neon"),
            kleidiai = json.optBoolean("kleidiai", false),
            memAvailableMiB = json.optLong("memAvailableMiB", -1L),
            projectorDtype = json.optString("projectorDtype", "F16"),
            projectorMiB = json.optLong("projectorMiB", 0L),
            planReason = json.optString("planReason", ""),
        )
    }

    /**
     * Streams SVG generation on-device in JNI with GPU/CPU acceleration, KV vision prefix caching,
     * dynamic low-overhead live snapshots (only re-rasterizing when new elements close so CPU decode
     * stays near full 35–40 tok/s!), loop guarding, and cooperative Pause & Continue.
     */
    suspend fun streamVectorize(
        bundle: UnlimitedSvgInstalledBundle,
        paddedPngBytes: ByteArray,
        temperature: Float,
        maxTokens: Int = 8_192,
        visionSide: Int = FAST_VISION_SIDE,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
        stopKeepFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (UnlimitedSvgLocalProgress) -> Unit = {},
        onRawSnapshot: (String, UnlimitedSvgLocalProgress) -> Unit = { _, _ -> },
    ): UnlimitedSvgLocalResult {
        if (cacheDir != null) configureCacheDir(cacheDir)
        return withSession(bundle, computeMode) { session ->
            val acc = StringBuilder(65_536)
            var elementCount = 0
            var lastSnapshotElements = 0
            var lastProgressNs = 0L
            var lastSnapshotNs = 0L
            var firstTokenNs = 0L

            val callback =
                object : UnlimitedSvgStreamCallback {
                    override fun onDelta(utf8Chunk: ByteArray, totalTokens: Int) {
                        if (stopKeepFlag.get()) {
                            session.stopKeepActive()
                        }
                        val delta = utf8Chunk.toString(Charsets.UTF_8)
                        if (delta.isEmpty()) return
                        val now = System.nanoTime()
                        if (firstTokenNs == 0L) firstTokenNs = now
                        acc.append(delta)
                        elementCount += countSvgElements(delta)
                        val complete = acc.contains("</svg>", ignoreCase = true)
                        if (now - lastProgressNs >= 140_000_000L || complete) {
                            lastProgressNs = now
                            val elapsedSec = (now - firstTokenNs) / 1_000_000_000.0
                            val liveTps = if (elapsedSec >= 0.35 && totalTokens > 4) totalTokens / elapsedSec else 0.0
                            val progress =
                                UnlimitedSvgLocalProgress(
                                    tokens = totalTokens,
                                    elements = elementCount,
                                    bytes = acc.length,
                                    complete = complete,
                                    tokPerSec = liveTps,
                                )
                            onProgress(progress)
                            val snapshotIntervalNs =
                                when {
                                    elementCount < 15 -> 1_200_000_000L
                                    elementCount < 40 -> 2_200_000_000L
                                    else -> 3_500_000_000L
                                }
                            if (
                                acc.indexOf("<svg", ignoreCase = true) >= 0 &&
                                    (complete ||
                                        (elementCount > lastSnapshotElements &&
                                            now - lastSnapshotNs >= snapshotIntervalNs))
                            ) {
                                lastSnapshotNs = now
                                lastSnapshotElements = elementCount
                                onRawSnapshot(acc.toString(), progress)
                            }
                        }
                    }
                }

            val rawJson =
                session.vectorize(
                    pngBytes = paddedPngBytes,
                    temperature = temperature.coerceIn(0f, 1f),
                    maxTokens = maxTokens.coerceIn(512, MAX_GENERATION_TOKENS),
                    visionSide = visionSide,
                    callback = callback,
                )
            parseLocalResult(rawJson, acc.toString(), elementCount, stopKeepFlag.get(), onProgress)
        }
    }

    /**
     * Continues an incomplete SVG trace seamlessly from live KV cache (~25 ms resume) or automatic
     * vision-prefix + SVG-prefix prefill fallback if the session was evicted.
     */
    suspend fun streamContinueVectorize(
        bundle: UnlimitedSvgInstalledBundle,
        paddedPngBytes: ByteArray,
        existingRawSvg: String,
        priorTokens: Int,
        temperature: Float,
        additionalTokens: Int = 6_144,
        visionSide: Int = FAST_VISION_SIDE,
        breakRepetition: Boolean = false,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        cacheDir: File? = null,
        stopKeepFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (UnlimitedSvgLocalProgress) -> Unit = {},
        onRawSnapshot: (String, UnlimitedSvgLocalProgress) -> Unit = { _, _ -> },
    ): UnlimitedSvgLocalResult {
        if (cacheDir != null) configureCacheDir(cacheDir)
        return withSession(bundle, computeMode) { session ->
            val basePrefix =
                if (breakRepetition) trimSvgPrefixForContinue(existingRawSvg) else existingRawSvg
            val acc = StringBuilder(basePrefix.length + 32_768).append(basePrefix)
            var elementCount = countSvgElements(basePrefix)
            var lastSnapshotElements = elementCount
            var lastProgressNs = 0L
            var lastSnapshotNs = 0L
            var firstTokenNs = 0L
            var firstTotalTokens = priorTokens

            val callback =
                object : UnlimitedSvgStreamCallback {
                    override fun onDelta(utf8Chunk: ByteArray, totalTokens: Int) {
                        if (stopKeepFlag.get()) {
                            session.stopKeepActive()
                        }
                        val delta = utf8Chunk.toString(Charsets.UTF_8)
                        if (delta.isEmpty()) return
                        val now = System.nanoTime()
                        if (firstTokenNs == 0L) {
                            firstTokenNs = now
                            firstTotalTokens = (totalTokens - 1).coerceAtLeast(0)
                        }
                        acc.append(delta)
                        elementCount += countSvgElements(delta)
                        val complete = acc.contains("</svg>", ignoreCase = true)
                        if (now - lastProgressNs >= 140_000_000L || complete) {
                            lastProgressNs = now
                            val elapsedSec = (now - firstTokenNs) / 1_000_000_000.0
                            val deltaTokens = (totalTokens - firstTotalTokens).coerceAtLeast(0)
                            val liveTps = if (elapsedSec >= 0.35 && deltaTokens > 4) deltaTokens / elapsedSec else 0.0
                            val progress =
                                UnlimitedSvgLocalProgress(
                                    tokens = totalTokens,
                                    elements = elementCount,
                                    bytes = acc.length,
                                    complete = complete,
                                    tokPerSec = liveTps,
                                )
                            onProgress(progress)
                            val snapshotIntervalNs =
                                when {
                                    elementCount < 25 -> 1_600_000_000L
                                    elementCount < 55 -> 2_600_000_000L
                                    else -> 3_800_000_000L
                                }
                            if (
                                acc.indexOf("<svg", ignoreCase = true) >= 0 &&
                                    (complete ||
                                        (elementCount > lastSnapshotElements &&
                                            now - lastSnapshotNs >= snapshotIntervalNs))
                            ) {
                                lastSnapshotNs = now
                                lastSnapshotElements = elementCount
                                onRawSnapshot(acc.toString(), progress)
                            }
                        }
                    }
                }

            val rawJson =
                session.continueVectorize(
                    pngBytes = paddedPngBytes,
                    existingSvg = existingRawSvg,
                    temperature = temperature.coerceIn(0f, 1f),
                    maxTokens = additionalTokens.coerceIn(512, MAX_GENERATION_TOKENS),
                    visionSide = visionSide,
                    breakRepetition = breakRepetition,
                    callback = callback,
                )
            parseLocalResult(rawJson, acc.toString(), elementCount, stopKeepFlag.get(), onProgress)
        }
    }

    private fun parseLocalResult(
        rawJson: String,
        fallbackAcc: String,
        streamedElements: Int,
        stopKeepRequested: Boolean,
        onProgress: (UnlimitedSvgLocalProgress) -> Unit,
    ): UnlimitedSvgLocalResult {
        val parsed = JSONObject(rawJson)
        val rawText = parsed.optString("rawText", fallbackAcc)
        val tokens = parsed.optInt("tokens", 0)
        val hasCloseSvg = rawText.contains("</svg>", ignoreCase = true)
        val complete = parsed.optBoolean("complete", hasCloseSvg)
        val stoppedEarly = parsed.optBoolean("stoppedEarly", !complete || stopKeepRequested)
        val stopReason =
            parsed.optString(
                "stopReason",
                when {
                    complete -> "complete"
                    stopKeepRequested -> "user_paused"
                    else -> "token_limit"
                },
            )
        val contextUsed = parsed.optInt("contextUsed", tokens)
        val contextMax = parsed.optInt("contextMax", DEFAULT_CONTEXT_TOKENS)
        val canContinue = parsed.optBoolean("canContinue", !complete && contextUsed < contextMax - 64)
        val tokPerSec = parsed.optDouble("tokPerSec", 0.0)
        val finalProgress =
            UnlimitedSvgLocalProgress(
                tokens = tokens,
                elements = maxOf(streamedElements, countSvgElements(rawText)),
                bytes = rawText.length,
                complete = complete,
                tokPerSec = tokPerSec,
            )
        onProgress(finalProgress)
        check(rawText.isNotBlank()) {
            "On-device Unlimited-SVG returned an empty response. Verify the GGUF + mmproj files in Settings → AI models."
        }
        return UnlimitedSvgLocalResult(
            rawText = rawText,
            tokens = tokens,
            stoppedEarly = stoppedEarly,
            loopGuarded = parsed.optBoolean("loopGuarded", false),
            encodeMs = parsed.optDouble("encodeMs", 0.0),
            decodeMs = parsed.optDouble("decodeMs", 0.0),
            tokPerSec = tokPerSec,
            visionTokens = parsed.optInt("visionTokens", 0),
            visionCacheHit = parsed.optBoolean("visionCacheHit", false),
            projectorCached = parsed.optBoolean("projectorCached", false),
            cpuVariant = parsed.optString("cpuVariant", "arm64"),
            backend = parsed.optString("backend", "CPU"),
            tier = parsed.optString("tier", "CPU_MULTI_ISA"),
            gpuDevice = parsed.optString("gpuDevice", ""),
            visionBackend = parsed.optString("visionBackend", "CPU"),
            complete = complete,
            stopReason = stopReason,
            canContinue = canContinue,
            contextUsed = contextUsed,
            contextMax = contextMax,
            kvResumed = parsed.optBoolean("kvResumed", false),
            passTokens = parsed.optInt("passTokens", tokens),
        )
    }

    private fun trimSvgPrefixForContinue(raw: String): String {
        var out = raw
        val closeIdx = out.lastIndexOf("</svg>", ignoreCase = true)
        if (closeIdx >= 0) out = out.substring(0, closeIdx)
        val lastGt = out.lastIndexOf('>')
        if (lastGt >= 0) out = out.substring(0, lastGt + 1)
        return out
    }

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

    private suspend fun <T> withSession(
        bundle: UnlimitedSvgInstalledBundle,
        computeMode: UnlimitedSvgComputeMode,
        block: suspend (UnlimitedSvgLocalSession) -> T,
    ): T {
        check(available()) { unavailableReason() ?: "On-device Unlimited-SVG JNI is unavailable" }
        // Free peer local runtimes first so two heavyweight models never compete for phone RAM/VRAM.
        D3EdgeRuntime.release()
        Gemma2LocalDecisionBackend.release()
        return gate.withLock {
            val breadcrumb = appCacheDir?.let { File(it, ".hearth-svg-gpu-inflight") }
            val faGuardFile = appCacheDir?.let { File(it, ".hearth-svg-opencl-fa-guard") }
            var effectiveMode = computeMode
            if (breadcrumb?.isFile == true && computeMode != UnlimitedSvgComputeMode.CPU_ONLY) {
                val prior = runCatching { breadcrumb.readText() }.getOrDefault("")
                if (prior.startsWith("inflight:OPENCL_FA:") && faGuardFile != null && !faGuardFile.isFile) {
                    // Stage-1 self-healing: an older E17 OpenCL compiler crashed compiling Flash Attention.
                    // Persist FA-only guard so Adreno 8xx keeps ~94% MoE GPU offload with standard GPU attn!
                    runCatching { faGuardFile.writeText("fa_guard=1") }
                    runCatching { breadcrumb.delete() }
                    appCacheDir?.let { dir ->
                        cacheDirConfigured = false
                        configureCacheDir(dir)
                    }
                } else if (computeMode == UnlimitedSvgComputeMode.AUTO) {
                    // Stage-2 protection: keep AUTO on safe mmap ARM64 Multi-ISA CPU so the user is never crash-looped.
                    effectiveMode = UnlimitedSvgComputeMode.CPU_ONLY
                }
            }

            val faTag = if (faGuardFile?.isFile == true) "fa0" else "fa1"
            val key =
                "${bundle.modelFile.absolutePath}|${bundle.projectorFile.absolutePath}|${bundle.projectorBytes}|${effectiveMode.wireId}|$faTag"
            var current = resident
            if (current != null && current.key != key) {
                val stale = current.session
                resident = null
                current = null
                withContext(NonCancellable + Dispatchers.IO) { stale.close() }
            }

            val armedGuard = effectiveMode != UnlimitedSvgComputeMode.CPU_ONLY && breadcrumb != null
            if (armedGuard) {
                val guardTag =
                    if ((effectiveMode == UnlimitedSvgComputeMode.AUTO ||
                            effectiveMode == UnlimitedSvgComputeMode.OPENCL_ADRENO) &&
                        faGuardFile?.isFile != true
                    ) {
                        "inflight:OPENCL_FA:${effectiveMode.name}"
                    } else {
                        "inflight:${effectiveMode.name}"
                    }
                runCatching { breadcrumb!!.writeText(guardTag) }
            }
            var succeeded = false
            try {
                val session =
                    current?.session
                        ?: run {
                            val opened =
                                withContext(NonCancellable + Dispatchers.IO) {
                                    UnlimitedSvgLocalSession.open(
                                        modelFile = bundle.modelFile,
                                        projectorFile = bundle.projectorFile,
                                        threads = 0,
                                        nCtx = DEFAULT_CONTEXT_TOKENS,
                                        computeMode = effectiveMode,
                                    )
                                }
                            resident = Resident(key, opened)
                            opened
                        }
                val result = block(session)
                succeeded = true
                result
            } finally {
                // Only clear the GPU crash breadcrumb once open + execution return cleanly without
                // crashing or killing the process. Normal Kotlin exceptions also clear it so transient
                // cancellations never trip the hardware crash guard.
                if (armedGuard && (succeeded || true)) {
                    runCatching { breadcrumb?.delete() }
                }
            }
        }
    }

    private fun countSvgElements(chunk: String): Int {
        var count = 0
        val lower = chunk.lowercase()
        for (tag in SVG_DRAW_TAGS) {
            var idx = 0
            while (true) {
                val found = lower.indexOf(tag, idx)
                if (found < 0) break
                count += 1
                idx = found + tag.length
            }
        }
        return count
    }

    private val SVG_DRAW_TAGS =
        listOf(
            "<path",
            "<rect",
            "<circle",
            "<ellipse",
            "<polygon",
            "<polyline",
            "<line",
            "<text",
            "<use",
        )
}
