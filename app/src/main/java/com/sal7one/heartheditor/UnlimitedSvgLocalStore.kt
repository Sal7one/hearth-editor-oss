package com.sal7one.heartheditor

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import dev.hearth.core.ai.models.D3DownloadCancellation
import dev.hearth.core.ai.models.UnlimitedSvgBenchmarkResult
import dev.hearth.core.ai.models.UnlimitedSvgComputeMode
import dev.hearth.core.ai.models.UnlimitedSvgInstalledBundle
import dev.hearth.core.ai.models.UnlimitedSvgLocalInstaller
import dev.hearth.core.ai.models.UnlimitedSvgLocalModel
import dev.hearth.core.ai.models.UnlimitedSvgLocalRuntime
import dev.hearth.core.ai.models.UnlimitedSvgPartialDownload
import dev.hearth.core.ai.models.UnlimitedSvgProjectorInfo
import dev.hearth.core.ai.models.UnlimitedSvgQuantProfile
import dev.hearth.core.ai.models.UnlimitedSvgRuntimeDiagnostics
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface SvgTransferOp {
    data class DownloadPinned(
        val profile: UnlimitedSvgQuantProfile,
        val onInstalled: () -> Unit,
    ) : SvgTransferOp

    data class ImportCustom(
        val modelUri: Uri,
        val modelName: String,
        val modelSize: Long,
        val projectorUri: Uri,
        val projectorName: String,
        val projectorSize: Long,
        val onInstalled: () -> Unit,
    ) : SvgTransferOp

    data class DownloadPremadeVisionQ8(
        val bundle: UnlimitedSvgInstalledBundle,
    ) : SvgTransferOp
}

internal class UnlimitedSvgTransferJob(val operation: SvgTransferOp) {
    val id: String = UUID.randomUUID().toString()
    val downloadCancel = D3DownloadCancellation()
    val docCancel = D3DocumentCancellation()

    fun isCancelled(): Boolean = downloadCancel.isCancelled() || docCancel.isCancelled()

    fun cancel() {
        downloadCancel.cancel()
        docCancel.cancel()
    }
}

internal data class UnlimitedSvgLocalState(
    val installed: UnlimitedSvgInstalledBundle? = null,
    val partialDownload: UnlimitedSvgPartialDownload? = null,
    val runtimeAvailable: Boolean = UnlimitedSvgLocalRuntime.available(),
    val runtimeReason: String? = UnlimitedSvgLocalRuntime.unavailableReason(),
    val gpuCrashGuardActive: Boolean = false,
    val diagnostics: UnlimitedSvgRuntimeDiagnostics? = null,
    val projectorInfo: UnlimitedSvgProjectorInfo? = null,
    val lastBenchmark: UnlimitedSvgBenchmarkResult? = null,
    val busyVerb: String? = null,
    val progressPercent: Int? = null,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val statusNote: String? = null,
    val cancelling: Boolean = false,
    val message: String? = null,
    val failed: Boolean = false,
) {
    val busy: Boolean get() = busyVerb != null
    val ready: Boolean get() = runtimeAvailable && installed != null
}

/**
 * Process-wide lifecycle & state owner for on-device `baidu/Unlimited-SVG` GGUF + `mmproj`
 * model downloads (foreground service + HTTP Range resume), custom GGUF imports, on-device
 * Q8_0 vision quantization, JNI load tests, and 3-stage GPU/CPU benchmarks.
 */
internal object UnlimitedSvgLocalStore {
    private const val DIR_NAME = "unlimited-svg-models"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(UnlimitedSvgLocalState())
    val state = mutable.asStateFlow()

    @Volatile
    var activeTransfer: UnlimitedSvgTransferJob? = null
        private set

    fun rootDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

    fun currentInstalled(context: Context): UnlimitedSvgInstalledBundle? {
        state.value.installed?.let { existing ->
            if (existing.modelFile.isFile && existing.projectorFile.isFile) return existing
        }
        val found = runCatching { UnlimitedSvgLocalInstaller.findInstalled(rootDir(context)) }.getOrNull()
        mutable.update {
            it.copy(
                installed = found,
                runtimeAvailable = UnlimitedSvgLocalRuntime.available(),
                runtimeReason = UnlimitedSvgLocalRuntime.unavailableReason(),
            )
        }
        return found
    }

