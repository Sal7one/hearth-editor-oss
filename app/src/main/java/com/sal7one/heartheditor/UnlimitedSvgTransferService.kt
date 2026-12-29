package com.sal7one.heartheditor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import dev.hearth.core.ai.models.UnlimitedSvgLocalInstaller
import dev.hearth.core.ai.models.UnlimitedSvgLocalModel
import dev.hearth.core.ai.models.UnlimitedSvgLocalRuntime
import java.io.File
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Foreground Service (`dataSync`) owning long-running Unlimited-SVG model downloads
 * (2.5-4.0 GB with HTTP Range resume), custom GGUF imports, and on-device Q8_0 vision
 * quantization. Keeps `PARTIAL_WAKE_LOCK` + `WifiLock` active so leaving the app or locking
 * the screen never cuts off the transfer, and preserves 100% of partial bytes on pause/timeout.
 */
internal class UnlimitedSvgTransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var activeJob: UnlimitedSvgTransferJob? = null
    private var updates: Job? = null
    private var locks: ModelTransferEnvironment? = null
    private var terminalError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(TRANSFER_ID)
        if (intent?.action == ACTION_CANCEL) {
            if (id != null) UnlimitedSvgLocalStore.cancelTransfer(id)
            else UnlimitedSvgLocalStore.cancelActive()
            if (activeJob == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (activeJob != null) return START_NOT_STICKY

        val job = UnlimitedSvgLocalStore.activeTransfer?.takeIf { it.id == id }
        if (job == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "AI model downloads", NotificationManager.IMPORTANCE_LOW)
            )
            startForeground(
                RUNNING_NOTIFICATION,
                buildRunningNotification(job, UnlimitedSvgLocalStore.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            notifications.cancel(RESULT_NOTIFICATION)
        } catch (_: RuntimeException) {
            UnlimitedSvgLocalStore.finishTransferError(
                applicationContext,
                job,
                "Android refused the background download service. Re-open AI models and tap Resume.",
                wasCancelled = false,
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }

        activeJob = job
        locks = ModelTransferEnvironment.acquire(applicationContext, "UnlimitedSvgTransfer")

        updates =
            scope.launch {
                var lastUpdateMs = Long.MIN_VALUE
                var lastText = ""
                var lastPct: Int? = null
                UnlimitedSvgLocalStore.state.collect { st ->
                    if (!st.busy) return@collect
                    val now = SystemClock.elapsedRealtime()
                    val textKey = "${st.busyVerb}|${st.progressPercent}|${st.statusNote}|${st.cancelling}"
                    if (textKey == lastText && st.progressPercent == lastPct) return@collect
                    if (st.cancelling || st.progressPercent == 100 || now - lastUpdateMs >= 450L) {
                        lastUpdateMs = now
                        lastText = textKey
                        lastPct = st.progressPercent
                        runCatching {
                            notifications.notify(RUNNING_NOTIFICATION, buildRunningNotification(job, st))
                        }
                    }
                }
            }

        scope.launch {
            var successTitle: String? = null
            var successBody: String? = null
            var errorMessage: String? = null
            var wasCancelled = false

            withContext(Dispatchers.IO) {
                try {
                    when (val op = job.operation) {
                        is SvgTransferOp.DownloadPinned -> {
                            val bundle =
                                UnlimitedSvgLocalInstaller.downloadPinned(
                                    privateRoot = UnlimitedSvgLocalStore.rootDir(applicationContext),
                                    profile = op.profile,
                                    cancellation = job.downloadCancel,
                                    waitForNetwork = { onWait ->
                                        ModelTransferEnvironment.waitForInternet(
                                            context = applicationContext,
                                            isCancelled = job::isCancelled,
                                            onStatus = onWait,
                                        )
                                    },
                                ) { p ->
                                    val pct =
                                        if (p.totalBytes > 0L) {
                                            ((p.doneBytes * 100L) / p.totalBytes).toInt().coerceIn(0, 100)
                                        } else null
                                    UnlimitedSvgLocalStore.reportTransferProgress(
                                        job = job,
                                        percent = pct,
                                        doneBytes = p.doneBytes,
                                        totalBytes = p.totalBytes,
                                        speedBytesPerSec = p.speedBytesPerSec,
                                        statusNote = p.statusNote,
                                    )
                                }
                            val projInfo = UnlimitedSvgLocalRuntime.inspectProjector(bundle.projectorFile)
                            op.onInstalled()
                            val msg =
                                "On-device Unlimited-SVG (${bundle.shortModelLabel}) downloaded & SHA-256 verified."
                            UnlimitedSvgLocalStore.finishTransferSuccess(
                                context = applicationContext,
                                job = job,
                                installed = bundle,
                                projectorInfo = projInfo,
                                message = msg,
                                clearBenchmark = true,
                            )
                            successTitle = "Unlimited-SVG (${bundle.shortModelLabel})"
                            successBody = "Downloaded and SHA-256 verified"
                        }

                        is SvgTransferOp.ImportCustom -> {
                            val resolver = applicationContext.contentResolver
                            val bundle =
                                UnlimitedSvgLocalInstaller.importCustom(
                                    privateRoot = UnlimitedSvgLocalStore.rootDir(applicationContext),
                                    modelDisplayName = op.modelName,
                                    modelExpectedBytes = op.modelSize,
                                    openModel = {
                                        UnlimitedSvgLocalStore.openCancelableDocument(
                                            resolver,
                                            op.modelUri,
                                            job.docCancel,
                                        )
                                    },
                                    projectorDisplayName = op.projectorName,
                                    projectorExpectedBytes = op.projectorSize,
                                    openProjector = {
                                        UnlimitedSvgLocalStore.openCancelableDocument(
                                            resolver,
                                            op.projectorUri,
                                            job.docCancel,
                                        )
                                    },
                                    cancelled = job.docCancel::isCancelled,
                                ) { done, total ->
                                    val pct =
                                        if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100)
                                        else null
                                    UnlimitedSvgLocalStore.reportTransferProgress(
                                        job = job,
                                        percent = pct,
                                        doneBytes = done,
                                        totalBytes = total,
                                        speedBytesPerSec = 0L,
                                        statusNote = null,
                                    )
                                }
                            val projInfo = UnlimitedSvgLocalRuntime.inspectProjector(bundle.projectorFile)
                            op.onInstalled()
                            val msg =
                                "Imported ${bundle.modelDisplayName} + ${bundle.projectorDisplayName} for on-device JNI."
                            UnlimitedSvgLocalStore.finishTransferSuccess(
                                context = applicationContext,
                                job = job,
                                installed = bundle,
                                projectorInfo = projInfo,
                                message = msg,
                                clearBenchmark = true,
                            )
                            successTitle = "Unlimited-SVG"
                            successBody = "Custom GGUF bundle imported"
                        }

                        is SvgTransferOp.DownloadPremadeVisionQ8 -> {
                            UnlimitedSvgLocalRuntime.releaseAndWait()
                            val updated =
                                UnlimitedSvgLocalInstaller.upgradeProjectorToPremadeQ8(
                                    privateRoot = UnlimitedSvgLocalStore.rootDir(applicationContext),
                                    bundle = op.bundle,
                                    cancellation = job.downloadCancel,
                                    waitForNetwork = { onWait ->
                                        ModelTransferEnvironment.waitForInternet(
                                            context = applicationContext,
                                            isCancelled = job::isCancelled,
                                            onStatus = onWait,
                                        )
                                    },
                                ) { p ->
                                    val pct =
                                        if (p.totalBytes > 0L) {
                                            ((p.doneBytes * 100L) / p.totalBytes).toInt().coerceIn(0, 100)
                                        } else null
                                    UnlimitedSvgLocalStore.reportTransferProgress(
                                        job = job,
                                        percent = pct,
                                        doneBytes = p.doneBytes,
                                        totalBytes = p.totalBytes,
                                        speedBytesPerSec = p.speedBytesPerSec,
                                        statusNote = p.statusNote,
                                    )
                                }
                            val projInfo = UnlimitedSvgLocalRuntime.inspectProjector(updated.projectorFile)
                            val oldMb = op.bundle.projectorBytes / 1_000_000L
                            val newMb = updated.projectorBytes / 1_000_000L
                            val savedMb = (oldMb - newMb).coerceAtLeast(0L)
                            val msg =
                                "Updated to premade Vision Q8_0 ($oldMb MB → $newMb MB · saved $savedMb MB · SHA-256 verified)."
                            UnlimitedSvgLocalStore.finishTransferSuccess(
                                context = applicationContext,
                                job = job,
                                installed = updated,
                                projectorInfo = projInfo,
                                message = msg,
                                clearBenchmark = true,
                            )
                            successTitle = "Unlimited-SVG Vision Q8_0"
                            successBody = "$newMb MB premade Q8_0 verified"
                        }
                    }
                } catch (e: Exception) {
                    wasCancelled = job.isCancelled() || e is CancellationException
                    errorMessage =
                        terminalError
                            ?: if (wasCancelled) {
                                if (job.operation is SvgTransferOp.DownloadPinned ||
                                    job.operation is SvgTransferOp.DownloadPremadeVisionQ8
                                ) {
                                    "Download paused — progress saved. Tap Resume anytime."
                                } else {
                                    "Unlimited-SVG operation cancelled."
                                }
                            } else {
                                e.message?.take(220) ?: "Unlimited-SVG transfer failed. Tap Resume to continue."
                            }
                } catch (_: OutOfMemoryError) {
                    errorMessage = "Ran out of memory during Unlimited-SVG transfer."
                }
            }

            if (errorMessage != null) {
                UnlimitedSvgLocalStore.finishTransferError(
                    context = applicationContext,
                    job = job,
                    message = errorMessage!!,
                    wasCancelled = wasCancelled && terminalError == null,
                )
            }

            if (activeJob === job) {
                updates?.cancel()
                activeJob = null
                locks?.close()
                locks = null
                if (terminalError == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    if (successTitle != null) {
                        runCatching {
                            notifications.notify(
                                RESULT_NOTIFICATION,
                                baseNotification()
                                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                                    .setContentTitle(successTitle)
                                    .setContentText(successBody)
                                    .setAutoCancel(true)
                                    .build(),
                            )
                        }
                    } else if (errorMessage != null && !wasCancelled) {
                        runCatching {
                            notifications.notify(
                                RESULT_NOTIFICATION,
                                baseNotification()
                                    .setContentTitle("Unlimited-SVG")
                                    .setContentText("Download paused · open AI models to resume")
                                    .setAutoCancel(true)
                                    .build(),
                            )
                        }
                    }
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        interrupt("Android paused background sync at its time limit — progress saved. Open AI models to resume.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        interrupt("Download paused — progress saved. Open AI models to resume.")
        locks?.close()
        locks = null
        super.onDestroy()
    }

    private fun interrupt(message: String) {
        val job = activeJob ?: return
        if (terminalError == null) terminalError = message
        updates?.cancel()
        UnlimitedSvgLocalStore.cancelTransfer(job.id)
    }

    private fun baseNotification(): Notification.Builder =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    2,
                    Intent(this, MainActivity::class.java)
                        .setAction(AiModelDownloadService.OPEN_AI_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )

    private fun buildRunningNotification(
        job: UnlimitedSvgTransferJob,
        state: UnlimitedSvgLocalState,
    ): Notification {
        val title =
            when (val op = job.operation) {
                is SvgTransferOp.DownloadPinned -> "Unlimited-SVG · ${op.profile.shortLabel}"
                is SvgTransferOp.ImportCustom -> "Importing Unlimited-SVG"
                is SvgTransferOp.DownloadPremadeVisionQ8 -> "Unlimited-SVG · Vision Q8_0"
            }
        val cancelActionLabel =
            if (job.operation is SvgTransferOp.DownloadPinned ||
                job.operation is SvgTransferOp.DownloadPremadeVisionQ8
            ) "Pause" else "Cancel"
        val cancelIntent =
            PendingIntent.getService(
                this,
                3,
                Intent(this, UnlimitedSvgTransferService::class.java)
                    .setAction(ACTION_CANCEL)
                    .putExtra(TRANSFER_ID, job.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        val doneMb = state.doneBytes / 1_000_000L
        val totalMb = state.totalBytes / 1_000_000L
        val pct = state.progressPercent
        val rateText =
            ModelTransferEnvironment.formatRateAndEta(
                state.doneBytes,
                state.totalBytes,
                state.speedBytesPerSec,
            )
        val text =
            when {
                state.cancelling -> "Pausing & saving progress…"
                !state.statusNote.isNullOrBlank() -> {
                    val mbPart = if (totalMb > 0) " · $doneMb / $totalMb MB" else ""
                    "${state.statusNote}$mbPart"
                }
                pct != null && totalMb > 0 -> {
                    val ratePart = if (rateText.isNotEmpty()) " · $rateText" else ""
                    "$pct% · $doneMb / $totalMb MB$ratePart"
                }
                pct != null -> "${state.busyVerb ?: "Working"} · $pct%"
                else -> "${state.busyVerb ?: "Working"}…"
            }

        val indeterminate =
            pct == null || state.cancelling || !state.statusNote.isNullOrBlank() || pct == 100
        return baseNotification()
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setProgress(100, pct ?: 0, indeterminate)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                if (!state.cancelling) {
                    addAction(Notification.Action.Builder(null, cancelActionLabel, cancelIntent).build())
                }
            }
            .build()
    }

    companion object {
        internal const val TRANSFER_ID = "svg_model_transfer"
        private const val ACTION_CANCEL = "com.sal7one.heartheditor.action.CANCEL_SVG_TRANSFER"
        private const val CHANNEL = "ai_model_downloads"
        private const val RUNNING_NOTIFICATION = 7361
        private const val RESULT_NOTIFICATION = 7362
    }
}
