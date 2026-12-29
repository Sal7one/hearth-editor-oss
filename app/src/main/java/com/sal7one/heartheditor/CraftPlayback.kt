package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import dev.hearth.craft.CraftEngine
import dev.hearth.craft.CraftPreviewCancellation
import java.nio.ByteBuffer
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** AudioTrack only transports Craft's own mixed PCM; video uses the same native document. */
internal suspend fun playCraft(
    engine: CraftEngine,
    start: Long,
    end: Long,
    sampleRate: Int,
    ticksPerFrame: Long? = null,
    replay: PlaybackFrames<Bitmap>? = null,
    onFrame: (Long, Bitmap) -> Unit,
) = withContext(Dispatchers.IO) {
    val audio =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(
                maxOf(
                    AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_STEREO,
                        AudioFormat.ENCODING_PCM_FLOAT,
                    ),
                    sampleRate * 8 * 2 / 5,
                )
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    var completed = false
    try {
        check(audio.state == AudioTrack.STATE_INITIALIZED) { "Audio output could not start" }
        val quality = PlaybackRenderSize(ticksPerFrame)
        var underrunsAtLastWrite = 0
        var reused = 0
        CraftPreviewCancellation(photo = false).use { token ->
            withPlaybackDisplay(Dispatchers.Main.immediate, onFrame, token::cancel) { present ->
                playCraftFrames(
                    start, end, sampleRate, ticksPerFrame,
                    playbackHead = { audio.playbackHeadPosition },
                    writeMix = { first, limit ->
                        streamMix(engine, audio, first, limit, sampleRate)
                        if (BuildConfig.DEBUG) underrunsAtLastWrite = audio.underrunCount
                    },
                    render = { position ->
                        val side = quality.side
                        val cached = replay?.get(position, side)
                        if (cached != null) {
                            reused++
                            cached
                        } else {
                            val began = System.nanoTime()
                            val frame = engine.frame(position, side, token)
                            quality.record(System.nanoTime() - began, maxOf(frame.width, frame.height))
                            replay?.put(position, side, frame, frame.allocationByteCount)
                            frame
                        }
                    },
                    present = present,
                    // In MODE_STREAM stop drains the queued PCM. pause + flush would discard it.
                    stopAfterBuffer = audio::stop,
                )
            }
        }
        completed = true
        if (BuildConfig.DEBUG) {
            android.util.Log.d("CraftTiming", "preview ${quality.timing()} reused=$reused underrunsAtLastWrite=$underrunsAtLastWrite underrunsAtStop=${audio.underrunCount}")
        }
    } finally {
        // playCraftFrames owns the writer and waits for its exit, including on cancellation.
        try {
            if (!completed && audio.state == AudioTrack.STATE_INITIALIZED) {
                audio.pause()
                audio.flush()
            }
        } finally {
            audio.release()
        }
    }
}

private const val TICKS_PER_SECOND = 254_016_000_000L

// Only used for frame intervals up to a second. Divide both factors by 1,000 to avoid overflow.
private fun ticksToNanos(ticks: Long) = ticks * 1_000_000L / (TICKS_PER_SECOND / 1_000L)

/** One pending picture at most. A busy Compose thread should not block the next native render. */
internal suspend fun <Frame> withPlaybackDisplay(
    dispatcher: CoroutineDispatcher,
    onFrame: (Long, Frame) -> Unit,
    cancelRender: () -> Unit,
    play: suspend (present: (Long, Frame) -> Unit) -> Unit,
) = coroutineScope {
    val pending = Channel<Pair<Long, Frame>>(Channel.CONFLATED)
    launch(dispatcher) {
        for ((position, frame) in pending) {
            ensureActive()
            onFrame(position, frame)
        }
    }
    // Cancellation must reach a blocking FilmCraft decoder before the session can be released.
    val interrupt = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { cancelRender() }
    }
    try {
        play { position, frame -> pending.trySend(position to frame) }
    } finally {
        interrupt.cancel()
        pending.close()
    }
}

/**
 * Small native preview frames only. A document refresh replaces the entire instance, so a
 * cancelled decoder finishing late can never populate the next edit's cache. Never recycle
 * evicted frames here because Compose may still be displaying one.
 */
internal class PlaybackFrames<T>(private val maxBytes: Long) {
    private data class Entry<T>(val side: Int, val frame: T, val bytes: Int)
    private val recent = LinkedHashMap<Long, Entry<T>>(16, .75f, true)
    private var bytes = 0L

    @Synchronized
    fun get(tick: Long, side: Int): T? = recent[tick]?.takeIf { it.side >= side }?.frame

    @Synchronized
    fun put(tick: Long, side: Int, frame: T, cost: Int) {
        if (side !in 1..480 || cost <= 0 || cost > maxBytes || (recent[tick]?.side ?: 0) >= side) return
        val old = recent.put(tick, Entry(side, frame, cost))
        bytes += cost.toLong() - (old?.bytes ?: 0)
        val it = recent.values.iterator()
        while (bytes > maxBytes && it.hasNext()) {
            bytes -= it.next().bytes
            it.remove()
        }
    }
}

