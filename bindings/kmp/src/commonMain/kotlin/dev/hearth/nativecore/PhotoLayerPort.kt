package dev.hearth.nativecore

/** 8-bit coverage, row-major, width*height bytes; 255 = shown. */
class PhotoMask(val width: Int, val height: Int, val values: ByteArray) {
    init {
        require(width > 0 && height > 0 && values.size == width * height)
    }
}

/**
 * Versioned blend (`hearth_photo_blend` ABI 1) of a straight-alpha sRGB RGBA8888 layer whose
 * top-left is at ([x], [y]) in destination pixels. [NORMAL] is exact integer source-over,
 * byte-identical to [PhotoCompositePort.compositeInto]; the other modes are W3C Compositing Level 1
 * separable blends in double precision with the same integer alpha. [opacityPercent] is 0..100. See
 * `photo/include/hearth/photo_layers.h` for the exact formulas.
 */
data class PhotoBlend(
    val mode: Int,
    val opacityPercent: Int,
    val x: Int,
    val y: Int,
    val abiVersion: Int = ABI_VERSION,
) {
    companion object {
        const val ABI_VERSION = 1
        const val NORMAL = 1
        const val MULTIPLY = 2
        const val SCREEN = 3
        const val OVERLAY = 4
        const val SOFT_LIGHT = 5
        const val DARKEN = 6
        const val LIGHTEN = 7
    }
}

/**
 * One brush stroke (`hearth_photo_stroke_*` ABI 1): the union of capsules around consecutive
 * points, never accumulating with itself. [radiusPx16] is 8..8192 (0.5..512 px), [hardnessPercent]
 * 0..100, [opacityPercent] 1..100, 1..4096 points.
 *
 * points = x0,y0,x1,y1,... in 1/16 px; rgba = 0xRRGGBBAA.
 */
class PhotoStroke(
    val mode: Int,
    val points: IntArray,
    val radiusPx16: Int,
    val hardnessPercent: Int,
    val opacityPercent: Int,
    val rgba: Int = 0,
    val abiVersion: Int = ABI_VERSION,
) {
    companion object {
        const val ABI_VERSION = 1
        const val PAINT = 1
        const val ERASE = 2
    }
}

/**
 * Synchronous, not cancellable, bounded native layer operations; call from a worker and check
 * cancellation around each call. Every call edits its target's bytes in place and returns status 0
 * on success; on any failure the target is unchanged and the native message is in the error.
 */
interface PhotoLayerPort {
    /** In place on [destination]; unchanged on failure. */
    fun blendInto(
        destination: PhotoPixels,
        layer: PhotoPixels,
        request: PhotoBlend,
        mask: PhotoMask? = null,
    ): NativeResult<Unit>

    fun strokeInto(target: PhotoPixels, stroke: PhotoStroke): NativeResult<Unit>

    fun strokeInto(target: PhotoMask, stroke: PhotoStroke): NativeResult<Unit>
}
