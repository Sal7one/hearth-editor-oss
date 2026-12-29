package dev.hearth.core.ai.models

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Disabled research sampler: a caller-owned, immutable, app-private staged file only.
 * It keeps one no-follow descriptor for both passes, decodes output frames (not extractor packets)
 * twice, records actual output PTS and refuses
 * unsupported layouts. Color conversion and codec behavior are not yet reference/device proven.
 * Pathname replacement cannot switch the held inode; concurrent writes to it remain unsupported
 * even though the content is hashed between passes. Parent directories must be app-owned.
 * This is not registered in the editor or the D3 runtime.
 */
internal object D3LocalVideoSampler {
    private const val MAX_SOURCE_BYTES = 32L * 1024 * 1024
    private const val MAX_DURATION_US = 300_000_000L
    private const val MAX_FRAMES = 300_000
    private const val MAX_FRAME_PIXELS = 200_704L
    private const val DEQUEUE_US = 10_000L
    private const val STALL_NS = 10_000_000_000L
    private const val PASS_NS = 180_000_000_000L
    private val singleFlight = Mutex()

    suspend fun sample(source: File): D3PreparedVideo = withContext(Dispatchers.IO) { singleFlight.withLock {
        openD3Descriptor(source.absolutePath).use { descriptor ->
        val fd = descriptor.fileDescriptor
        val stat = Os.fstat(fd)
        require(OsConstants.S_ISREG(stat.st_mode)) { "Choose an immutable local video file" }
        val size = stat.st_size
        require(size in 1..MAX_SOURCE_BYTES) { "Video exceeds the local sampling limit" }
        val digest = sourceDigest(fd, size)
        val scan = decode(fd, size, null, null)
        require(sourceDigest(fd, size).contentEquals(digest)) {
            "Video changed during sampling"
        }
        require(scan.pts.size >= 8) { "Too few decoded frames to establish timing" }
        val span = scan.pts.last() - scan.pts.first()
        require(span > 0)
        val fps = (scan.pts.size - 1) * 1_000_000.0 / span
        require(fps.isFinite() && fps in 0.1..1000.0 && abs(fps - scan.declaredFps) / fps <= .002) {
            "Video frame rate cannot be established"
        }
        // This is an observed timing check, not proof that arbitrary containers are CFR.
        val toleranceUs = minOf(10_000L, maxOf(100L, (100_000.0 / fps).toLong()))
        scan.pts.forEachIndexed { index, pts ->
            require(abs(pts - (index / fps * 1_000_000.0).roundToLong()) <= toleranceUs) {
                "Variable or offset frame timing is unsupported"
            }
        }
        val plan = requireNotNull(d3VideoSamplingPlan(scan.pts.size, fps, constantFrameRate = true)) {
            "Video duration or frame rate is unsupported"
        }
        val selected = decode(fd, size, plan.indices.toSet(), scan.pts)
        require(sourceDigest(fd, size).contentEquals(digest) && selected.pts == scan.pts &&
            selected.width == scan.width && selected.height == scan.height && selected.declaredFps == scan.declaredFps) {
            "Video changed during sampling"
        }
        val byIndex = selected.frames.associateBy { it.sourceFrameIndex }
        val ordered = plan.indices.map { requireNotNull(byIndex[it]) { "Could not decode the requested frame" } }
        prepareD3VideoFrames(plan, ordered)
        }
    } }

    private data class Decoded(
        val pts: List<Long>, val width: Int, val height: Int, val declaredFps: Double,
        val frames: List<D3VideoFrameInput>,
    )