/** Start with a modest native preview and adapt to render cost. Pause/seek renders independently. */
internal class PlaybackRenderSize(ticksPerFrame: Long?) {
    private val sizes = intArrayOf(960, 640, 480, 360, 256)
    private val actual = IntArray(sizes.size)
    private val count = IntArray(sizes.size)
    private val nanos = LongArray(sizes.size)
    private val budgetNs = ticksToNanos(
        ticksPerFrame?.takeIf { it in 1..TICKS_PER_SECOND } ?: (TICKS_PER_SECOND / 30)
    )
    // A cold full-resolution effect stack can eat the first several frame intervals.
    // Probe at 480px, then climb quickly on devices with spare capacity.
    private var level = 2
    private var bestLevel = 0
    private var probing = true
    private var late = 0
    private var severe = 0
    private var fast = 0
    val side: Int get() = sizes[level]

    fun record(elapsedNs: Long, actualSide: Int = side) {
        count[level]++
        nanos[level] += elapsedNs
        actual[level] = actualSide
        // Native previews never upscale. Skip requests that would produce the exact same
        // picture, e.g. 960 -> 640 on a 640px sequence, and remember the useful upper bound.
        if (actualSide < side) {
            while (level < sizes.lastIndex && actualSide <= sizes[level + 1]) level++
            bestLevel = level
        }
        // A single cold decode should not slash quality. Respond faster when two consecutive
        // renders each cost multiple frame intervals. Recovery is deliberately slower.
        severe = if (elapsedNs >= budgetNs * 2) severe + 1 else 0
        late = if (elapsedNs >= budgetNs * 9 / 10) late + 1 else 0
        fast = if (elapsedNs <= budgetNs / 2) fast + 1 else 0
        if (late >= 3 || severe >= 2) {
            probing = false
            level = minOf(level + (if (severe >= 2) 2 else 1), sizes.lastIndex)
            late = 0
            severe = 0
        } else if (fast >= (if (probing) 6 else 24)) {
            level = maxOf(level - 1, bestLevel)
            fast = 0
        }
    }

    fun timing(): String = sizes.indices.filter { count[it] != 0 }.joinToString(" ") { i ->
        "${sizes[i]}->${actual[i]} frames=${count[i]} avgMs=${nanos[i] / count[i] / 1_000_000L}"
    }
}

/** Prime up to 300 ms so a cold video decoder can share the native engine with the writer. */
internal fun playbackPrimeFrames(remaining: Long, sampleRate: Int, capacity: Int): Int =
    minOf(remaining, playbackStartFrames(remaining, sampleRate) * 3L, capacity.toLong()).toInt()

/** A reopened timeline can retain its last frame without an in-memory playback receipt. */
internal fun playbackStartTick(position: Long, duration: Long, frame: Long?, completed: Boolean, explicitSeek: Boolean): Long {
    if (position < 0 || position >= duration) return 0
    if (explicitSeek) return position
    val lastFrame = frame != null && frame > 0 && position / frame == (duration - 1) / frame
    return if (completed || lastFrame) 0 else position
}

/** The default AudioTrack start threshold is its entire buffer, longer than many timeline tails. */
internal fun playbackStartFrames(remaining: Long, sampleRate: Int): Int =
    minOf(remaining, (sampleRate / 10).coerceIn(1, 48_000).toLong()).toInt()

/** One mix per prime interval. Each engine call takes the same lock as a frame render.
 * Limit to the bridge's 48,000-frame maximum even on high-rate devices. */
internal fun playbackMixFrames(remaining: Long, sampleRate: Int, capacity: Int): Int =
    maxOf(playbackStartFrames(remaining, sampleRate), playbackPrimeFrames(remaining, sampleRate, capacity))
        .coerceAtMost(48_000)

private suspend fun streamMix(
    engine: CraftEngine,
    audio: AudioTrack,
    first: Long,
    limit: Long,
    sampleRate: Int,
) {
    val block = playbackMixFrames(limit - first, sampleRate, audio.bufferSizeInFrames)
    if (block <= 0) return
    val prime = playbackPrimeFrames(limit - first, sampleRate, audio.bufferSizeInFrames)
    if (Build.VERSION.SDK_INT >= 31) {
        audio.setStartThresholdInFrames(prime)
    } else if (limit - first < audio.bufferSizeInFrames) {
        audio.setBufferSizeInFrames((limit - first).toInt())
    }
    var started = false
    var cursor = first
    while (cursor < limit) {
        currentCoroutineContext().ensureActive()
        val frames = minOf(block.toLong(), limit - cursor).toInt()
        val bytes = engine.mix(cursor, frames)
        check(bytes.size == frames * 8) { "Incomplete stereo mix." }
        // FilmCraft already produces Android's interleaved stereo PCM float format.
        // AudioTrack advances the buffer position for each successful partial write.
        val pcm = ByteBuffer.wrap(bytes)
        while (pcm.hasRemaining()) {
            currentCoroutineContext().ensureActive()
            val wrote = audio.write(pcm, pcm.remaining(), AudioTrack.WRITE_NON_BLOCKING)
            check(wrote >= 0) { "The audio output stopped ($wrote)" }
            // Prime before play so the audio sink never starts on an empty stream.
            // A short write can also mean the device buffer is already full.
            val queued = cursor - first + pcm.position() / 8
            if (!started && (wrote == 0 || queued >= prime)) {
                audio.play()
                started = true
            }
            if (wrote == 0) delay(5)
        }
        cursor += frames
    }
}

