package com.sal7one.heartheditor

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.RecordVideoEdit
import dev.hearth.editor.core.singleVideoTrimPlan
import dev.hearth.editor.core.timelineRenderPlan
import dev.hearth.nativecore.AudioClipInput
import dev.hearth.nativecore.JniVideoTrimPort
import dev.hearth.nativecore.MediaProgress
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CancellationException

/** This artifact, rather than a second render, is used for both playback and export. */
internal data class RenderedVideoTrim(val project: EditorProject, val file: File) {
    fun discard() {
        file.delete()
    }
}

/** Synchronous methods: call on a worker. Android storage never enters the KMP document. */
internal class VideoTrimPipeline(context: Context, private val store: ProjectStore) {
    private val context = context.applicationContext
    private val renderDirectory = File(this.context.cacheDir, "video-trim")

    fun sourceDurationUs(project: EditorProject): Long =
        sourceDurationUs(project, project.singleVideoTrimPlan().asset)

    /** Probes the selected original source, independently of V1 ranges and still holds. */
    fun sourceDurationUs(project: EditorProject, asset: ProjectAsset): Long {
        require(asset.kind == AssetKind.VIDEO && asset in project.assets) {
            "Select a video source"
        }
        val source = store.assetFile(project, asset)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            val milliseconds =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: error("Cannot read source video duration")
            check(milliseconds > 0) { "Source video duration must be positive" }
            Math.multiplyExact(milliseconds, 1_000L)
        } finally {
            retriever.release()
        }
    }

    fun render(
        project: EditorProject,
        isCancelled: () -> Boolean = { false },
        onProgress: (Double) -> Unit = {},
    ): RenderedVideoTrim {
        check(BuildConfig.VIDEO_TRIM_AVAILABLE) { "Video trim is unavailable in this build" }
        checkCancelled(isCancelled)
        val plan = project.singleVideoTrimPlan()
        // Preview and export share this one artifact, so the saved A1 clip is always rendered in.
        val audio =
            project.timelineRenderPlan().audio?.let {
                AudioClipInput(
                    store.assetFile(project, it.asset).absolutePath,
                    it.inUs,
                    it.outUs,
                    it.startUs,
                )
            }
        check(plan.outUs <= sourceDurationUs(project)) { "Trim ends after the source video" }
        checkCancelled(isCancelled)
        check(renderDirectory.isDirectory || renderDirectory.mkdirs()) {
            "Cannot create video render storage"
        }
        val output = File(renderDirectory, "${UUID.randomUUID()}.mp4")
        try {
            var lastPercent = -1
            val result =
                JniVideoTrimPort()
                    .trim(
                        store.assetFile(project, plan.asset).absolutePath,
                        output.absolutePath,
                        plan.inUs,
                        plan.outUs,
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
            // Preserve the native message exactly when the engine reports a failure.
            if (result.status == 4)
                throw CancellationException(result.error ?: "Video trim cancelled")
            if (!result.isSuccess)
                error(result.error ?: "Native video trim failed (${result.status})")
            checkCancelled(isCancelled)
            check(output.isFile && output.length() > 0) { "Video trim produced no output" }
            return RenderedVideoTrim(project, output)
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    /**
     * Call only after the UI verifies its generation. Commits the rendered range as one journaled
     * trim command, recording the measured source duration so replay needs no media access.
     */
    fun commit(expected: EditorProject, rendered: RenderedVideoTrim): EditorProject {
        check(expected.id == rendered.project.id) {
            "Project changed while rendering; render the current trim again"
        }
        check(rendered.file.isFile && rendered.file.length() > 0) {
            "Rendered preview is no longer available"
        }
        if (expected == rendered.project) {
            // Rendering an already-saved range is useful, but is not another undoable edit.
            val current = store.open(expected.id).project
            if (current != expected)
                throw ProjectChangedException(
                    "Project changed while rendering; render the current trim again"
                )
            return current
        }
        val plan = rendered.project.singleVideoTrimPlan()
        val command =
            RecordVideoEdit(
                DocumentCommand.TrimVideo(plan.inUs, plan.outUs, sourceDurationUs(expected))
            )
        val saved =
            try {
                store.commit(expected, command)
            } catch (changed: ProjectChangedException) {
                throw ProjectChangedException(
                    "Project changed while rendering; render the current trim again"
                )
            }
        check(
            saved.project.copy(videoHistory = rendered.project.videoHistory) == rendered.project
        ) {
            "Project changed while rendering; render the current trim again"
        }
        return saved.project
    }

    /** API 29+ hides the destination until the complete artifact has been copied. */
    fun exportToMediaStore(
        rendered: RenderedVideoTrim,
        isCancelled: () -> Boolean = { false },
    ): Uri {
        check(Build.VERSION.SDK_INT >= 29) {
            "Choose a document destination on this Android version"
        }
        checkCancelled(isCancelled)
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "Hearth-${UUID.randomUUID()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Hearth")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        val uri =
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Cannot create export destination")
        try {
            resolver.openOutputStream(uri, "w").use { stream ->
                copyArtifact(
                    rendered,
                    checkNotNull(stream) { "Cannot open export destination" },
                    isCancelled,
                )
            }
            checkCancelled(isCancelled)
            val published =
                resolver.update(
                    uri,
                    ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    },
                    null,
                    null,
                )
            check(published == 1) { "Cannot publish the completed video" }
            return uri
        } catch (error: Throwable) {
            cleanupFailedExport(uri, error)
        }
    }

    /**
     * SAF providers cannot promise atomic publication; delete incomplete destinations on failure.
     */
    fun exportToDocument(
        rendered: RenderedVideoTrim,
        uri: Uri,
        isCancelled: () -> Boolean = { false },
    ) {
        try {
            checkCancelled(isCancelled)
            context.contentResolver.openOutputStream(uri, "wt").use { stream ->
                copyArtifact(
                    rendered,
                    checkNotNull(stream) { "Cannot open export destination" },
                    isCancelled,
                )
            }
            checkCancelled(isCancelled)
        } catch (error: Throwable) {
            cleanupFailedExport(uri, error)
        }
    }

    private fun copyArtifact(
        rendered: RenderedVideoTrim,
        output: OutputStream,
        isCancelled: () -> Boolean,
    ) {
        check(rendered.file.isFile && rendered.file.length() > 0) {
            "Rendered preview is no longer available"
        }
        val expectedBytes = rendered.file.length()
        var written = 0L
        rendered.file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                checkCancelled(isCancelled)
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                written += count
            }
        }
        check(written == expectedBytes) { "Rendered preview changed during export" }
        checkCancelled(isCancelled)
        output.flush()
    }

    private fun cleanupFailedExport(uri: Uri, error: Throwable): Nothing {
        val deleted =
            runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        if (!deleted)
            throw IllegalStateException(
                "${error.message ?: error}\nThe destination could not be removed; it may contain a partial video.",
                error,
            )
        throw error
    }

    private fun checkCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("Video operation cancelled")
    }
}

/** Decimal seconds only, with at most six fractional digits. Never round through Float/Double. */
internal fun parseVideoSeconds(value: String): Long {
    val text = value.trim()
    require(text.length <= 24 && text.matches(Regex("[0-9]+(?:\\.[0-9]{1,6})?"))) {
        "Use seconds with up to six decimal places, for example 1.250000"
    }
    val parts = text.split('.', limit = 2)
    return try {
        Math.addExact(
            Math.multiplyExact(parts[0].toLong(), 1_000_000L),
            parts.getOrNull(1)?.padEnd(6, '0')?.toLong() ?: 0L,
        )
    } catch (_: NumberFormatException) {
        throw IllegalArgumentException("Video time is too large")
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Video time is too large")
    }
}

internal fun formatVideoSeconds(microseconds: Long): String {
    require(microseconds >= 0)
    val fraction = (microseconds % 1_000_000).toString().padStart(6, '0').trimEnd('0')
    return "${microseconds / 1_000_000}" + if (fraction.isEmpty()) "" else ".$fraction"
}
