package com.sal7one.heartheditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.exifinterface.media.ExifInterface
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.SequenceClipKind
import dev.hearth.editor.core.TimelineSequencePlan
import dev.hearth.editor.core.timelineSequencePlan
import dev.hearth.nativecore.AudioClipInput
import dev.hearth.nativecore.JniVideoSequencePort
import dev.hearth.nativecore.MediaProgress
import dev.hearth.nativecore.SequenceCanvas
import dev.hearth.nativecore.SequenceSegment
import dev.hearth.nativecore.SequenceSegmentKind
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * Renders the saved V1 sequence (video ranges and held stills) plus the optional A1 clip once, as
 * the single artifact used for both preview and export. Synchronous: call on a worker.
 *
 * The canvas is the first video clip's size, frame rate and audio rate. Each still is decoded,
 * EXIF-oriented, fitted and centred on an opaque black canvas-sized frame here, so the native
 * renderer receives exact opaque RGBA8888 and no Android colour state crosses the ABI.
 */
internal class VideoSequenceRenderer(context: Context, private val store: ProjectStore) {
    private val renderDirectory = File(context.applicationContext.cacheDir, "video-trim")

    fun render(
        project: EditorProject,
        isCancelled: () -> Boolean = { false },
        onProgress: (Double) -> Unit = {},
    ): RenderedVideoTrim {
        check(BuildConfig.VIDEO_TRIM_AVAILABLE) { "Video rendering is unavailable in this build" }
        checkCancelled(isCancelled)
        val plan = project.timelineSequencePlan()
        val canvas = canvasFor(project, plan)
        check(renderDirectory.isDirectory || renderDirectory.mkdirs()) {
            "Cannot create video render storage"
        }
        val output = File(renderDirectory, "${UUID.randomUUID()}.mp4")
        val stills = mutableListOf<File>()
        try {
            val segments =
                plan.clips.map { clip ->
                    checkCancelled(isCancelled)
                    val source = store.assetFile(project, clip.asset)
                    when (clip.kind) {
                        SequenceClipKind.VIDEO ->
                            SequenceSegment(
                                SequenceSegmentKind.VIDEO,
                                source.absolutePath,
                                clip.inUs,
                                clip.outUs,
                            )
                        SequenceClipKind.STILL -> {
                            val frame = File(renderDirectory, "still-${UUID.randomUUID()}.rgba")
                            stills += frame
                            writeStillFrame(source, frame, canvas)
                            SequenceSegment(
                                SequenceSegmentKind.STILL_RGBA,
                                frame.absolutePath,
                                0,
                                clip.durationUs,
                                canvas.width,
                                canvas.height,
                            )
                        }
                    }
                }
            val audio =
                plan.audio?.let {
                    AudioClipInput(
                        store.assetFile(project, it.asset).absolutePath,
                        it.inUs,
                        it.outUs,
                        it.startUs,
                    )
                }
            var lastPercent = -1
            val result =
                JniVideoSequencePort()
                    .render(
                        segments,
                        canvas,
                        output.absolutePath,
                        audio,
                        MediaProgress { fraction ->
                            if (isCancelled()) false
                            else {
                                if (fraction.isFinite()) {
                                    val percent = (fraction.coerceIn(0.0, 1.0) * 100).toInt()
                                    if (percent > lastPercent) {
                                        lastPercent = percent
                                        onProgress(percent / 100.0)
                                    }
                                }
                                !isCancelled()
                            }
                        },
                    )
            if (result.status == 4)
                throw CancellationException(result.error ?: "Timeline render cancelled")
            if (!result.isSuccess)
                error(result.error ?: "Native timeline render failed (${result.status})")
            checkCancelled(isCancelled)
            check(output.isFile && output.length() > 0) { "Timeline render produced no output" }
            return RenderedVideoTrim(project, output)
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            stills.forEach { it.delete() }
        }
    }

    /** The first video clip's geometry, whole frame rate and audio rate; 1280×720@30 otherwise. */
    private fun canvasFor(project: EditorProject, plan: TimelineSequencePlan): SequenceCanvas {
        val first =
            plan.clips.firstOrNull { it.kind == SequenceClipKind.VIDEO }
                ?: return SequenceCanvas(1280, 720, 30, 1, 48_000)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(store.assetFile(project, first.asset).absolutePath)
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val video =
                formats.firstOrNull {
                    it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: error("Cannot read the first video clip's format")
            val width = video.getInteger(MediaFormat.KEY_WIDTH)
            val height = video.getInteger(MediaFormat.KEY_HEIGHT)
            check(width in 16..1920 && height in 16..1080 && width % 2 == 0 && height % 2 == 0) {
                "The first video clip's size is not supported for timeline rendering"
            }
            val fps =
                if (!video.containsKey(MediaFormat.KEY_FRAME_RATE)) 30
                else
                    runCatching { video.getInteger(MediaFormat.KEY_FRAME_RATE) }
                        .getOrElse { Math.round(video.getFloat(MediaFormat.KEY_FRAME_RATE)) }
            val rate =
                formats
                    .firstOrNull {
                        it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                    }
                    ?.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ?.takeIf { it == 44_100 || it == 48_000 } ?: 48_000
            return SequenceCanvas(width, height, fps.coerceIn(1, 60), 1, rate)
        } finally {
            extractor.release()
        }
    }

    /** Writes [canvas]-sized opaque RGBA8888: the oriented photo fitted, centred, over black. */
    private fun writeStillFrame(source: File, target: File, canvas: SequenceCanvas) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Cannot decode a still photo" }
        var sample = 1
        while (
            bounds.outWidth / (sample * 2) >= canvas.width * 2 ||
                bounds.outHeight / (sample * 2) >= canvas.height * 2
        ) sample *= 2
        val decoded =
            BitmapFactory.decodeFile(
                source.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            ) ?: error("Cannot decode a still photo")
        val oriented = orient(decoded, source.absolutePath)
        val frame = Bitmap.createBitmap(canvas.width, canvas.height, Bitmap.Config.ARGB_8888)
        try {
            val scale =
                minOf(
                    canvas.width.toFloat() / oriented.width,
                    canvas.height.toFloat() / oriented.height,
                )
            val drawnWidth = oriented.width * scale
            val drawnHeight = oriented.height * scale
            val left = (canvas.width - drawnWidth) / 2f
            val top = (canvas.height - drawnHeight) / 2f
            Canvas(frame).apply {
                drawColor(Color.BLACK)
                drawBitmap(
                    oriented,
                    null,
                    RectF(left, top, left + drawnWidth, top + drawnHeight),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
            }
            // ARGB_8888 memory is R, G, B, A bytes; the frame is opaque, so this is straight RGBA.
            val bytes = ByteBuffer.allocate(frame.byteCount)
            frame.copyPixelsToBuffer(bytes)
            check(bytes.position() == canvas.width * canvas.height * 4) {
                "Unexpected still frame layout"
            }
            target.outputStream().use { it.write(bytes.array(), 0, bytes.position()) }
        } finally {
            frame.recycle()
            if (oriented !== decoded) oriented.recycle()
            decoded.recycle()
        }
    }

    private fun orient(bitmap: Bitmap, path: String): Bitmap {
        val matrix = Matrix()
        when (
            ExifInterface(path)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("Timeline render cancelled")
    }
}