    internal suspend fun sourceDigest(fd: FileDescriptor, expectedSize: Long): ByteArray {
        val context = currentCoroutineContext()
        require(expectedSize in 1..MAX_SOURCE_BYTES)
        val stat = Os.fstat(fd)
        require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size == expectedSize)
        val digest = MessageDigest.getInstance("SHA-256")
        var read = 0L
        val buffer = ByteArray(64 * 1024)
        while (read < expectedSize) {
            context.ensureActive()
            val count = Os.pread(fd, buffer, 0, minOf(buffer.size.toLong(), expectedSize - read).toInt(), read)
            require(count > 0) { "Video changed during sampling" }
            read += count
            digest.update(buffer, 0, count)
        }
        require(Os.fstat(fd).st_size == expectedSize)
        return digest.digest()
    }

    private suspend fun decode(source: FileDescriptor, size: Long, wanted: Set<Int>?, expectedPts: List<Long>?): Decoded {
        val context = currentCoroutineContext()
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val pts = ArrayList<Long>()
        val frames = ArrayList<D3VideoFrameInput>()
        var totalBytes = 0L
        try {
            extractor.setDataSource(source, 0, size)
            val videoTracks = (0 until extractor.trackCount).filter {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            require(videoTracks.size == 1) { "Choose a video with exactly one video track" }
            val track = videoTracks.single()
            val format = extractor.getTrackFormat(track)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            require(width > 0 && height > 0 && width % 32 == 0 && height % 32 == 0 &&
                width.toLong() * height in 4096..MAX_FRAME_PIXELS) { "Video dimensions are unsupported without resizing" }
            require(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0) {
                "Rotated video is not yet supported"
            }
            require(format.containsKey(MediaFormat.KEY_DURATION) && format.getLong(MediaFormat.KEY_DURATION) in 1..MAX_DURATION_US)
            require(format.containsKey(MediaFormat.KEY_FRAME_RATE)) { "Video frame rate is missing" }
            val declaredFps = format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
            require(declaredFps in 1.0..1000.0)
            requireColor(format)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            extractor.selectTrack(track)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var inputDone = false
            var outputDone = false
            val info = MediaCodec.BufferInfo()
            val started = System.nanoTime()
            var progress = started
            while (!outputDone) {
                context.ensureActive()
                val now = System.nanoTime()
                check(now - started <= PASS_NS && now - progress <= STALL_NS) { "Video decoder did not finish in time" }
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(DEQUEUE_US)
                    if (inputIndex >= 0) {
                        val buffer = requireNotNull(decoder.getInputBuffer(inputIndex))
                        buffer.clear()
                        val read = extractor.readSampleData(buffer, 0)
                        if (read < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            require((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) == 0) { "Encrypted video is unsupported" }
                            require(read <= buffer.capacity() && extractor.sampleTime >= 0)
                            decoder.queueInputBuffer(inputIndex, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        progress = System.nanoTime()
                    }
                }
                when (val output = decoder.dequeueOutputBuffer(info, DEQUEUE_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { requireColor(decoder.outputFormat); progress = System.nanoTime() }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (output >= 0) {
                        try {
                            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                val index = pts.size
                                require(index < MAX_FRAMES && info.presentationTimeUs in 0..MAX_DURATION_US &&
                                    (pts.isEmpty() || info.presentationTimeUs > pts.last())) { "Video output timing is unsupported" }
                                if (expectedPts != null) require(index < expectedPts.size && expectedPts[index] == info.presentationTimeUs)
                                val image = requireNotNull(decoder.getOutputImage(output)) { "Decoder does not expose YUV frames" }
                                try {
                                    validateImage(image, width, height)
                                    if (wanted != null && index in wanted) {
                                        val encoded = encodePng(image, width, height)
                                        totalBytes += encoded.size
                                        require(totalBytes <= 16L * 1024 * 1024) { "Sampled frames exceed the byte limit" }
                                        frames += D3VideoFrameInput(index, info.presentationTimeUs, encoded)
                                    }
                                } finally { image.close() }
                                pts += info.presentationTimeUs
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                        } finally { decoder.releaseOutputBuffer(output, false) }
                        progress = System.nanoTime()
                    }
                }
            }
            require(pts.isNotEmpty()) { "Video contains no decodable frames" }
            return Decoded(pts, width, height, declaredFps, frames)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun requireColor(format: MediaFormat) {
        require(format.containsKey(MediaFormat.KEY_COLOR_STANDARD) &&
            format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT709 &&
            format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_LIMITED &&
            format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) && format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == MediaFormat.COLOR_TRANSFER_SDR_VIDEO) {
            "Only explicitly tagged limited-range BT.709 SDR video is supported"
        }
    }

    private fun validateImage(image: Image, width: Int, height: Int) {
        require(image.format == ImageFormat.YUV_420_888 && image.width == width && image.height == height &&
            image.cropRect.left == 0 && image.cropRect.top == 0 && image.cropRect.right == width && image.cropRect.bottom == height &&
            image.planes.size == 3) { "Unsupported decoder image layout" }
    }

    private suspend fun encodePng(image: Image, width: Int, height: Int): ByteArray {
        val context = currentCoroutineContext()
        val planes = image.planes
        fun sample(plane: Image.Plane, x: Int, y: Int): Int {
            val buffer = plane.buffer
            val offset = buffer.position().toLong() + y.toLong() * plane.rowStride + x.toLong() * plane.pixelStride
            require(plane.rowStride > 0 && plane.pixelStride > 0 && offset >= buffer.position() && offset < buffer.limit()) {
                "Unsupported decoder plane stride"
            }
            return buffer.get(offset.toInt()).toInt() and 255
        }
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            if (y % 16 == 0) context.ensureActive()
            for (x in 0 until width) {
                val luma = (sample(planes[0], x, y) - 16).coerceAtLeast(0)
                val cb = sample(planes[1], x / 2, y / 2) - 128
                val cr = sample(planes[2], x / 2, y / 2) - 128
                val r = ((298 * luma + 459 * cr + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * luma - 55 * cb - 136 * cr + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * luma + 541 * cb + 128) shr 8).coerceIn(0, 255)
                pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        try {
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not encode sampled frame" }
            return out.toByteArray().also { require(it.size <= 2 * 1024 * 1024) }
        } finally { bitmap.recycle() }
    }
}
