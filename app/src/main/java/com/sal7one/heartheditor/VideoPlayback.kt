package com.sal7one.heartheditor

import android.media.MediaPlayer
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

/**
 * Small app-owned transport; VideoView reports actual playback position, never precise frame
 * identity.
 */
internal class VideoPlaybackState {
    private var player: VideoView? = null
    private var mediaPlayer: MediaPlayer? = null
    private var requestedUs = 0L
    private var seeking = false
    private var queuedSeekMs: Int? = null
    private var playAfterSeek = false
    var ready by mutableStateOf(false)
        private set

    var playing by mutableStateOf(false)
        private set

    fun attach(view: VideoView) {
        mediaPlayer?.setOnSeekCompleteListener(null)
        mediaPlayer = null
        player = view
        ready = false
        playing = false
        seeking = false
        queuedSeekMs = null
        playAfterSeek = false
    }

    fun prepared(view: VideoView, media: MediaPlayer, autoplay: Boolean) {
        if (player !== view) return
        mediaPlayer = media
        media.setOnSeekCompleteListener { completed ->
            if (player !== view || mediaPlayer !== completed) return@setOnSeekCompleteListener
            val next = queuedSeekMs
            queuedSeekMs = null
            if (next != null) {
                requestSeek(view, next)
            } else {
                seeking = false
                if (playAfterSeek) {
                    playAfterSeek = false
                    view.start()
                    playing = true
                }
            }
        }
        ready = true
        seek(requestedUs)
        if (autoplay) {
            if (seeking) playAfterSeek = true
            else {
                view.start()
                playing = true
            }
        }
    }

    fun seek(timeUs: Long) {
        requestedUs = timeUs.coerceAtLeast(0)
        if (ready)
            player?.let { view ->
                val targetMs =
                    (requestedUs / 1000)
                        .coerceAtMost(view.duration.coerceAtLeast(0).toLong())
                        .toInt()
                if (!seeking && targetMs == view.currentPosition) return@let
                if (seeking) queuedSeekMs = targetMs else requestSeek(view, targetMs)
            }
    }

    private fun requestSeek(view: VideoView, targetMs: Int) {
        seeking = true
        // VideoView.seekTo uses sync-frame seeking, which can show the previous clip when a
        // rendered sequence has few keyframes. The prepared MediaPlayer can decode the closest
        // frame while paused; its seek-complete callback gates Play above.
        mediaPlayer?.seekTo(targetMs.toLong(), MediaPlayer.SEEK_CLOSEST) ?: view.seekTo(targetMs)
    }

    fun pause() {
        playAfterSeek = false
        player?.pause()
        playing = false
    }

    fun toggle() {
        if (!ready) return
        player?.let { view ->
            if (view.isPlaying) pause()
            else if (playAfterSeek) playAfterSeek = false
            else if (seeking) playAfterSeek = true
            else {
                view.start()
                playing = true
            }
        }
    }

    fun completed(view: VideoView) {
        if (player === view) playing = false
    }

    fun detach(view: VideoView) {
        if (player === view) {
            mediaPlayer?.setOnSeekCompleteListener(null)
            mediaPlayer = null
            player = null
            ready = false
            playing = false
            seeking = false
            queuedSeekMs = null
            playAfterSeek = false
        }
    }
}

/** A separate player per path prevents an old source from surviving a new render. */
@Composable
internal fun VideoArtifactPlayer(
    path: String,
    autoplay: Boolean,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
    playback: VideoPlaybackState = remember { VideoPlaybackState() },
    onPosition: (Long) -> Unit = {},
) {
    key(path) {
        val context = LocalContext.current
        val reportError by rememberUpdatedState(onError)
        val reportPosition by rememberUpdatedState(onPosition)
        val player =
            remember(path) {
                VideoView(context).apply {
                    playback.attach(this)
                    setOnPreparedListener { playback.prepared(this, it, autoplay) }
                    setOnCompletionListener { playback.completed(this) }
                    setOnErrorListener { _, what, extra ->
                        playback.detach(this)
                        reportError(context.getString(R.string.video_playback_failed, what, extra))
                        true
                    }
                    setVideoPath(path)
                }
            }
        DisposableEffect(player) {
            onDispose {
                playback.detach(player)
                player.stopPlayback()
                player.setOnPreparedListener(null)
                player.setOnErrorListener(null)
                player.setOnCompletionListener(null)
            }
        }
        LaunchedEffect(player) {
            while (true) {
                if (player.isPlaying) reportPosition(player.currentPosition.toLong() * 1000)
                delay(100)
            }
        }
        AndroidView(
            factory = { player },
            modifier = modifier.background(androidx.compose.ui.graphics.Color.Black),
        )
    }
}
