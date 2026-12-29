package com.sal7one.heartheditor

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import java.io.Closeable

/** One focus request for one playback; listeners are delivered on the main thread. */
internal class CraftVideoAudioFocus private constructor(
    private val audioManager: AudioManager,
    private val request: AudioFocusRequest,
) : Closeable {
    private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        // Focus cleanup must not prevent the playback/session from stopping.
        runCatching { audioManager.abandonAudioFocusRequest(request) }
    }

    companion object {
        /** Returns null when the platform cannot grant focus immediately. */
        fun acquire(context: Context, onLoss: () -> Unit): CraftVideoAudioFocus? {
            val manager = context.getSystemService(AudioManager::class.java) ?: return null
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener({ change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                    ) onLoss()
                }, Handler(Looper.getMainLooper()))
                .build()
            return if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
                CraftVideoAudioFocus(manager, request)
            else null
        }
    }
}
