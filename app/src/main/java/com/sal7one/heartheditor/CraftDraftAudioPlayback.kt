package com.sal7one.heartheditor

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.hearth.craft.CraftEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val CRAFT_AUDIO_TICKS_PER_SECOND = 254_016_000_000L

/** Integer conversion; FilmCraft's mixer takes sequence-rate sample indices rather than ticks. */
internal fun craftAudioSampleAtTick(tick: Long, sampleRate: Int): Long {
    require(tick >= 0 && sampleRate in 8_000..192_000)
    val whole = tick / CRAFT_AUDIO_TICKS_PER_SECOND
    val remainder = tick % CRAFT_AUDIO_TICKS_PER_SECOND
    return Math.addExact(
        Math.multiplyExact(whole, sampleRate.toLong()),
        remainder * sampleRate.toLong() / CRAFT_AUDIO_TICKS_PER_SECOND,
    )
}

/**
 * Plays at most ten seconds of the native FilmCraft draft mix. [draftJson] must be a frozen copy
 * of one selected clip's validated gain draft. [stillCurrent] must reject any session, selection,
 * revision or draft-generation change; the owner cancels this job when one occurs. Cancellation
 * is cooperative: a running native mix or AudioTrack write is allowed to return first.
 *
 * The experimental audition plays the complete sequence mix, not the selected clip in isolation.
 * Runtime behavior and preview/export parity remain unverified on a device.
 */
internal suspend fun playCraftGainDraft(
    engine: CraftEngine,
    draftJson: String,
    revision: ULong,
    startTick: Long,
    endTick: Long,
    sampleRate: Int,
    stillCurrent: suspend () -> Boolean,
) = withContext(Dispatchers.IO) {
    val start = craftAudioSampleAtTick(startTick, sampleRate)
    val end = craftAudioSampleAtTick(endTick, sampleRate)
    require(end > start && end - start <= sampleRate.toLong() * 10L) {
        "Choose an audition range of at most ten seconds"
    }
    suspend fun checkCurrent() {
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) throw CancellationException("The audio draft changed")
    }
    checkCurrent()
    val minimum = AudioTrack.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_FLOAT,
    )
    require(minimum > 0) { "Audio output does not support this sample rate" }
    val blockFrames = (sampleRate / 50).coerceIn(1, 2_400)
    val bufferBytes = maxOf(minimum, blockFrames * 8 * 3)
    require(bufferBytes <= 4 * 1024 * 1024) { "Audio output buffer is too large" }
    val track = AudioTrack.Builder()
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
        .setBufferSizeInBytes(bufferBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
    var audition: dev.hearth.craft.CraftGainAudition? = null
    try {
        check(track.state == AudioTrack.STATE_INITIALIZED) { "Audio output could not start" }
        checkCurrent()
        val opened = engine.gainAudition(draftJson, revision, start, end)
        audition = opened
        checkCurrent()
        track.play()
        var cursor = start
        while (cursor < end) {
            checkCurrent()
            val frames = minOf(blockFrames.toLong(), end - cursor).toInt()
            val chunk = opened.mixNext(frames)
            check(chunk.sampleRate == sampleRate && chunk.frames == frames) {
                "The sequence audio format changed; review again"
            }
            checkCurrent()
            val samples = FloatArray(frames * 2)
            ByteBuffer.wrap(chunk.bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples)
            var offset = 0
            while (offset < samples.size) {
                checkCurrent()
                val written = track.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "Audio output stopped" }
                offset += written
            }
            cursor += frames
        }
        // A blocking write only queues samples. Keep the track alive until the hardware plays them.
        val drainDeadline = android.os.SystemClock.elapsedRealtime() +
            (end - start) * 1_000L / sampleRate + 5_000L
        while (track.playbackHeadPosition.toLong().and(0xffff_ffffL) < end - start) {
            checkCurrent()
            check(track.playState == AudioTrack.PLAYSTATE_PLAYING &&
                android.os.SystemClock.elapsedRealtime() < drainDeadline) {
                "Audio output did not finish"
            }
            delay(10)
        }
    } finally {
        // Stop queued audio immediately on cancellation or focus loss; native cleanup can wait.
        runCatching { track.pause() }
        runCatching { track.flush() }
        try {
            withContext(NonCancellable) { audition?.closeAndAwait() }
        } finally {
            track.release()
        }
    }
}
