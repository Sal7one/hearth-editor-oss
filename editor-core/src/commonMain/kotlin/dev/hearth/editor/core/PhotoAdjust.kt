package dev.hearth.editor.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/*
 * Tone, filter and straighten base edits. Each is one ordinary photo history entry, so the
 * existing revision-checked `photo.add`, Undo/Redo, journal replay and bundle paths carry it. Pixel
 * semantics live in photo/include/hearth/photo.h (hearth_photo_adjust, hearth_photo_straighten);
 * see docs/research/photo-adjust-straighten-source-gate-2026-09-29.md.
 *
 * EXPOSURE and CONTRAST are relative: each Apply adds one adjustment to the pixels produced by the
 * edits before it. HUE, SEPIA, INVERT, BLUR and SHARPEN are relative the same way and keep the frame
 * size. STRAIGHTEN records its output size, computed once when the edit is made, so replay and
 * frame geometry never depend on floating-point trigonometry.
 */
object PhotoAdjustments {
    /** Hundredths of a stop. */
    val EXPOSURE_RANGE: IntRange = -200..200

    /**
     * Percent for contrast (around mid-grey; -100 is flat grey, +100 quadruples the slope),
     * highlights, shadows and saturation (-100 is grayscale).
     */
    val CONTRAST_RANGE: IntRange = -100..100

    /** Degrees of hue rotation. */
    val HUE_RANGE: IntRange = -180..180

    /** Percent strength of sepia, invert, blur and sharpen; zero would change nothing. */
    val PERCENT_RANGE: IntRange = 1..100

    /** Centidegrees, clockwise positive. */
    val STRAIGHTEN_RANGE: IntRange = -4500..4500

    internal fun requireAmount(edit: PhotoEdit) {
        val range =
            when (edit.kind) {
                PhotoEditKind.EXPOSURE -> EXPOSURE_RANGE
                PhotoEditKind.CONTRAST,
                PhotoEditKind.HIGHLIGHTS,
                PhotoEditKind.SHADOWS,
                PhotoEditKind.SATURATION -> CONTRAST_RANGE
                PhotoEditKind.HUE -> HUE_RANGE
                PhotoEditKind.SEPIA,
                PhotoEditKind.INVERT,
                PhotoEditKind.BLUR,
                PhotoEditKind.SHARPEN -> PERCENT_RANGE
                PhotoEditKind.STRAIGHTEN -> STRAIGHTEN_RANGE
                else -> {
                    require(edit.amount == null) {
                        "Only tone, filter and straighten edits carry an amount"
                    }
                    return
                }
            }
        val amount = edit.amount
        require(amount != null && amount != 0 && amount in range) {
            "Choose a nonzero ${edit.kind.name.lowercase()} amount in $range"
        }
        if (edit.kind == PhotoEditKind.STRAIGHTEN)
            require(
                edit.x == 0 && edit.y == 0 && edit.width in 1..16_384 && edit.height in 1..16_384
            ) {
                "Invalid straighten size"
            }
        else
            require(edit.x == 0 && edit.y == 0 && edit.width == 0 && edit.height == 0) {
                "Tone and filter edits carry no geometry"
            }
    }

    /**
     * The largest centred rectangle with the frame's aspect ratio that stays inside the frame
     * rotated by [centidegrees]: no empty corners. Scale s = min(W / (W cos t + H sin t), H / (W
     * sin t + H cos t)); each side is floor(s * side), at least 1.
     */
    fun straightenedSize(frameWidth: Int, frameHeight: Int, centidegrees: Int): Pair<Int, Int> {
        require(frameWidth > 0 && frameHeight > 0 && centidegrees in STRAIGHTEN_RANGE)
        val t = abs(centidegrees) / 100.0 * PI / 180.0
        val w = frameWidth.toDouble()
        val h = frameHeight.toDouble()
        val scale = minOf(w / (w * cos(t) + h * sin(t)), h / (w * sin(t) + h * cos(t)))
        return maxOf(1, floor(scale * w).toInt()).coerceAtMost(frameWidth) to
            maxOf(1, floor(scale * h).toInt()).coerceAtMost(frameHeight)
    }

    fun exposure(hundredthsOfStop: Int): PhotoEdit =
        PhotoEdit(PhotoEditKind.EXPOSURE, amount = hundredthsOfStop)

    fun contrast(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.CONTRAST, amount = percent)

    fun highlights(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.HIGHLIGHTS, amount = percent)

    fun shadows(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.SHADOWS, amount = percent)

    fun saturation(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.SATURATION, amount = percent)

    /** The tone kinds, in the P01 design's order. */
    val TONE_KINDS: List<PhotoEditKind> =
        listOf(
            PhotoEditKind.EXPOSURE,
            PhotoEditKind.CONTRAST,
            PhotoEditKind.HIGHLIGHTS,
            PhotoEditKind.SHADOWS,
            PhotoEditKind.SATURATION,
        )

    fun hue(degrees: Int): PhotoEdit = PhotoEdit(PhotoEditKind.HUE, amount = degrees)

    fun sepia(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.SEPIA, amount = percent)

    fun invert(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.INVERT, amount = percent)

    fun blur(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.BLUR, amount = percent)

    fun sharpen(percent: Int): PhotoEdit = PhotoEdit(PhotoEditKind.SHARPEN, amount = percent)

    /** The base filter kinds, in native filter ID order. */
    val FILTER_KINDS: List<PhotoEditKind> =
        listOf(
            PhotoEditKind.HUE,
            PhotoEditKind.SEPIA,
            PhotoEditKind.INVERT,
            PhotoEditKind.BLUR,
            PhotoEditKind.SHARPEN,
        )

    /** A straighten of the photo as it currently looks ([frameWidth] x [frameHeight]). */
    fun straighten(frameWidth: Int, frameHeight: Int, centidegrees: Int): PhotoEdit {
        val (width, height) = straightenedSize(frameWidth, frameHeight, centidegrees)
        return PhotoEdit(
            PhotoEditKind.STRAIGHTEN,
            width = width,
            height = height,
            amount = centidegrees,
        )
    }

    /** True when the applied or redo history holds an edit only a tone-aware reader evaluates. */
    fun usesTone(project: EditorProject): Boolean =
        (project.photoEdits + project.redoEdits).any { it.kind in TONE_KINDS }

    fun usesStraighten(project: EditorProject): Boolean =
        (project.photoEdits + project.redoEdits).any { it.kind == PhotoEditKind.STRAIGHTEN }

    /** True when the applied or redo history holds a hue, sepia, invert, blur or sharpen edit. */
    fun usesFilters(project: EditorProject): Boolean =
        (project.photoEdits + project.redoEdits).any { it.kind in FILTER_KINDS }
}