/**
 * Render at most one picture ahead. Only the unsigned AudioTrack head can release it to the UI.
 * When decoding falls behind, jump to the current frame instead of accumulating a backlog.
 */
internal suspend fun <Frame> playCraftFrames(
    start: Long,
    end: Long,
    sampleRate: Int,
    ticksPerFrame: Long?,
    playbackHead: () -> Int,
    writeMix: suspend CoroutineScope.(first: Long, limit: Long) -> Unit,
    render: suspend (Long) -> Frame,
    nanoTime: () -> Long = System::nanoTime,
    waitMillis: suspend (Long) -> Unit = { delay(it) },
    present: (Long, Frame) -> Unit = { _, _ -> },
    stopAfterBuffer: (() -> Unit)? = null,
) = coroutineScope {
    require(start in 0 until end && sampleRate in 1L..(Long.MAX_VALUE / TICKS_PER_SECOND))
    // Split off whole seconds before multiplying. Floating point can round an exact cut
    // one sample or tick early and repeat the preceding video frame.
    fun sampleAt(tick: Long) = tick / TICKS_PER_SECOND * sampleRate +
        tick % TICKS_PER_SECOND * sampleRate / TICKS_PER_SECOND
    fun ticksAt(samples: Long) = samples / sampleRate * TICKS_PER_SECOND +
        samples % sampleRate * TICKS_PER_SECOND / sampleRate
    val first = sampleAt(start)
    val limit = sampleAt(end)
    val frameTicks = ticksPerFrame?.takeIf { it in 1..TICKS_PER_SECOND }
    val mixer = launch(start = CoroutineStart.UNDISPATCHED) { writeMix(first, limit) }
    try {
        var lastFrame = -1L
        var pending: Pair<Long, Frame>? = null
        var played = 0L
        var lastHead = 0L
        var advancedAt = nanoTime()
        while (isActive) {
            val began = nanoTime()
            // AudioTrack's head is an unsigned 32-bit frame counter and can wrap on long sequences.
            val head = playbackHead().toLong() and 0xffffffffL
            // A transient backwards reading must not look like ~4 billion frames of progress.
            val advanced = head > lastHead || lastHead - head > 0x8000_0000L
            if (advanced) {
                advancedAt = began
                played += (head - lastHead) and 0xffffffffL
                lastHead = head
            }
            if (played >= limit - first) break
            check(began - advancedAt < 10_000_000_000L) { "Audio playback stalled." }
            val position = start + ticksAt(played)
            if (position >= end) break
            val frame = frameTicks?.let { maxOf(start, position - position % it) } ?: position
            val ready = pending
            if (ready != null && ready.first <= position) {
                present(ready.first, ready.second)
                lastFrame = ready.first
                pending = null
            }
            val untilNext = frameTicks?.let { it - position % it } ?: (TICKS_PER_SECOND / 30)
            val untilEnd = end - position
            if (frame > lastFrame) {
                // First frame or missed deadline. Resample the audio clock after a native call
                // before choosing the next picture, even if this render ran over budget.
                val current = render(frame)
                ensureActive()
                present(frame, current)
                lastFrame = frame
                if (frameTicks != null && untilNext < untilEnd) continue
            } else if (pending == null && played > 0 && frameTicks != null && untilNext < untilEnd) {
                // Let the mixer prime before speculative decode competes for the engine lock.
                val target = position + untilNext
                pending = target to render(target)
                continue
            }
            val finalPicture = untilEnd <= untilNext
            // Once the final picture is submitted and the writer is done, send EOS before
            // the mixer asks for more data. stop() resets the head, so keep focus for the
            // remaining PCM duration without publishing any further video positions.
            if (stopAfterBuffer != null && played > 0 && mixer.isCompleted && !mixer.isCancelled &&
                finalPicture && untilEnd <= TICKS_PER_SECOND / 20
            ) {
                stopAfterBuffer()
                val drainNanos = ticksToNanos(untilEnd) - (nanoTime() - began)
                if (drainNanos > 0) waitMillis((drainNanos + 999_999L) / 1_000_000L)
                break
            }
            // AudioTrack can deliver its head in ~20 ms bursts. Avoid adding a full interval
            // to an already stale reading, especially with a picture ready to present.
            val remaining = ticksToNanos(minOf(untilEnd, untilNext)) - (nanoTime() - began)
            val maxWait = if (!advanced || pending != null || finalPicture) 5L else 34L
            waitMillis(((remaining + 999_999L) / 1_000_000L).coerceIn(1L, maxWait))
        }
    } finally {
        mixer.cancel()
    }
}
