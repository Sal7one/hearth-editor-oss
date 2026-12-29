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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Started only by a user action in AI settings. Owns file I/O even when the activity leaves. */
internal class AiModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var transfer: AiModelTransfer? = null
    private var updates: Job? = null
    private var locks: ModelTransferEnvironment? = null
    private var terminalError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(TRANSFER_ID)
        if (intent?.action == CANCEL) {
            if (id != null) AiModelDownloads.cancel(id)
            if (transfer == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (transfer != null) return START_NOT_STICKY
        val work = AiModelDownloads.active?.takeIf { it.id == id }
        if (work == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "AI model downloads", NotificationManager.IMPORTANCE_LOW)
            )
            startForeground(
                RUNNING_NOTIFICATION, running(work, requireNotNull(AiModelDownloads.state.value.progress)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            notifications.cancel(RESULT_NOTIFICATION)
        } catch (_: RuntimeException) {
            AiModelDownloads.finish(this, work, null, "Android refused the foreground model operation. Try again from AI models.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        transfer = work
        locks = ModelTransferEnvironment.acquire(applicationContext, "AiModelTransfer")
        updates = scope.launch {
            var last = Long.MIN_VALUE
            var previous: AiModelProgress? = null
            AiModelDownloads.state.collect { state ->
                val progress = state.progress ?: return@collect
                if (progress == previous) return@collect
                val now = SystemClock.elapsedRealtime()
                if (previous == null || progress.cancelling || progress.percent == 100 || now - last >= 500) {
                    previous = progress
                    last = now
                    runCatching { notifications.notify(RUNNING_NOTIFICATION, running(work, progress)) }
                }
            }
        }
        scope.launch {
            val (found, error) = withContext(Dispatchers.IO) {
                val failure = try {
                    installAiModel(
                        context = applicationContext,
                        transfer = work,
                        waitForNetwork = { onWait ->
                            ModelTransferEnvironment.waitForInternet(
                                context = applicationContext,
                                isCancelled = work::isCancelled,
                                onStatus = onWait,
                            )
                        },
                        onStatus = { p ->
                            val pct = if (p.totalBytes > 0L) ((p.doneBytes * 100L) / p.totalBytes).toInt().coerceIn(0, 100) else null
                            AiModelDownloads.progress(
                                percent = pct,
                                doneBytes = p.doneBytes,
                                totalBytes = p.totalBytes,
                                speedBytesPerSec = p.speedBytesPerSec,
                                statusNote = p.statusNote,
                            )
                        },
                    ) { done, total ->
                        if (total > 0) AiModelDownloads.progress(
                            percent = (done * 100 / total).toInt().coerceIn(0, 100),
                            doneBytes = done,
                            totalBytes = total,
                        )
                    }
                    null
                } catch (error: Exception) {
                    if (work.isCancelled()) {
                        if (work.input == AiModelInput.Download) "Download paused — progress saved. Tap Resume anytime."
                        else "Model operation cancelled."
                    } else error.message?.take(220) ?: "The model operation failed."
                } catch (_: OutOfMemoryError) {
                    "The model operation ran out of memory."
                }
                AiModelDownloads.presence(applicationContext) to failure
            }
            val outcome = terminalError ?: error
            if (transfer === work) {
                updates?.cancel()
                transfer = null
                locks?.close()
                locks = null
                if (terminalError == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    if (outcome == null || !work.isCancelled()) {
                        runCatching {
                            notifications.notify(RESULT_NOTIFICATION, notification()
                                .setContentTitle(work.backend.label)
                                .setContentText(if (outcome == null) "Installed and verified" else "Download paused · open AI models to resume")
                                .setAutoCancel(true)
                                .build())
                        }
                    }
                    stopSelf()
                }
            }
            AiModelDownloads.finish(applicationContext, work, found, outcome)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        interrupt("Android paused the model operation at its background time limit. Retry in AI models.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        interrupt("Download paused — progress saved. Open AI models to resume.")
        locks?.close()
        locks = null
        // Keep admission occupied until the provider returns and its staging files are cleaned up.
        super.onDestroy()
    }

    private fun interrupt(message: String) {
        val work = transfer ?: return
        if (terminalError == null) terminalError = message
        updates?.cancel()
        AiModelDownloads.cancel(work.id)
    }

    private fun notification(): Notification.Builder =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java).setAction(OPEN_AI_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))

    private fun running(work: AiModelTransfer, progress: AiModelProgress): Notification {
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, AiModelDownloadService::class.java)
                .setAction(CANCEL).putExtra(TRANSFER_ID, work.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val doneMb = progress.doneBytes / 1_000_000L
        val totalMb = progress.totalBytes / 1_000_000L
        val rateText =
            ModelTransferEnvironment.formatRateAndEta(
                progress.doneBytes,
                progress.totalBytes,
                progress.speedBytesPerSec,
            )
        val text = when {
            progress.cancelling -> "Pausing & saving progress…"
            !progress.statusNote.isNullOrBlank() -> {
                val mbPart = if (totalMb > 0) " · $doneMb / $totalMb MB" else ""
                "${progress.statusNote}$mbPart"
            }
            progress.percent == null -> "${progress.verb}…"
            progress.percent == 100 -> "Verifying & publishing…"
            totalMb > 0 -> {
                val ratePart = if (rateText.isNotEmpty()) " · $rateText" else ""
                "${progress.percent}% · $doneMb / $totalMb MB$ratePart"
            }
            else -> "${progress.verb} · ${progress.percent}%"
        }
        val actionLabel = if (work.input == AiModelInput.Download) "Pause" else "Cancel"
        return notification().setContentTitle(work.backend.label)
            .setContentText(text)
            .setOngoing(true)
            .setProgress(100, progress.percent ?: 0, progress.percent == null || progress.cancelling || !progress.statusNote.isNullOrBlank() || progress.percent == 100)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (!progress.cancelling) addAction(Notification.Action.Builder(null, actionLabel, cancel).build())
            }
            .build()
    }

    companion object {
        internal const val OPEN_AI_SETTINGS = "com.sal7one.heartheditor.action.OPEN_AI_SETTINGS"
        internal const val TRANSFER_ID = "ai_model_transfer"
        private const val CANCEL = "com.sal7one.heartheditor.action.CANCEL_MODEL_TRANSFER"
        private const val CHANNEL = "ai_model_downloads"
        private const val RUNNING_NOTIFICATION = 7351
        private const val RESULT_NOTIFICATION = 7352
    }
}
