package com.sal7one.heartheditor

import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.singleVideoTrimPlan
import dev.hearth.editor.core.withVideoTrim
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real target-device pipeline/VideoView/MediaStore coverage, not a Photo Picker UI test. */
@RunWith(AndroidJUnit4::class)
class VideoTrimJourneyTest {
    @Test
    fun renderPersistPlayAndExportSameArtifact() {
        assumeTrue(BuildConfig.VIDEO_TRIM_AVAILABLE)
        assumeTrue("MediaStore pending publication requires API 29+", Build.VERSION.SDK_INT >= 29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File(context.cacheDir, "trim-journey-${UUID.randomUUID()}.mp4")
        val store = ProjectStore(context)
        val pipeline = VideoTrimPipeline(context, store)
        var importedId: String? = null
        var rendered: RenderedVideoTrim? = null
        var exported: Uri? = null
        try {
            instrumentation.context.assets.open("trim-source.mp4").use { source ->
                fixture.outputStream().use { source.copyTo(it) }
            }
            val original = store.import(Uri.fromFile(fixture), ProjectKind.VIDEO)
            importedId = original.id
            val originalFile = store.assetFile(original, original.singleVideoTrimPlan().asset)
            val sourceHash = sha(originalFile)
            assertEquals(3_000_000L, pipeline.sourceDurationUs(original))
            assertEquals(510_000L, parseVideoSeconds("0.510000"))
            listOf("NaN", "-1", "1e3", "0.0000001", "9223372036854775807").forEach { text ->
                try {
                    parseVideoSeconds(text)
                    fail("Accepted invalid time $text")
                } catch (_: IllegalArgumentException) {}
            }
            val edited = original.withVideoTrim(510_000, 1_730_000, 3_000_000)
            val progress = mutableListOf<Double>()
            val artifact = pipeline.render(edited, onProgress = { progress.add(it) })
            rendered = artifact
            assertTrue(artifact.file.length() > 0)
            assertTrue(progress.isNotEmpty())
            assertTrue(progress.all { it in 0.0..1.0 })

            // Count real decoder output, not packet metadata or nearest-frame retrieval.
            // Source CFR frame indices 16..51 are inside [510000, 1730000).
            val frameTimes = decodeVideoFrameTimes(artifact.file)
            assertEquals("Decoded video frame count", 36, frameTimes.size)
            assertTrue(
                "First decoded frame PTS ${frameTimes.first()}",
                kotlin.math.abs(frameTimes.first()) <= 1L,
            )
            assertTrue(
                "Last decoded frame PTS ${frameTimes.last()}",
                kotlin.math.abs(frameTimes.last() - 1_166_667L) <= 1L,
            )
            assertTrue(
                "Decoded frame PTS must increase",
                frameTimes.zipWithNext().all { (a, b) -> b > a },
            )

            // Stale results cannot overwrite an independently changed document.
            store.save(original.copy(title = "Changed while rendering"))
            try {
                pipeline.commit(original, artifact)
                fail("Committed stale render")
            } catch (_: IllegalStateException) {}
            store.save(original)
            val committed = pipeline.commit(original, artifact)
            assertEquals(committed, store.load(original.id))
            assertEquals(edited.assets, committed.assets)
            assertEquals(edited.tracks, committed.tracks)
            assertEquals(1, committed.videoHistory!!.undo.size)
            // Re-rendering the saved range should not append another edit or undo state.
            assertEquals(committed, pipeline.commit(committed, artifact.copy(project = committed)))
            assertEquals(committed, store.load(original.id))
            assertEquals(510_000L, store.load(original.id).singleVideoTrimPlan().inUs)

            val sourceRetriever = MediaMetadataRetriever()
            val outputRetriever = MediaMetadataRetriever()
            try {
                sourceRetriever.setDataSource(originalFile.absolutePath)
                outputRetriever.setDataSource(artifact.file.absolutePath)
                val duration =
                    outputRetriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!
                        .toLong()
                assertTrue("duration=$duration ms", duration in 1200..1250)
                assertFrameNear(sourceRetriever, 533_333, outputRetriever, 0)
                assertFrameNear(sourceRetriever, 1_700_000, outputRetriever, 1_166_667)
            } finally {
                sourceRetriever.release()
                outputRetriever.release()
            }

            // Android playback is exercised against the exact file later exported.
            val activity =
                instrumentation.startActivitySync(
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            val complete = CountDownLatch(1)
            val playbackError = AtomicReference<String?>(null)
            var video: VideoView? = null
            try {
                instrumentation.runOnMainSync {
                    val player = VideoView(activity)
                    video = player
                    activity.addContentView(player, FrameLayout.LayoutParams(320, 180))
                    player.setOnErrorListener { _, what, extra ->
                        playbackError.set("VideoView error $what/$extra")
                        complete.countDown()
                        true
                    }
                    player.setOnPreparedListener { player.start() }
                    player.setOnCompletionListener { complete.countDown() }
                    player.setVideoPath(artifact.file.absolutePath)
                }
                assertTrue("Playback did not complete", complete.await(20, TimeUnit.SECONDS))
                assertNull(playbackError.get())
            } finally {
                instrumentation.runOnMainSync {
                    video?.stopPlayback()
                    activity.finish()
                }
            }
            exported = pipeline.exportToMediaStore(artifact)
            val publishedBytes =
                context.contentResolver.openInputStream(exported)!!.use { it.readBytes() }
            assertArrayEquals(artifact.file.readBytes(), publishedBytes)
            context.contentResolver
                .query(exported, arrayOf(MediaStore.Video.Media.IS_PENDING), null, null, null)!!
                .use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
            assertArrayEquals(sourceHash, sha(originalFile))
            val cancelled = runCatching { pipeline.render(edited, isCancelled = { true }) }
            assertTrue(cancelled.isFailure)
            val renderDirectory = File(context.cacheDir, "video-trim")
            val filesBeforeCancel = renderDirectory.list()?.toSet().orEmpty()
            var cancelDuringWork = false
            val interrupted = runCatching {
                pipeline.render(
                    edited,
                    isCancelled = { cancelDuringWork },
                    onProgress = {
                        if (it >= 0.15) cancelDuringWork = true
                    },
                )
            }
            assertTrue("Cancellation must occur after work begins", cancelDuringWork)
            assertTrue("Cancelled render must fail", interrupted.isFailure)
            assertTrue(
                "Native cancellation must remain a cancellation in the UI",
                interrupted.exceptionOrNull() is java.util.concurrent.CancellationException,
            )
            assertEquals(
                "Cancelled render left temporary files",
                filesBeforeCancel,
                renderDirectory.list()?.toSet().orEmpty(),
            )
            assertEquals("Cancelled render changed saved project", edited, store.load(original.id))
            assertArrayEquals(sourceHash, sha(originalFile))
        } finally {
            exported?.let { context.contentResolver.delete(it, null, null) }
            rendered?.discard()
            importedId?.let { File(context.filesDir, "projects/$it").deleteRecursively() }
            fixture.delete()
        }
    }

    /**
     * Decode to ByteBuffers with a bounded deadline; a missing final frame must fail the journey.
     */
    private fun decodeVideoFrameTimes(file: File): List<Long> {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var started = false
        try {
            extractor.setDataSource(file.absolutePath)
            val track =
                (0 until extractor.trackCount).firstOrNull {
                    extractor
                        .getTrackFormat(it)
                        .getString(MediaFormat.KEY_MIME)
                        ?.startsWith("video/") == true
                } ?: error("Rendered artifact has no video track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()
            started = true
            val info = MediaCodec.BufferInfo()
            val times = mutableListOf<Long>()
            var inputEnded = false
            var outputEnded = false
            val deadline = SystemClock.elapsedRealtime() + 20_000L
            while (!outputEnded && SystemClock.elapsedRealtime() < deadline) {
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(10_000L)
                    if (index >= 0) {
                        val input = checkNotNull(codec.getInputBuffer(index))
                        input.clear()
                        val bytes = extractor.readSampleData(input, 0)
                        if (bytes < 0) {
                            codec.queueInputBuffer(
                                index,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(index, 0, bytes, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000L)
                if (index >= 0) {
                    try {
                        if (
                            info.size > 0 &&
                                (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            val pixels =
                                checkNotNull(codec.getOutputBuffer(index)) {
                                    "Decoder returned no pixel buffer"
                                }
                            assertTrue("Decoded pixel buffer is empty", pixels.hasRemaining())
                            pixels.get(pixels.position())
                            times.add(info.presentationTimeUs)
                            check(times.size <= 128) { "Unexpectedly long decoded video" }
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                }
            }
            assertTrue("Video decoder did not reach EOS within 20 seconds", outputEnded)
            return times
        } finally {
            if (started) runCatching { decoder?.stop() }
            try {
                decoder?.release()
            } finally {
                extractor.release()
            }
        }
    }

    private fun sha(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun assertFrameNear(
        source: MediaMetadataRetriever,
        sourceTime: Long,
        output: MediaMetadataRetriever,
        outputTime: Long,
    ) {
        val a = source.getFrameAtTime(sourceTime, MediaMetadataRetriever.OPTION_CLOSEST)!!
        val b = output.getFrameAtTime(outputTime, MediaMetadataRetriever.OPTION_CLOSEST)!!
        try {
            assertEquals(a.width, b.width)
            assertEquals(a.height, b.height)
            val count = a.width * a.height
            val x = IntArray(count)
            val y = IntArray(count)
            a.getPixels(x, 0, a.width, 0, 0, a.width, a.height)
            b.getPixels(y, 0, b.width, 0, 0, b.width, b.height)
            var difference = 0L
            for (i in 0 until count) for (shift in intArrayOf(0, 8, 16)) difference +=
                kotlin.math.abs(((x[i] shr shift) and 255) - ((y[i] shr shift) and 255))
            assertTrue(
                "Mean RGB error ${difference.toDouble() / (count * 3)}",
                difference.toDouble() / (count * 3) < 12,
            )
        } finally {
            a.recycle()
            b.recycle()
        }
    }
}