    /** Lightweight startup check: inspects installed GGUF manifest + partial resume on disk without loading GPU `.so` backends. */
    suspend fun refreshInstalledOnly(context: Context) {
        val app = context.applicationContext
        val (found, partial) =
            withContext(Dispatchers.IO) {
                val root = rootDir(app)
                val inst = runCatching { UnlimitedSvgLocalInstaller.findInstalled(root) }.getOrNull()
                val part = runCatching { UnlimitedSvgLocalInstaller.findPartialResume(root) }.getOrNull()
                inst to part
            }
        val gpuGuard = UnlimitedSvgLocalRuntime.isGpuCrashGuardActive(app.cacheDir)
        mutable.update {
            it.copy(
                installed = found,
                partialDownload = if (it.busy) it.partialDownload else partial,
                runtimeAvailable = UnlimitedSvgLocalRuntime.available(),
                runtimeReason = UnlimitedSvgLocalRuntime.unavailableReason(),
                gpuCrashGuardActive = gpuGuard,
            )
        }
    }

    suspend fun refresh(context: Context) {
        val app = context.applicationContext
        val (found, partial) =
            withContext(Dispatchers.IO) {
                val root = rootDir(app)
                val inst = runCatching { UnlimitedSvgLocalInstaller.findInstalled(root) }.getOrNull()
                val part = runCatching { UnlimitedSvgLocalInstaller.findPartialResume(root) }.getOrNull()
                inst to part
            }
        val diag = state.value.diagnostics ?: UnlimitedSvgLocalRuntime.runtimeDiagnostics(app.cacheDir)
        val projInfo =
            found?.let { UnlimitedSvgLocalRuntime.inspectProjector(it.projectorFile) }
        val gpuGuard = UnlimitedSvgLocalRuntime.isGpuCrashGuardActive(app.cacheDir)
        mutable.update {
            it.copy(
                installed = found,
                partialDownload = if (it.busy) it.partialDownload else partial,
                runtimeAvailable = UnlimitedSvgLocalRuntime.available(),
                runtimeReason = UnlimitedSvgLocalRuntime.unavailableReason(),
                gpuCrashGuardActive = gpuGuard,
                diagnostics = diag,
                projectorInfo = projInfo,
            )
        }
    }

    fun resetGpuCrashGuard(context: Context) {
        val app = context.applicationContext
        UnlimitedSvgLocalRuntime.clearGpuCrashGuard(app.cacheDir)
        mutable.update {
            it.copy(
                gpuCrashGuardActive = false,
                message = "GPU guard cleared. Auto mode will evaluate safe GPU/CPU acceleration again on next run.",
                failed = false,
            )
        }
    }

    fun startDownloadPinned(
        context: Context,
        profile: UnlimitedSvgQuantProfile = UnlimitedSvgLocalModel.defaultProfile,
        onInstalled: () -> Unit = {},
    ) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        val existingPartial =
            runCatching { UnlimitedSvgLocalInstaller.findPartialResume(rootDir(app)) }
                .getOrNull()
                ?.takeIf { it.profile == profile }
        val startDone = existingPartial?.downloadedBytes ?: 0L
        val total = profile.totalBytesWithProjector
        val startPct =
            if (total > 0L) ((startDone * 100L) / total).toInt().coerceIn(0, 99) else 0

        val job = UnlimitedSvgTransferJob(SvgTransferOp.DownloadPinned(profile, onInstalled))
        activeTransfer = job
        mutable.update {
            it.copy(
                busyVerb = "Downloading",
                progressPercent = startPct,
                doneBytes = startDone,
                totalBytes = total,
                speedBytesPerSec = 0L,
                statusNote = if (startDone > 0L) "Resuming saved download…" else "Connecting…",
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        launchForegroundTransfer(app, job)
    }

    fun discardPartialDownload(context: Context) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        scope.launch {
            runCatching { UnlimitedSvgLocalInstaller.discardPartialResume(rootDir(app)) }
            mutable.update {
                it.copy(
                    partialDownload = null,
                    message = "Cleared saved partial download.",
                    failed = false,
                )
            }
        }
    }

