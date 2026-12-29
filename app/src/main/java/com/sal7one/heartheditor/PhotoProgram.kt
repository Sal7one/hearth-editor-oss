package com.sal7one.heartheditor

import dev.hearth.editor.core.LayerStroke
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.activeGrayscaleIndex
import dev.hearth.nativecore.PhotoFilterId
import dev.hearth.nativecore.PhotoResize
import dev.hearth.nativecore.PhotoStep
import dev.hearth.nativecore.PhotoStroke

/**
 * Maps saved document data onto native edit programs. It only names which native step a saved edit
 * is and in what order, so it needs no Android and is unit tested on the JVM; every pixel is then
 * computed by `hearth_photo_run` and `hearth_photo_render_layer` (photo_pipeline.h).
 */
internal object PhotoProgram {
    /** EXIF orientations 5..8 turn the stored image a quarter turn, swapping its sides. */
    fun swapsAxes(exifOrientation: Int): Boolean = exifOrientation in 5..8

    /**
     * The base photo's program: EXIF upright first, then each saved base edit in history order. A
     * grayscale choice counts only while it is the one active choice (`None` cancels earlier ones).
     */
    fun base(exifOrientation: Int, edits: List<PhotoEdit>): List<PhotoStep> {
        val activeGrayscale = edits.activeGrayscaleIndex()
        return buildList {
            orient(exifOrientation)?.let(::add)
            edits.forEachIndexed { index, edit ->
                when (edit.kind) {
                    PhotoEditKind.CROP ->
                        add(PhotoStep.crop(edit.x, edit.y, edit.width, edit.height))
                    PhotoEditKind.ROTATE_90 -> add(PhotoStep.rotate(1))
                    PhotoEditKind.ROTATE_180 -> add(PhotoStep.rotate(2))
                    PhotoEditKind.ROTATE_270 -> add(PhotoStep.rotate(3))
                    PhotoEditKind.FLIP_HORIZONTAL -> add(PhotoStep.flip(horizontal = true))
                    PhotoEditKind.FLIP_VERTICAL -> add(PhotoStep.flip(horizontal = false))
                    PhotoEditKind.GRAYSCALE ->
                        if (index == activeGrayscale) add(PhotoStep.grayscale())
                    PhotoEditKind.GRAYSCALE_OFF -> Unit
                    PhotoEditKind.RESIZE -> add(resize(edit))
                    PhotoEditKind.STRAIGHTEN ->
                        add(
                            PhotoStep.straighten(
                                checkNotNull(edit.amount) { "Saved straighten has no angle" },
                                edit.width,
                                edit.height,
                            )
                        )
                    PhotoEditKind.EXPOSURE -> add(filter(edit, PhotoFilterId.EXPOSURE))
                    PhotoEditKind.CONTRAST -> add(filter(edit, PhotoFilterId.CONTRAST))
                    PhotoEditKind.HIGHLIGHTS -> add(filter(edit, PhotoFilterId.HIGHLIGHTS))
                    PhotoEditKind.SHADOWS -> add(filter(edit, PhotoFilterId.SHADOWS))
                    PhotoEditKind.SATURATION -> add(filter(edit, PhotoFilterId.SATURATION))
                    PhotoEditKind.HUE -> add(filter(edit, PhotoFilterId.HUE))
                    PhotoEditKind.SEPIA -> add(filter(edit, PhotoFilterId.SEPIA))
                    PhotoEditKind.INVERT -> add(filter(edit, PhotoFilterId.INVERT))
                    PhotoEditKind.BLUR -> add(filter(edit, PhotoFilterId.BLUR))
                    PhotoEditKind.SHARPEN -> add(filter(edit, PhotoFilterId.SHARPEN))
                    PhotoEditKind.LAYER -> error("Layers are composited after the base edits")
                }
            }
        }
    }

    /**
     * What a layer does to its own content before its mask and blend: EXIF upright (an image
     * layer's own photo), flips, clockwise quarter turns, scale, then its filters in canonical
     * order. A paint layer's brush strokes are drawn before this and its mask strokes after it.
     */
    fun layer(layer: PhotoLayer, exifOrientation: Int): List<PhotoStep> {
        val transform = layer.transform
        return buildList {
            if (layer.kind == PhotoLayerKind.IMAGE) orient(exifOrientation)?.let(::add)
            if (transform.flipHorizontal) add(PhotoStep.flip(horizontal = true))
            if (transform.flipVertical) add(PhotoStep.flip(horizontal = false))
            if (transform.quarterTurns != 0) add(PhotoStep.rotate(transform.quarterTurns))
            if (transform.scalePercent != 100) add(PhotoStep.scale(transform.scalePercent))
            layer.filters.forEach { add(PhotoStep.filter(it.kind.native, it.amount)) }
        }
    }

    fun stroke(stroke: LayerStroke): PhotoStroke =
        PhotoStroke(
            stroke.mode.native,
            stroke.points.toIntArray(),
            stroke.radiusPx16,
            stroke.hardnessPercent,
            stroke.opacityPercent,
            stroke.rgba,
        )

    private fun orient(exifOrientation: Int): PhotoStep? =
        if (exifOrientation in 2..8) PhotoStep.orient(exifOrientation) else null

    private fun filter(edit: PhotoEdit, id: Int): PhotoStep =
        PhotoStep.filter(id, checkNotNull(edit.amount) { "Saved ${edit.kind} has no amount" })

    private fun resize(edit: PhotoEdit): PhotoStep {
        val policy = checkNotNull(edit.resizePolicy) { "Saved resize has no policy" }
        return PhotoStep.resize(
            edit.width,
            edit.height,
            PhotoResize(
                edit.width,
                edit.height,
                policy.version,
                PhotoResize.RGBA8888_SRGB_STRAIGHT,
                policy.filter,
                policy.edge,
                policy.alpha,
            ),
        )
    }
}
