package com.sal7one.heartheditor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import java.io.Closeable

/**
 * Holds Android `PARTIAL_WAKE_LOCK` + `WifiLock` during foreground model downloads/quantization
 * so locking the screen or switching apps never throttles Wi-Fi or sleeps the CPU mid-transfer,
 * and provides `ConnectivityManager`-backed network-wait recovery for Wi-Fi ↔ 5G handovers.
 */
internal class ModelTransferEnvironment private constructor(
    private val wakeLock: PowerManager.WakeLock?,
    private val wifiLock: WifiManager.WifiLock?,
) : Closeable {
    override fun close() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock.release()
        }
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock.release()
        }
    }

    companion object {
        private const val LOCK_TIMEOUT_MS = 2L * 60L * 60L * 1000L // 2h bounded safety cap

        @Suppress("DEPRECATION")
        fun acquire(context: Context, tag: String): ModelTransferEnvironment {
            val app = context.applicationContext
            val wake =
                runCatching {
                    val pm = app.getSystemService(PowerManager::class.java)
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HearthEditor:$tag")?.apply {
                        setReferenceCounted(false)
                        acquire(LOCK_TIMEOUT_MS)
                    }
                }.getOrNull()
            val wifi =
                runCatching {
                    val wm = app.getSystemService(WifiManager::class.java)
                    val mode =
                        if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    wm?.createWifiLock(mode, "HearthEditor:$tag")?.apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }.getOrNull()
            return ModelTransferEnvironment(wake, wifi)
        }

        fun hasInternet(context: Context): Boolean =
            runCatching {
                val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
                    ?: return true
                val active = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(active) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }.getOrDefault(true)

        /**
         * Waits patiently when connectivity drops (e.g., Wi-Fi <-> 5G switch or elevator tunnel)
         * up to [maxWaitSeconds], polling every 500 ms so cancel/pause responds immediately.
         */
        fun waitForInternet(
            context: Context,
            isCancelled: () -> Boolean,
            onStatus: (String) -> Unit,
            maxWaitSeconds: Int = 120,
        ): Boolean {
            if (hasInternet(context)) return true
            val deadlineNs = System.nanoTime() + maxWaitSeconds * 1_000_000_000L
            onStatus("Waiting for internet…")
            while (System.nanoTime() < deadlineNs) {
                if (isCancelled()) return false
                if (hasInternet(context)) {
                    onStatus("Network restored · resuming…")
                    return true
                }
                try {
                    Thread.sleep(500L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return hasInternet(context)
        }

        fun formatRateAndEta(doneBytes: Long, totalBytes: Long, speedBytesPerSec: Long): String {
            if (speedBytesPerSec <= 1024L) return ""
            val mbps = speedBytesPerSec / 1_000_000.0
            val rate =
                if (mbps >= 1.0) String.format("%.1f MB/s", mbps)
                else "${speedBytesPerSec / 1024L} KB/s"
            val rem = (totalBytes - doneBytes).coerceAtLeast(0L)
            if (totalBytes <= 0L || rem <= 0L) return rate
            val secs = (rem / speedBytesPerSec).coerceAtLeast(1L)
            val eta =
                when {
                    secs < 60L -> "${secs}s left"
                    secs < 3600L -> "${secs / 60L}m ${secs % 60L}s left"
                    else -> "${secs / 3600L}h ${(secs % 3600L) / 60L}m left"
                }
            return "$rate · $eta"
        }
    }
}
