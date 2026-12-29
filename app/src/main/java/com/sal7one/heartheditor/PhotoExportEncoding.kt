package com.sal7one.heartheditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import dev.hearth.editor.core.EditorProject
import dev.hearth.feature.photo.PhotoExportFormat
import dev.hearth.feature.photo.PhotoExportSettings
import dev.hearth.feature.photo.PhotoExportTarget
import dev.hearth.nativecore.JniPhotoPipelinePort
import dev.hearth.nativecore.PhotoPipelinePort
import dev.hearth.nativecore.PhotoPixels
import dev.hearth.nativecore.PhotoProgress
import dev.hearth.nativecore.PhotoStep
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * Sizes and encodes rendered pixels for one export choice. Downscaling is the native versioned
 * bilinear/clamp/premultiplied resize, the same contract as a saved Resize edit; the conversion to
 * Android's ARGB ints and the flatten onto white for formats without alpha are native as well.
 */
internal class PhotoExportEncoder(private val native: PhotoPipelinePort = JniPhotoPipelinePort()) {
    private val bitmaps = PhotoBitmaps(native)

    /** The bitmap to encode for [target] and [format]; [rendered] is never modified. */
    fun prepare(
        rendered: PhotoPixels,
        target: PhotoExportTarget.Pixels,
        format: PhotoExportFormat,
        isCancelled: () -> Boolean,
    ): Bitmap {
        if (isCancelled()) throw CancellationException("Photo export cancelled")
        val sized =
            if (target.downscaled) {
                val result =
                    native.run(
                        rendered,
                        listOf(PhotoStep.resize(target.width, target.height)),
                        PhotoProgress { !isCancelled() },
                    )
                if (isCancelled()) throw CancellationException("Photo export cancelled")
                val scaled =
                    result.value
                        ?: error(
                            "Native photo resize error ${result.status}: ${result.error.orEmpty()}"
                        )
                check(scaled.width == target.width && scaled.height == target.height) {
                    "Native resize returned ${scaled.width} × ${scaled.height}"
                }
                scaled
            } else {
                check(target.width == rendered.width && target.height == rendered.height)
                rendered
            }
        return bitmaps.write(sized, flattenOnWhite = !format.keepsTransparency)
    }

    /**
     * Same for a bitmap the editor is already showing (the size estimate). The result is [rendered]
     * itself when it can be encoded as it is; [rendered] is never recycled here.
     */
    fun prepare(
        rendered: Bitmap,
        target: PhotoExportTarget.Pixels,
        format: PhotoExportFormat,
        isCancelled: () -> Boolean,
    ): Bitmap {
        if (!target.downscaled && format.keepsTransparency) {
            check(target.width == rendered.width && target.height == rendered.height)
            return rendered
        }
        return prepare(bitmaps.read(rendered), target, format, isCancelled)
    }

    fun compress(bitmap: Bitmap, settings: PhotoExportSettings, output: OutputStream) {
        val format =
            when (settings.format) {
                PhotoExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
                PhotoExportFormat.PNG -> Bitmap.CompressFormat.PNG
                PhotoExportFormat.WEBP -> lossyWebp()
            }
        check(bitmap.compress(format, settings.effectiveQuality, output)) {
            "${settings.format.label} encoding failed"
        }
    }

    /** Android 9–10 has only the legacy constant, which it encodes losslessly at quality 100. */
    private fun lossyWebp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
        else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
}

internal data class EncodedPhotoExport(
    val file: File,
    val settings: PhotoExportSettings,
    val width: Int,
    val height: Int,
    /** Null for PNG, which carries no metadata. */
    val metadata: PhotoExportExif.Written?,
) {
    fun discard() {
        file.delete()
    }
}

/**
 * Produces one verified export file in private cache: render, size, encode, tag (JPEG/WebP) and
 * decode-check the bounds and MIME type. The caller copies it to SAF or the share stage and then
 * discards it; a failure leaves no file behind.
 */
internal class PhotoExportWriter(
    context: Context,
    private val store: ProjectStore,
    private val photo: PhotoPipeline,
    private val encoder: PhotoExportEncoder = PhotoExportEncoder(),
) {
    private val directory = File(context.cacheDir, "photo-export")

    fun encode(
        project: EditorProject,
        settings: PhotoExportSettings,
        isCancelled: () -> Boolean,
    ): EncodedPhotoExport {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot prepare export storage" }
        val now = System.currentTimeMillis()
        directory.listFiles().orEmpty().forEach {
            if (it.isFile && now - it.lastModified() > STALE_MS) it.delete()
        }
        val file = File(directory, "${UUID.randomUUID()}.${settings.format.extension}")
        var prepared: Bitmap? = null
        try {
            val (pixels, target) = prepare(project, settings, isCancelled)
            prepared = pixels
            if (isCancelled()) throw CancellationException("Photo export cancelled")
            FileOutputStream(file).use { output ->
                encoder.compress(pixels, settings, output)
                output.flush()
                output.fd.sync()
            }
            pixels.recycle()
            if (isCancelled()) throw CancellationException("Photo export cancelled")
            val metadata =
                if (settings.format.carriesCameraMetadata)
                    PhotoExportExif.write(
                        file,
                        PhotoExportExif.plan(
                            PhotoExportExif.read(store.assetFile(project, project.assets.first())),
                            settings.removeLocation,
                        ),
                        settings.removeLocation,
                    )
                else null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            check(
                bounds.outWidth == target.width &&
                    bounds.outHeight == target.height &&
                    bounds.outMimeType == settings.format.mimeType
            ) {
                "The encoded ${settings.format.label} does not decode as ${target.width} × ${target.height}"
            }
            return EncodedPhotoExport(file, settings, target.width, target.height, metadata)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        } finally {
            prepared?.recycle()
        }
    }

    /** The rendered pixels leave scope here, so only the encodable bitmap stays alive. */
    private fun prepare(
        project: EditorProject,
        settings: PhotoExportSettings,
        isCancelled: () -> Boolean,
    ): Pair<Bitmap, PhotoExportTarget.Pixels> {
        val rendered = photo.renderPixels(project.validate(), isCancelled)
        val target =
            settings.target(rendered.width, rendered.height) as? PhotoExportTarget.Pixels
                ?: throw IllegalArgumentException(
                    "This export size is above 12 MP or 16,384 px per side"
                )
        return encoder.prepare(rendered, target, settings.format, isCancelled) to target
    }

    private companion object {
        const val STALE_MS = 60L * 60 * 1000
    }
}