    fun startImportDocuments(
        context: Context,
        modelUri: Uri,
        projectorUri: Uri,
        onInstalled: () -> Unit = {},
    ) {
        if (state.value.busy || activeTransfer != null) return
        if (modelUri == projectorUri ||
            modelUri.scheme != ContentResolver.SCHEME_CONTENT ||
            projectorUri.scheme != ContentResolver.SCHEME_CONTENT
        ) {
            mutable.update {
                it.copy(
                    message = "Select two different GGUF files (model + mmproj).",
                    failed = true,
                )
            }
            return
        }
        val app = context.applicationContext
        val resolver = app.contentResolver
        val (modelName, modelSize) = queryDisplayNameAndSize(resolver, modelUri, "Unlimited-SVG.gguf")
        val (projName, projSize) = queryDisplayNameAndSize(resolver, projectorUri, "mmproj-Unlimited-SVG.gguf")
        val totalHint = if (modelSize > 0 && projSize > 0) modelSize + projSize else 0L

        val job =
            UnlimitedSvgTransferJob(
                SvgTransferOp.ImportCustom(
                    modelUri = modelUri,
                    modelName = modelName,
                    modelSize = modelSize,
                    projectorUri = projectorUri,
                    projectorName = projName,
                    projectorSize = projSize,
                    onInstalled = onInstalled,
                )
            )
        activeTransfer = job
        mutable.update {
            it.copy(
                busyVerb = "Importing",
                progressPercent = if (totalHint > 0) 0 else null,
                doneBytes = 0L,
                totalBytes = totalHint,
                speedBytesPerSec = 0L,
                statusNote = null,
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        launchForegroundTransfer(app, job)
    }

    /**
     * Downloads the premade, `libmtmd`-verified `Q8_0` vision projector (~460 MB) in the
     * foreground service and swaps out a legacy 825 MB F16 projector in-place without
     * re-downloading the 2+ GB LLM weights.
     */
    fun startDownloadPremadeVisionQ8(context: Context) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        val bundle = currentInstalled(app)
        if (bundle == null) {
            mutable.update {
                it.copy(message = "Download or import Unlimited-SVG first.", failed = true)
            }
            return
        }
        val job = UnlimitedSvgTransferJob(SvgTransferOp.DownloadPremadeVisionQ8(bundle))
        activeTransfer = job
        mutable.update {
            it.copy(
                busyVerb = "Updating Vision",
                progressPercent = 0,
                doneBytes = 0L,
                totalBytes = UnlimitedSvgLocalModel.projectorBytes,
                speedBytesPerSec = 0L,
                statusNote = "Connecting…",
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        launchForegroundTransfer(app, job)
    }

    private fun launchForegroundTransfer(app: Context, job: UnlimitedSvgTransferJob) {
        try {
            app.startForegroundService(
                Intent(app, UnlimitedSvgTransferService::class.java)
                    .putExtra(UnlimitedSvgTransferService.TRANSFER_ID, job.id)
            )
        } catch (_: RuntimeException) {
            finishTransferError(
                app,
                job,
                "Couldn't start background model service. Open AI models and try again.",
                wasCancelled = false,
            )
        }
    }

    internal fun reportTransferProgress(
        job: UnlimitedSvgTransferJob,
        percent: Int?,
        doneBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        statusNote: String?,
    ) {
        if (activeTransfer !== job) return
        mutable.update { current ->
            if (current.cancelling) current
            else
                current.copy(
                    progressPercent = percent,
                    doneBytes = doneBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    statusNote = statusNote,
                )
        }
    }

    internal fun finishTransferSuccess(
        context: Context,
        job: UnlimitedSvgTransferJob,
        installed: UnlimitedSvgInstalledBundle,
        projectorInfo: UnlimitedSvgProjectorInfo?,
        message: String,
        clearBenchmark: Boolean,
    ) {
        if (activeTransfer !== job) return
        activeTransfer = null
        val partial =
            runCatching { UnlimitedSvgLocalInstaller.findPartialResume(rootDir(context)) }.getOrNull()
        mutable.update {
            it.copy(
                installed = installed,
                partialDownload = partial,
                projectorInfo = projectorInfo,
                lastBenchmark = if (clearBenchmark) null else it.lastBenchmark,
                busyVerb = null,
                progressPercent = null,
                speedBytesPerSec = 0L,
                statusNote = null,
                cancelling = false,
                message = message,
                failed = false,
            )
        }
    }

    internal fun finishTransferError(
        context: Context,
        job: UnlimitedSvgTransferJob,
        message: String,
        wasCancelled: Boolean,
    ) {
        if (activeTransfer !== job) return
        activeTransfer = null
        val partial =
            runCatching { UnlimitedSvgLocalInstaller.findPartialResume(rootDir(context)) }.getOrNull()
        mutable.update {
            it.copy(
                partialDownload = partial,
                busyVerb = null,
                progressPercent = null,
                speedBytesPerSec = 0L,
                statusNote = null,
                cancelling = false,
                message = message,
                failed = !wasCancelled,
            )
        }
    }

    fun startVerifyAndTestLoad(
        context: Context,
        computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
    ) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        val bundle = currentInstalled(app)
        if (bundle == null) {
            mutable.update {
                it.copy(
                    message = "Download or import Unlimited-SVG GGUF + mmproj first.",
                    failed = true,
                )
            }
            return
        }
        mutable.update {
            it.copy(
                busyVerb = "Verifying",
                progressPercent = 0,
                doneBytes = 0L,
                totalBytes = bundle.totalBytes,
                speedBytesPerSec = 0L,
                statusNote = null,
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        scope.launch {
            var lastPct = -1
            try {
                UnlimitedSvgLocalInstaller.verifyInstalled(bundle) { done, total ->
                    val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                    if (pct != lastPct) {
                        lastPct = pct
                        mutable.update { it.copy(progressPercent = pct, doneBytes = done, totalBytes = total) }
                    }
                }
                if (UnlimitedSvgLocalRuntime.available()) {
                    mutable.update { it.copy(busyVerb = "Loading JNI", progressPercent = null) }
                    val health = UnlimitedSvgLocalRuntime.verifyRuntimeLoad(bundle, computeMode, app.cacheDir)
                    val loadSec = String.format("%.1f", health.projectorLoadMs / 1000.0)
                    val pctTag =
                        if (health.gpuOffloadPct > 0.5) "${health.gpuOffloadPct.toInt()}% GPU · " else ""
                    val backendDesc =
                        when (health.backend) {
                            "VULKAN" ->
                                "Vulkan (${health.tier.lowercase()}) · ${health.layersOffloaded}/${health.layersTotal} layers ($pctTag${health.gpuModelMiB.toInt()} MiB GPU)"
                            "OPENCL" ->
                                "Adreno OpenCL (${health.tier.lowercase()}) · ${health.layersOffloaded}/${health.layersTotal} layers ($pctTag${health.gpuModelMiB.toInt()} MiB GPU)"
                            else -> {
                                val variantShort = health.cpuVariant.removePrefix("libggml-cpu-").removeSuffix(".so")
                                "CPU $variantShort (${health.threads} Big cores)"
                            }
                        }
                    val cacheLabel = if (health.projectorCached) "warm" else "auto-freed"
                    val reasonSuffix =
                        health.planReason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                    mutable.update {
                        it.copy(
                            installed = bundle,
                            gpuCrashGuardActive = UnlimitedSvgLocalRuntime.isGpuCrashGuardActive(app.cacheDir),
                            busyVerb = null,
                            progressPercent = null,
                            message =
                                "JNI OK · $backendDesc · vision ${health.projectorDtype} on ${health.visionBackend} (${loadSec}s, $cacheLabel)$reasonSuffix.",
                            failed = false,
                        )
                    }
                } else {
                    mutable.update {
                        it.copy(
                            installed = bundle,
                            busyVerb = null,
                            progressPercent = null,
                            message = "GGUF files verified, but this device cannot execute ARM64 JNI.",
                            failed = true,
                        )
                    }
                }
            } catch (e: Exception) {
                mutable.update {
                    it.copy(
                        busyVerb = null,
                        progressPercent = null,
                        message = e.message?.take(220) ?: "JNI verification failed.",
                        failed = true,
                    )
                }
            }
        }
    }

    /** Runs the real on-device 3-stage benchmark (Vision ms · Prefill tok/s · MoE Decode tok/s). */
    fun startBenchmark(context: Context, computeMode: UnlimitedSvgComputeMode) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        val bundle = currentInstalled(app)
        if (bundle == null) {
            mutable.update {
                it.copy(message = "Download or import Unlimited-SVG before benchmarking.", failed = true)
            }
            return
        }
        mutable.update {
            it.copy(
                busyVerb = "Benchmarking",
                progressPercent = null,
                doneBytes = 0L,
                totalBytes = 0L,
                speedBytesPerSec = 0L,
                statusNote = null,
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        scope.launch {
            try {
                val res = UnlimitedSvgLocalRuntime.runBenchmark(bundle, computeMode, app.cacheDir)
                val visMs = if (res.visionOnlyMs > 1.0) res.visionOnlyMs else res.visionEncodeMs
                val visSec = String.format("%.2f", visMs / 1000.0)
                val decTps = String.format("%.1f", res.decodeTokPerSec)
                val preTps =
                    if (res.llmPrefillTokPerSec > 0.5) String.format("%.0f", res.llmPrefillTokPerSec)
                    else String.format("%.1f", res.prefillTokPerSec)
                val gpuInfo =
                    if (res.gpuDevice.isNotBlank() && (res.backend != "CPU" || res.visionBackend.contains("GPU", ignoreCase = true))) {
                        " (${res.gpuDevice})"
                    } else ""
                val offloadInfo =
                    if (res.backend != "CPU" && res.gpuOffloadPct > 0.5) " · ${res.gpuOffloadPct.toInt()}% GPU" else ""
                mutable.update {
                    it.copy(
                        lastBenchmark = res,
                        gpuCrashGuardActive = UnlimitedSvgLocalRuntime.isGpuCrashGuardActive(app.cacheDir),
                        busyVerb = null,
                        message =
                            "Bench OK · ${res.shortBackendLabel}$gpuInfo$offloadInfo · Vision ${visSec}s (${res.visionBackend}) · Prefill $preTps tok/s · MoE Decode $decTps tok/s.",
                        failed = false,
                    )
                }
            } catch (e: Exception) {
                mutable.update {
                    it.copy(
                        busyVerb = null,
                        message = e.message?.take(220) ?: "On-device benchmark failed.",
                        failed = true,
                    )
                }
            }
        }
    }

    fun removeModel(context: Context) {
        if (state.value.busy || activeTransfer != null) return
        val app = context.applicationContext
        mutable.update {
            it.copy(
                busyVerb = "Removing",
                progressPercent = null,
                cancelling = false,
                message = null,
                failed = false,
            )
        }
        scope.launch {
            try {
                UnlimitedSvgLocalRuntime.releaseAndWait()
                UnlimitedSvgLocalInstaller.removeAll(rootDir(app))
                UnlimitedSvgLocalInstaller.discardPartialResume(rootDir(app))
                mutable.update {
                    it.copy(
                        installed = null,
                        partialDownload = null,
                        projectorInfo = null,
                        lastBenchmark = null,
                        busyVerb = null,
                        message = "Removed on-device Unlimited-SVG model files.",
                        failed = false,
                    )
                }
            } catch (e: Exception) {
                mutable.update {
                    it.copy(
                        busyVerb = null,
                        message = e.message?.take(220) ?: "Could not remove Unlimited-SVG files.",
                        failed = true,
                    )
                }
            }
        }
    }

    fun cancelActive() {
        val job = activeTransfer ?: return
        cancelTransfer(job.id)
    }

    internal fun cancelTransfer(id: String) {
        val job = activeTransfer?.takeIf { it.id == id } ?: return
        mutable.update { if (it.busy) it.copy(cancelling = true) else it }
        job.cancel()
    }

    internal fun openCancelableDocument(
        resolver: ContentResolver,
        uri: Uri,
        cancellation: D3DocumentCancellation,
    ): InputStream {
        val raw =
            checkNotNull(resolver.openInputStream(uri)) {
                "Cannot open selected GGUF file from storage."
            }
        val owned = D3OwnedDocumentStream(raw)
        cancellation.attach(owned)
        return object : InputStream() {
            override fun read(): Int {
                val b = ByteArray(1)
                return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (cancellation.isCancelled()) throw CancellationException("Import cancelled")
                return owned.read(b, off, len)
            }

            override fun close() {
                try {
                    owned.close()
                } finally {
                    cancellation.detach(owned)
                }
            }
        }
    }

    private fun queryDisplayNameAndSize(
        resolver: ContentResolver,
        uri: Uri,
        fallbackName: String,
    ): Pair<String, Long> =
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        val name =
                            if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } else null
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                        (name ?: fallbackName) to size
                    } else {
                        fallbackName to -1L
                    }
                } ?: (fallbackName to -1L)
        }.getOrElse { fallbackName to -1L }
}
