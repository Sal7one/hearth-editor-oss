package dev.hearth.nativecore

/** Tightly packed RGBA8888 bytes in row-major order. The C ABI also accepts padded rows. */
data class PhotoPixels(val width: Int, val height: Int, val rgba: ByteArray) {
    val rowStride: Int
        get() = width * 4
}

/** Versioned resize policy. Only the named v1 values are available today. */
data class PhotoResize(
    val width: Int,
    val height: Int,
    val policyVersion: Int = 1,
    val pixelFormat: Int = RGBA8888_SRGB_STRAIGHT,
    val filter: Int = BILINEAR,
    val edge: Int = CLAMP,
    val alpha: Int = PREMULTIPLIED,
) {
    companion object {
        const val RGBA8888_SRGB_STRAIGHT = 1
        const val BILINEAR = 1
        const val CLAMP = 1
        const val PREMULTIPLIED = 1
    }
}

/** Called synchronously on the resize caller's thread; false cancels. */
fun interface PhotoResizeProgress {
    fun onProgress(fraction: Double): Boolean
}

interface PhotoResizePort {
    fun resize(
        source: PhotoPixels,
        operation: PhotoResize,
        progress: PhotoResizeProgress = PhotoResizeProgress { true },
    ): NativeResult<PhotoPixels>
}

/**
 * Versioned layer composite (`hearth_photo_composite` ABI 1): Porter-Duff source-over of a
 * straight-alpha sRGB RGBA8888 layer whose top-left is at ([x], [y]) in destination pixels,
 * computed on premultiplied values with exact integers and one round-half-up. [opacityPercent] is
 * 0..100. Unknown IDs fail rather than selecting another policy.
 */
data class PhotoLayerComposite(
    val x: Int,
    val y: Int,
    val opacityPercent: Int,
    val abiVersion: Int = ABI_VERSION,
    val pixelFormat: Int = PhotoResize.RGBA8888_SRGB_STRAIGHT,
    val mode: Int = SOURCE_OVER,
    val alpha: Int = PhotoResize.PREMULTIPLIED,
) {
    companion object {
        const val ABI_VERSION = 1
        const val SOURCE_OVER = 1
    }
}

interface PhotoCompositePort {
    /**
     * Composites [layer] into [destination]'s bytes in place and returns status 0 on success. The
     * layer is clipped to the destination. On any failure [destination] is unchanged. Synchronous
     * and not cancellable; call from a worker and check cancellation around it.
     */
    fun compositeInto(
        destination: PhotoPixels,
        layer: PhotoPixels,
        request: PhotoLayerComposite,
    ): NativeResult<Unit>
}

/** hearth_photo_adjust ABI 1; see photo.h. In place on [image]; on failure [image] is unchanged. */
data class PhotoAdjust(val kind: Int, val amount: Int, val abiVersion: Int = ABI_VERSION) {
    companion object {
        const val ABI_VERSION = 1
        const val EXPOSURE = 1
        const val CONTRAST = 2
        const val HIGHLIGHTS = 3
        const val SHADOWS = 4
        const val SATURATION = 5
    }
}

interface PhotoAdjustPort {
    fun adjustInPlace(image: PhotoPixels, request: PhotoAdjust): NativeResult<Unit>
}

/** hearth_photo_straighten ABI 1; see photo.h. */
data class PhotoStraighten(
    val angleCentidegrees: Int,
    val targetWidth: Int,
    val targetHeight: Int,
    val abiVersion: Int = ABI_VERSION,
    val pixelFormat: Int = PhotoResize.RGBA8888_SRGB_STRAIGHT,
) {
    companion object {
        const val ABI_VERSION = 1
    }
}

interface PhotoStraightenPort {
    fun straighten(source: PhotoPixels, request: PhotoStraighten): NativeResult<PhotoPixels>
}

data class PixelOperation(
    val kind: Int,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
) {
    companion object {
        const val CROP = 1
        const val ROTATE_90 = 2
        const val ROTATE_180 = 3
        const val ROTATE_270 = 4
        const val FLIP_HORIZONTAL = 5
        const val FLIP_VERTICAL = 6
        const val GRAYSCALE = 7
    }
}

interface PhotoPort {
    /** Runs synchronously; call from a worker for real photos. */
    fun apply(source: PhotoPixels, operation: PixelOperation): NativeResult<PhotoPixels>
}
