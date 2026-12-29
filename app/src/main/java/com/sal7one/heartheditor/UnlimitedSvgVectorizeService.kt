package com.sal7one.heartheditor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal data class SvgVectorizeNotificationState(
    val active: Boolean = false,
    val title: String = "Vectorizing photo",
    val subtitle: String = "Preparing on-device SVG trace…",
    val tokens: Int = 0,
    val targetTokens: Int = 0,
    val elements: Int = 0,
    val tokPerSec: Double = 0.0,
    val pausing: Boolean = false,
    val showPauseAction: Boolean = true,
    val completionTitle: String? = null,
    val completionBody: String? = null,
)

/**
 * Process-wide hub coordinating active long-running [CraftViewModel] jobs (Unlimited-SVG tracing /
 * continuation and heavy photo/video exports) with [UnlimitedSvgVectorizeService] so leaving the
 * app or locking the screen keeps the CPU awake (`PARTIAL_WAKE_LOCK`) and elevates Hearth Editor
 * to Foreground Service priority until the result is safely saved.
 */
internal object UnlimitedSvgVectorizeHost {
    val state = MutableStateFlow(SvgVectorizeNotificationState())
    @Volatile var onPauseAndSave: (() -> Unit)? = null
    @Volatile var onCancel: (() -> Unit)? = null

    fun start(
        context: Context,
        title: String,
        targetTokens: Int,
        subtitle: String = "Encoding image & tracing SVG on-device…",
        showPauseAction: Boolean = true,
        pauseAndSave: (() -> Unit)? = null,
        cancel: (() -> Unit)? = null,
    ) {
        onPauseAndSave = pauseAndSave
        onCancel = cancel
        state.value =
            SvgVectorizeNotificationState(
                active = true,
                title = title,
                subtitle = subtitle,
                tokens = 0,
                targetTokens = targetTokens,
                elements = 0,
                tokPerSec = 0.0,
                pausing = false,
                showPauseAction = showPauseAction && pauseAndSave != null,
                completionTitle = null,
                completionBody = null,
            )
        runCatching {
            val intent = Intent(context.applicationContext, UnlimitedSvgVectorizeService::class.java)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }
    }

    fun update(
        subtitle: String? = null,
        tokens: Int? = null,
        targetTokens: Int? = null,
        elements: Int? = null,
        tokPerSec: Double? = null,
        pausing: Boolean? = null,
    ) {
        val cur = state.value
        if (!cur.active) return
        state.value =
            cur.copy(
                subtitle = subtitle ?: cur.subtitle,
                tokens = tokens ?: cur.tokens,
                targetTokens = targetTokens ?: cur.targetTokens,
                elements = elements ?: cur.elements,
                tokPerSec = tokPerSec ?: cur.tokPerSec,
                pausing = pausing ?: cur.pausing,
            )
    }

    fun finish(
        context: Context,
        completionTitle: String? = null,
        completionBody: String? = null,
    ) {
        val wasActive = state.value.active
        onPauseAndSave = null
        onCancel = null
        // Deliver terminal state + completion message directly through StateFlow so the running
        // foreground service stops cleanly WITHOUT risking Android 12+ BackgroundServiceStartNotAllowedException.
        state.value =
            SvgVectorizeNotificationState(
                active = false,
                completionTitle = completionTitle,
                completionBody = completionBody,
            )
        if (!wasActive && completionTitle == null) return
        runCatching {
            val intent =
                Intent(context.applicationContext, UnlimitedSvgVectorizeService::class.java).apply {
                    action = UnlimitedSvgVectorizeService.ACTION_STOP
                    if (!completionTitle.isNullOrBlank()) {
                        putExtra(UnlimitedSvgVectorizeService.EXTRA_RESULT_TITLE, completionTitle)
                        putExtra(UnlimitedSvgVectorizeService.EXTRA_RESULT_BODY, completionBody.orEmpty())
                    }
                }
            context.applicationContext.startService(intent)
        }
    }
}

/**
 * Foreground service (`dataSync`) keeping long-running Unlimited-SVG tracing, continuations, and
 * exports alive when the user switches apps or locks the phone. Displays live token/path progress
 * with 1-tap **Pause & Save** and **Cancel** actions and holds a bounded `PARTIAL_WAKE_LOCK` + `WifiLock`.
 */
internal class UnlimitedSvgVectorizeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var collector: Job? = null
    private var locks: ModelTransferEnvironment? = null
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                "Hearth Editor active work",
                NotificationManager.IMPORTANCE_LOW,
            )
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_SAVE -> {
                UnlimitedSvgVectorizeHost.update(
                    subtitle = "Pausing & saving SVG layer…",
                    pausing = true,
                )
                UnlimitedSvgVectorizeHost.onPauseAndSave?.invoke()
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                UnlimitedSvgVectorizeHost.onCancel?.invoke()
                stopCleanly(null, null)
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                val resTitle = intent.getStringExtra(EXTRA_RESULT_TITLE)
                    ?: UnlimitedSvgVectorizeHost.state.value.completionTitle
                val resBody = intent.getStringExtra(EXTRA_RESULT_BODY)
                    ?: UnlimitedSvgVectorizeHost.state.value.completionBody
                stopCleanly(resTitle, resBody)
                return START_NOT_STICKY
            }
        }

        val current = UnlimitedSvgVectorizeHost.state.value
        // Always satisfy startForegroundService() contract before stopping, even if finish() won the race.
        if (!inForeground) {
            try {
                ensureChannel()
                startForeground(
                    RUNNING_NOTIFICATION,
                    buildRunningNotification(current),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                notifications.cancel(RESULT_NOTIFICATION)
                inForeground = true
            } catch (_: RuntimeException) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }

        if (!current.active) {
            stopCleanly(current.completionTitle, current.completionBody)
            return START_NOT_STICKY
        }

        if (locks == null) {
            locks = ModelTransferEnvironment.acquire(applicationContext, "UnlimitedSvgVectorize")
        }

        if (collector == null) {
            collector =
                scope.launch {
                    var lastMs = Long.MIN_VALUE
                    var lastKey = ""
                    UnlimitedSvgVectorizeHost.state.collect { st ->
                        if (!st.active) {
                            stopCleanly(st.completionTitle, st.completionBody)
                            return@collect
                        }
                        val now = SystemClock.elapsedRealtime()
                        val key = "${st.title}|${st.subtitle}|${st.tokens}|${st.elements}|${st.pausing}"
                        if (key == lastKey) return@collect
                        if (st.pausing || now - lastMs >= 650L) {
                            lastMs = now
                            lastKey = key
                            runCatching {
                                notifications.notify(RUNNING_NOTIFICATION, buildRunningNotification(st))
                            }
                        }
                    }
                }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ dataSync FGS time limit safeguard: pause cleanly so the layer & checkpoint save!
        UnlimitedSvgVectorizeHost.onPauseAndSave?.invoke()
        stopCleanly("Work paused & saved", "Saved progress safely — open Hearth Editor to continue.")
    }

    override fun onDestroy() {
        collector?.cancel()
        collector = null
        locks?.close()
        locks = null
        scope.cancel()
        super.onDestroy()
    }

    private fun stopCleanly(resultTitle: String?, resultBody: String?) {
        collector?.cancel()
        collector = null
        locks?.close()
        locks = null
        if (inForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            inForeground = false
        }
        if (!resultTitle.isNullOrBlank()) {
            runCatching {
                ensureChannel()
                notifications.notify(
                    RESULT_NOTIFICATION,
                    buildResultNotification(resultTitle, resultBody.orEmpty()),
                )
            }
        }
        stopSelf()
    }

    private fun buildRunningNotification(st: SvgVectorizeNotificationState): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                401,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val pauseIntent =
            PendingIntent.getService(
                this,
                402,
                Intent(this, UnlimitedSvgVectorizeService::class.java).setAction(ACTION_PAUSE_SAVE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val cancelIntent =
            PendingIntent.getService(
                this,
                403,
                Intent(this, UnlimitedSvgVectorizeService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val statsText =
            if (st.tokens > 0) {
                val speed = if (st.tokPerSec > 0.5) " · ${String.format("%.1f", st.tokPerSec)} tok/s" else ""
                val target = if (st.targetTokens > 0) " / ${st.targetTokens}" else ""
                "${st.tokens}$target tok · ${st.elements} paths$speed"
            } else {
                st.subtitle
            }
        val builder =
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(st.title)
                .setContentText(statsText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openIntent)
        if (st.targetTokens > 0 && st.tokens > 0) {
            builder.setProgress(st.targetTokens, st.tokens.coerceAtMost(st.targetTokens), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        if (st.showPauseAction && st.elements > 0 && !st.pausing) {
            builder.addAction(
                Notification.Action.Builder(null, "Pause & Save", pauseIntent).build()
            )
        }
        if (UnlimitedSvgVectorizeHost.onCancel != null) {
            builder.addAction(
                Notification.Action.Builder(null, "Cancel", cancelIntent).build()
            )
        }
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    private fun buildResultNotification(title: String, body: String): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                404,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val CHANNEL = "hearth-svg-vectorize"
        private const val RUNNING_NOTIFICATION = 4010
        private const val RESULT_NOTIFICATION = 4011
        const val ACTION_PAUSE_SAVE = "com.sal7one.heartheditor.action.SVG_VECTORIZE_PAUSE_SAVE"
        const val ACTION_CANCEL = "com.sal7one.heartheditor.action.SVG_VECTORIZE_CANCEL"
        const val ACTION_STOP = "com.sal7one.heartheditor.action.SVG_VECTORIZE_STOP"
        const val EXTRA_RESULT_TITLE = "result_title"
        const val EXTRA_RESULT_BODY = "result_body"
    }
}
