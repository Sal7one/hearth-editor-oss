package dev.hearth.core.ai.models

import android.graphics.BitmapFactory
import kotlin.math.floor
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val D3_MAX_VIDEO_FRAMES = 32
private const val D3_MAX_SOURCE_FRAMES = 300_000
private const val D3_MAX_FRAME_PIXELS = 200_704L
private const val D3_MAX_FRAME_BYTES = 2 * 1024 * 1024
private const val D3_MAX_TOTAL_BYTES = 16 * 1024 * 1024
private const val D3_MAX_VIDEO_US = 300_000_000L

/** Actual decoded frame, not the requested seek time; indices are source-frame indices. */
class D3VideoFrameInput(val sourceFrameIndex: Int, val presentationTimeUs: Long, val encodedImage: ByteArray)

/** The checkpoint's sampled indices before repeating a final odd frame. */
class D3VideoSamplingPlan internal constructor(
    val sourceFrameCount: Int,
    val sourceFps: Double,
    indices: List<Int>,
) {
    private val stored = indices.toIntArray()
    val indices: List<Int> get() = stored.toList()

    /** Checkpoint processor timing, distinct from a decoder's actual presentation timestamps. */
    fun checkpointTemporalPairSeconds(): List<Double> {
        val padded = if (stored.size % 2 == 0) stored.toList() else stored.toList() + stored.last()
        return padded.chunked(2).map { (left, right) ->
            (left / sourceFps + right / sourceFps) / 2.0
        }
    }
}

/**
 * Equivalent selection formula to pinned d3_runtime.py video_sample_indices for bounded CFR input:
 * floor(duration * 2), clamp to 4..32 and source length, then evenly distribute with ties-to-even.
 * The caller must have independently established frame count, CFR and FPS; VFR is not assumed CFR.
 */
fun d3VideoSamplingPlan(sourceFrameCount: Int, sourceFps: Double, constantFrameRate: Boolean): D3VideoSamplingPlan? {
    if (!constantFrameRate || sourceFrameCount !in 1..D3_MAX_SOURCE_FRAMES || !sourceFps.isFinite() ||
        sourceFps !in 0.1..1000.0 || sourceFrameCount / sourceFps > 300.0) return null
    val count = floor(sourceFrameCount / sourceFps * 2.0).toInt().coerceIn(4, D3_MAX_VIDEO_FRAMES).coerceAtMost(sourceFrameCount)
    val indices = if (count == 1) listOf(0) else {
        val step = (sourceFrameCount - 1).toDouble() / (count - 1).toDouble()
        List(count) { i ->
            val sample = if (i == count - 1) (sourceFrameCount - 1).toDouble() else i.toDouble() * step
            Math.rint(sample).toInt()
        }
    }
    return D3VideoSamplingPlan(sourceFrameCount, sourceFps, indices)
}

/** Frozen bytes and source positions; image content is never included in toString(). */
class D3PreparedVideo internal constructor(
    val sourceFrameCount: Int,
    val sourceFps: Double,
    val width: Int,
    val height: Int,
    frames: List<D3PreparedVideoFrame>,
) {
    private val frames = frames.map { D3PreparedVideoFrame(it.sourceFrameIndex, it.presentationTimeUs, it.bytes.copyOf()) }
    val frameCount: Int get() = frames.size
    fun sourceIndex(index: Int): Int = frames[index].sourceFrameIndex
    fun presentationTimeUs(index: Int): Long = frames[index].presentationTimeUs
    fun encodedFrame(index: Int): ByteArray = frames[index].bytes.copyOf()
    override fun toString(): String = "D3PreparedVideo(frameCount=$frameCount)"
}

internal class D3PreparedVideoFrame(val sourceFrameIndex: Int, val presentationTimeUs: Long, val bytes: ByteArray)

