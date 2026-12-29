package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import dev.hearth.feature.compare.ComparedImage
import java.io.File

internal data class ComparisonPreview(val image: ComparedImage, val bitmap: Bitmap)

/** Android decode/orientation for a bounded display preview; no editor operation is added. */
internal object ComparisonImageLoader {
    fun read(file: File, title: String, provenance: String): ComparisonPreview =
        try {
            readBounded(file, title, provenance)
        } catch (error: OutOfMemoryError) {
            throw IllegalStateException(
                "Not enough memory for this comparison preview. The previous images are safe.",
                error,
            )
        }

    private fun readBounded(file: File, title: String, provenance: String): ComparisonPreview {
        val bounds =
            BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                inScaled = false
            }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawWidth = bounds.outWidth
        val rawHeight = bounds.outHeight
        require(
            rawWidth in 1..100000 &&
                rawHeight in 1..100000 &&
                rawWidth.toLong() * rawHeight <= 100_000_000
        ) {
            "Cannot decode this image within the 100 MP comparison limit"
        }
        val orientation =
            runCatching {
                    ExifInterface(file)
                        .getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        )
                }
                .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val swapped =
            orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
        val image =
            ComparedImage(
                file.name,
                title.take(256).filterNot(Char::isISOControl).ifBlank { "Image" },
                if (swapped) rawHeight else rawWidth,
                if (swapped) rawWidth else rawHeight,
                provenance,
            )
        var sample = 1
        while (
            (maxOf(rawWidth, rawHeight) + sample - 1) / sample > 4096 ||
                ((rawWidth.toLong() + sample - 1) / sample) *
                    ((rawHeight.toLong() + sample - 1) / sample) > 4_500_000
        ) sample *= 2
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val decoded =
            BitmapFactory.decodeFile(file.absolutePath, options)
                ?: error("The image could not be decoded")
        if (
            maxOf(decoded.width, decoded.height) > 4096 ||
                decoded.width.toLong() * decoded.height > 4_500_000
        ) {
            decoded.recycle()
            error("This image decoder cannot supply a preview within the comparison memory limit")
        }
        val matrix =
            Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        setRotate(90f)
                        postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        setRotate(-90f)
                        postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
        val upright =
            try {
                if (matrix.isIdentity) decoded
                else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            } catch (error: Throwable) {
                decoded.recycle()
                throw error
            }
        if (upright !== decoded) decoded.recycle()
        return ComparisonPreview(image, upright)
    }
}
