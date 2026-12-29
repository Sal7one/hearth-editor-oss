package com.sal7one.heartheditor

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CancellationException

internal data class PreparedShare(val file: File, val mimeType: String) {
    fun discard() {
        file.delete()
    }
}

/** Android-only, immutable share files; editor projects never contain a provider URI. */
internal class OutgoingShare(private val context: Context) {
    private val directory = File(context.cacheDir, "shares")

    fun photo(bitmap: Bitmap, title: String): PreparedShare =
        stage("png", "image/png", title) { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                "Cannot encode the photo for sharing"
            }
        }

    /** A verified P05 export file, staged under its own format's MIME type and extension. */
    fun photoFile(
        source: File,
        format: dev.hearth.feature.photo.PhotoExportFormat,
        title: String,
    ): PreparedShare {
        check(source.isFile && source.length() > 0) { "The exported photo is unavailable" }
        val expected = source.length()
        check(expected <= MAX_SHARE_BYTES) { "Photo is too large for the share cache" }
        return stage(format.extension, format.mimeType, title, expected) { output ->
            source.inputStream().use { it.copyTo(output, 256 * 1024) }
        }
    }

    fun video(rendered: RenderedVideoTrim, cancelled: () -> Boolean): PreparedShare =
        copyVideo(rendered.file, "mp4", "video/mp4", rendered.project.title, cancelled)

    fun originalVideo(
        source: File,
        displayName: String,
        cancelled: () -> Boolean,
    ): PreparedShare {
        val extension = displayName.substringAfterLast('.', "").lowercase()
        val mimeType =
            when (extension) {
                "mp4",
                "m4v" -> "video/mp4"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "3gp" -> "video/3gpp"
                else -> "video/*"
            }
        return copyVideo(
            source,
            extension.takeIf { mimeType != "video/*" } ?: "video",
            mimeType,
            displayName.substringBeforeLast('.'),
            cancelled,
        )
    }

    private fun copyVideo(
        source: File,
        extension: String,
        mimeType: String,
        title: String,
        cancelled: () -> Boolean,
    ): PreparedShare {
        check(source.isFile && source.length() > 0) { "Rendered video is unavailable" }
        val expected = source.length()
        check(expected <= MAX_SHARE_BYTES) { "Video is too large for the share cache" }
        return stage(extension, mimeType, title, expected) { output ->
            var copied = 0L
            source.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    if (cancelled()) throw CancellationException("Video share cancelled")
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                }
            }
            if (cancelled()) throw CancellationException("Video share cancelled")
            check(copied == expected) { "Rendered video changed during sharing" }
        }
    }

    private fun stage(
        extension: String,
        mimeType: String,
        title: String,
        expectedBytes: Long? = null,
        write: (FileOutputStream) -> Unit,
    ): PreparedShare {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot prepare share storage" }
        val now = System.currentTimeMillis()
        directory.listFiles().orEmpty().forEach { file ->
            if (file.isFile && now - file.lastModified() > SHARE_RETENTION_MS) file.delete()
        }
        val existingBytes =
            directory
                .listFiles()
                .orEmpty()
                .filter { it.isFile }
                .fold(0L) { total, file ->
                    (total + file.length()).coerceAtMost(MAX_CACHE_BYTES + 1)
                }
        check(existingBytes < MAX_CACHE_BYTES) { "Share cache is full" }
        if (expectedBytes != null) {
            check(expectedBytes <= MAX_CACHE_BYTES - existingBytes) { "Share cache is full" }
            check(directory.usableSpace > expectedBytes + MIN_FREE_BYTES) {
                "Not enough space to prepare video share"
            }
        }
        val id = UUID.randomUUID().toString()
        val pending = File(directory, "$id.part")
        val safeTitle =
            title
                .trim()
                .filter { it.isLetterOrDigit() || it == '-' || it == '_' || it == ' ' }
                .replace(' ', '_')
                .take(48)
                .ifBlank { "Media" }
        val published = File(directory, "Hearth-$safeTitle-${id.take(8)}.$extension")
        try {
            FileOutputStream(pending).use { output ->
                write(output)
                output.flush()
                output.fd.sync()
            }
            check(pending.length() > 0) { "Share output is empty" }
            check(pending.length() <= MAX_SHARE_BYTES) { "Share output is too large" }
            check(pending.length() <= MAX_CACHE_BYTES - existingBytes) { "Share cache is full" }
            check(pending.renameTo(published)) { "Cannot publish share output" }
            return PreparedShare(published, mimeType)
        } catch (failure: Throwable) {
            pending.delete()
            published.delete()
            throw failure
        }
    }

    companion object {
        private const val SHARE_RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_SHARE_BYTES = 2L * 1024 * 1024 * 1024
        private const val MAX_CACHE_BYTES = 4L * 1024 * 1024 * 1024
        private const val MIN_FREE_BYTES = 16L * 1024 * 1024

        fun launch(context: Context, prepared: PreparedShare) {
            check(prepared.file.isFile && prepared.file.length() > 0) {
                "Prepared share is unavailable"
            }
            val uri =
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.shares",
                    prepared.file,
                )
            val send =
                Intent(Intent.ACTION_SEND)
                    .setType(prepared.mimeType)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .apply {
                        clipData = ClipData.newRawUri("Hearth export", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
            context.startActivity(
                Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }
}