/**
 * Check and snapshot already-decoded local frames off main; never opens a URI or sends model input.
 * The caller must keep the input list, frame metadata and byte arrays unchanged until this
 * suspend function returns. Once prepared, the video owns independent copies.
 * These frames are not interpreted as independent images. A future video adapter must encode their
 * paired timestamps/temporal patches and prove parity before consuming this value.
 */
suspend fun prepareD3VideoFrames(plan: D3VideoSamplingPlan, input: List<D3VideoFrameInput>): D3PreparedVideo =
    withContext(Dispatchers.IO) {
        val wanted = plan.indices
        require(wanted.isNotEmpty() && wanted.size <= D3_MAX_VIDEO_FRAMES && input.size == wanted.size)
        var expectedWidth = 0
        var expectedHeight = 0
        var lastTime = -1L
        var totalBytes = 0L
        val frozen = ArrayList<D3PreparedVideoFrame>(wanted.size + 1)
        input.forEachIndexed { i, frame ->
            currentCoroutineContext().ensureActive()
            require(frame.sourceFrameIndex == wanted[i]) { "Frame does not match the D3 source sampling plan" }
            require(frame.presentationTimeUs in 0..D3_MAX_VIDEO_US && frame.presentationTimeUs > lastTime) {
                "Frames need actual, ordered presentation timestamps"
            }
            // The checkpoint represents video timing by index/FPS, not an arbitrary PTS list.
            // Fail closed if that representation would materially change the decoded timing.
            val checkpointUs = (frame.sourceFrameIndex / plan.sourceFps * 1_000_000.0).roundToLong()
            val toleranceUs = minOf(10_000L, maxOf(100L, (100_000.0 / plan.sourceFps).toLong()))
            require(abs(frame.presentationTimeUs - checkpointUs) <= toleranceUs) {
                "Decoded timestamps cannot be represented by the checkpoint's constant-FPS timing"
            }
            require(frame.encodedImage.size in 1..D3_MAX_FRAME_BYTES) { "Video frame is too large" }
            val bytes = frame.encodedImage.copyOf()
            totalBytes += bytes.size
            require(totalBytes <= D3_MAX_TOTAL_BYTES) { "Video frames exceed the total byte limit" }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val pixels = bounds.outWidth.toLong() * bounds.outHeight
            require(bounds.outMimeType in setOf("image/png", "image/jpeg") && bounds.outWidth > 0 && bounds.outHeight > 0 &&
                bounds.outWidth % 32 == 0 && bounds.outHeight % 32 == 0 && pixels in 4096L..D3_MAX_FRAME_PIXELS) {
                "Video frames need a prevalidated 32-pixel grid between 4,096 and 200,704 pixels"
            }
            if (i == 0) { expectedWidth = bounds.outWidth; expectedHeight = bounds.outHeight }
            require(bounds.outWidth == expectedWidth && bounds.outHeight == expectedHeight) { "Video frame dimensions changed" }
            frozen += D3PreparedVideoFrame(frame.sourceFrameIndex, frame.presentationTimeUs, bytes)
            lastTime = frame.presentationTimeUs
        }
        if (frozen.size % 2 != 0) {
            require(totalBytes + frozen.last().bytes.size <= D3_MAX_TOTAL_BYTES) { "Video frames exceed the total byte limit" }
            // Original D3 repeats both the image and source index of a final odd frame.
            frozen += frozen.last()
        }
        D3PreparedVideo(plan.sourceFrameCount, plan.sourceFps, expectedWidth, expectedHeight, frozen.toList())
    }

/** A video must never be silently sent through the still-image pathway. */
fun requireD3VideoRuntime(): Nothing =
    throw UnsupportedOperationException("D3 video inference is not available until temporal encoding and native parity are verified")

// Source-level gate: change only after the documented temporal, decision and device parity checks.
private const val D3_VIDEO_PARITY_VERIFIED = false
internal fun ensureD3VideoRuntime() {
    if (!D3_VIDEO_PARITY_VERIFIED) requireD3VideoRuntime()
}
