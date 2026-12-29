package dev.hearth.editor.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/*
 * Per-layer filters and transform (layers v3). Pixel semantics live in
 * photo/include/hearth/photo_filters.h (hearth_photo_filter) and photo_pipeline.h
 * (hearth_photo_render_layer): a layer renders as its content and paint strokes, then its flips,
 * clockwise quarter turns and scale, then its filters in [PhotoFilterKind] order, then its mask
 * strokes and blend.
 *
 * Filter amounts are absolute per layer: a filter is active while its entry exists and resetting it
 * removes the entry. Both fields of [PhotoLayer] are never encoded at their defaults, so documents
 * written before layers v3 keep their exact bytes.
 */

/** Serial names are stable document data; [native] is the HEARTH_PHOTO_FILTER_* kind ID. */
@Serializable
enum class PhotoFilterKind(val native: Int) {
    EXPOSURE(1),
    CONTRAST(2),
    HIGHLIGHTS(3),
    SHADOWS(4),
    SATURATION(5),
    HUE(6),
    SEPIA(7),
    INVERT(8),
    GRAYSCALE(9),
    BLUR(10),
    SHARPEN(11);

    /** The amounts a filter of this kind accepts, zero excluded. */
    val range: IntRange
        get() =
            when (this) {
                EXPOSURE -> PhotoAdjustments.EXPOSURE_RANGE
                CONTRAST,
                HIGHLIGHTS,
                SHADOWS,
                SATURATION -> PhotoAdjustments.CONTRAST_RANGE
                HUE -> PhotoAdjustments.HUE_RANGE
                SEPIA,
                INVERT,
                GRAYSCALE,
                BLUR,
                SHARPEN -> PhotoAdjustments.PERCENT_RANGE
            }
}

/** One active filter of a layer; the amount's unit is the same as the base edit of that kind. */
@Serializable
data class PhotoLayerFilter(val kind: PhotoFilterKind, val amount: Int) {
    init {
        require(amount != 0 && amount in kind.range) {
            "Choose a nonzero ${kind.name.lowercase()} amount in ${kind.range}"
        }
    }
}

/** These filters with [kind] set to [amount], or removed when null, in canonical order. */
fun List<PhotoLayerFilter>.withFilter(kind: PhotoFilterKind, amount: Int?): List<PhotoLayerFilter> =
    (filter { it.kind != kind } + listOfNotNull(amount?.let { PhotoLayerFilter(kind, it) }))
        .sortedBy { it.kind.native }

/**
 * A layer's flips, clockwise [quarterTurns] and [scalePercent], applied in that order to its
 * content. Every field is never encoded at its default.
 */
@Serializable
data class PhotoLayerTransform(
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val flipHorizontal: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val flipVertical: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val quarterTurns: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val scalePercent: Int = 100,
) {
    init {
        require(quarterTurns in 0..3) { "Layer quarter turns must be 0 to 3" }
        require(scalePercent in MIN_SCALE_PERCENT..MAX_SCALE_PERCENT) {
            "Layer scale must be $MIN_SCALE_PERCENT to $MAX_SCALE_PERCENT percent"
        }
    }

    val isIdentity: Boolean
        get() = !flipHorizontal && !flipVertical && quarterTurns == 0 && scalePercent == 100

    /**
     * The size of a [width] x [height] layer after this transform: an odd number of quarter turns
     * swaps the sides, then each side becomes max(1, (side * scale + 50) / 100), as the native
     * SCALE step computes it.
     */
    fun footprint(width: Int, height: Int): Pair<Int, Int> {
        val (turnedWidth, turnedHeight) =
            if (quarterTurns % 2 == 1) height to width else width to height
        return scaled(turnedWidth) to scaled(turnedHeight)
    }

    private fun scaled(side: Int): Int =
        ((side.toLong() * scalePercent + 50) / 100).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

    companion object {
        const val MIN_SCALE_PERCENT: Int = 10
        const val MAX_SCALE_PERCENT: Int = 400
    }
}
