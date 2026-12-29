package dev.hearth.nativecore

/** Limits of the pipeline ABI (`photo/include/hearth/photo_pipeline.h`). */
object PhotoPipelineAbi {
    const val VERSION = 1
    const val STEP_LIMIT = 2048
    const val LAYER_STROKE_LIMIT = 4096
    const val MAX_PIXELS = 12_000_000
    const val MAX_SIDE = 16_384

    /** The status a cancelled call returns (`HEARTH_CANCELLED`). */
    const val STATUS_CANCELLED = 4
}

/** `hearth_photo_filter` kinds (`photo_filters.h`); 1..5 are exactly [PhotoAdjust]'s ids. */
object PhotoFilterId {
    const val EXPOSURE = 1
    const val CONTRAST = 2
    const val HIGHLIGHTS = 3
    const val SHADOWS = 4
    const val SATURATION = 5
    const val HUE = 6
    const val SEPIA = 7
    const val INVERT = 8
    const val GRAYSCALE = 9
    const val BLUR = 10
    const val SHARPEN = 11
}

/**
 * One step of a native edit program (`HearthPhotoStep`): a kind and six parameters, unused ones
 * zero. The factories name the parameters of each kind; every rule is enforced by the native
 * library.
 */
data class PhotoStep(
    val kind: Int,
    val p0: Int = 0,
    val p1: Int = 0,
    val p2: Int = 0,
    val p3: Int = 0,
    val p4: Int = 0,
    val p5: Int = 0,
) {
    companion object {
        const val ORIENT = 1
        const val CROP = 2
        const val ROTATE = 3
        const val FLIP = 4
        const val GRAYSCALE = 5
        const val RESIZE = 6
        const val SCALE = 7
        const val STRAIGHTEN = 8
        const val FILTER = 9

        /** EXIF orientation 1..8: the stored image becomes upright. */
        fun orient(exifOrientation: Int) = PhotoStep(ORIENT, exifOrientation)

        fun crop(x: Int, y: Int, width: Int, height: Int) = PhotoStep(CROP, x, y, width, height)

        /** Clockwise quarter turns 1..3. */
        fun rotate(quarterTurns: Int) = PhotoStep(ROTATE, quarterTurns)

        fun flip(horizontal: Boolean) = PhotoStep(FLIP, if (horizontal) 1 else 2)

        fun grayscale() = PhotoStep(GRAYSCALE)

        fun resize(width: Int, height: Int, policy: PhotoResize = PhotoResize(width, height)) =
            PhotoStep(
                RESIZE,
                width,
                height,
                policy.policyVersion,
                policy.filter,
                policy.edge,
                policy.alpha,
            )

        /** Each side becomes max(1, (side * percent + 50) / 100), percent 10..400. */
        fun scale(percent: Int) = PhotoStep(SCALE, percent)

        /** Positive centidegrees rotate clockwise; the window is [width] x [height]. */
        fun straighten(angleCentidegrees: Int, width: Int, height: Int) =
            PhotoStep(STRAIGHTEN, angleCentidegrees, width, height)

        /** [kind] is a [PhotoFilterId]; [amount] is in that kind's range and nonzero. */
        fun filter(kind: Int, amount: Int) = PhotoStep(FILTER, kind, amount)
    }
}

data class PhotoSize(val width: Int, val height: Int)

/** Called synchronously on the caller's thread with a fraction in 0..1; false cancels. */
fun interface PhotoProgress {
    fun onProgress(fraction: Double): Boolean
}

/**
 * One layer for [PhotoPipelinePort.renderLayer]. Order: [content] (or a transparent canvas when
 * [content] is null: PAINT), [paintStrokes] into it, [steps], [maskStrokes] into a mask of the
 * final size that starts fully revealed, then the blend at ([x], [y]). [blendMode] is a
 * [PhotoBlend] id. Stroke points are in the pixel space they draw into (the content for paint
 * strokes, the final layer for mask strokes). A layer with [content] has canvas size 0.
 */
class PhotoLayerRender(
    val content: PhotoPixels?,
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
    val paintStrokes: List<PhotoStroke> = emptyList(),
    val steps: List<PhotoStep> = emptyList(),
    val maskStrokes: List<PhotoStroke> = emptyList(),
    val blendMode: Int = PhotoBlend.NORMAL,
    val opacityPercent: Int = 100,
    val x: Int = 0,
    val y: Int = 0,
)

/**
 * Whole-edit native operations, so the application keeps no per-pixel loops. Synchronous; call from
 * a worker. Every failure carries the native message unchanged and leaves the caller's pixels
 * untouched; a cancelled call returns status 4.
 */
interface PhotoPipelinePort {
    /** The size [steps] produce from a [width] x [height] input, validated as [run] does. */
    fun plan(width: Int, height: Int, steps: List<PhotoStep>): NativeResult<PhotoSize>

    /** A new tightly packed image; [source] is never written. No steps returns a copy. */
    fun run(
        source: PhotoPixels,
        steps: List<PhotoStep>,
        progress: PhotoProgress = PhotoProgress { true },
    ): NativeResult<PhotoPixels>

    /**
     * Builds [layer]'s pixels and composites them over [destination] in place; on any failure,
     * including cancellation, [destination] is unchanged.
     */
    fun renderLayer(
        destination: PhotoPixels,
        layer: PhotoLayerRender,
        progress: PhotoProgress = PhotoProgress { true },
    ): NativeResult<Unit>

    /** Packed 0xAARRGGBB ints as Android's Bitmap.setPixels takes; optionally over opaque white. */
    fun rgbaToArgb(source: PhotoPixels, flattenOnWhite: Boolean = false): NativeResult<IntArray>

    /** The inverse: [argb] holds at least width * height ints as Bitmap.getPixels returns them. */
    fun argbToRgba(
        argb: IntArray,
        width: Int,
        height: Int,
        flattenOnWhite: Boolean = false,
    ): NativeResult<PhotoPixels>
}
