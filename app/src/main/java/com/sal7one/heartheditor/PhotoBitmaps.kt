package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.nativecore.PhotoPipelinePort
import dev.hearth.nativecore.PhotoPixels

/**
 * The one place pixels cross between Android's [Bitmap] and the engine's straight RGBA8888 bytes.
 * Android only hands over and takes back packed ARGB ints (`getPixels`, `setPixels`); the byte
 * shuffling and the flatten onto white are native (`hearth_photo_convert`).
 */
internal class PhotoBitmaps(private val native: PhotoPipelinePort) {
    /** [bitmap]'s pixels as straight RGBA, optionally over opaque white. */
    fun read(bitmap: Bitmap, flattenOnWhite: Boolean = false): PhotoPixels {
        val width = bitmap.width
        val height = bitmap.height
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        val result = native.argbToRgba(argb, width, height, flattenOnWhite)
        return result.value
            ?: error("Native photo convert error ${result.status}: ${result.error.orEmpty()}")
    }

    /**
     * A new bitmap of [pixels]; flattened output is opaque so encoders never see an alpha channel.
     */
    fun write(pixels: PhotoPixels, flattenOnWhite: Boolean = false): Bitmap {
        val result = native.rgbaToArgb(pixels, flattenOnWhite)
        val argb =
            result.value
                ?: error("Native photo convert error ${result.status}: ${result.error.orEmpty()}")
        return Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888).apply {
            setPixels(argb, 0, pixels.width, 0, 0, pixels.width, pixels.height)
            if (flattenOnWhite) setHasAlpha(false)
        }
    }
}
