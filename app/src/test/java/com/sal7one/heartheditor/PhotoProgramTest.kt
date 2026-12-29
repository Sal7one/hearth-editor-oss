package com.sal7one.heartheditor

import dev.hearth.editor.core.LayerStroke
import dev.hearth.editor.core.PhotoAdjustments
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoFilterKind
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerEdit
import dev.hearth.editor.core.PhotoLayerFilter
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.PhotoLayerOp
import dev.hearth.editor.core.PhotoLayerTransform
import dev.hearth.editor.core.PhotoResizePolicy
import dev.hearth.editor.core.PhotoStrokeMode
import dev.hearth.editor.core.PhotoStrokeTarget
import dev.hearth.editor.core.PhotoTextStyle
import dev.hearth.nativecore.PhotoFilterId
import dev.hearth.nativecore.PhotoStep
import dev.hearth.nativecore.PhotoStroke
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The document-to-native-program mapping; the pixels themselves are tested in the native suites.
 */
class PhotoProgramTest {
    private fun imageLayer(
        filters: List<PhotoLayerFilter> = emptyList(),
        transform: PhotoLayerTransform = PhotoLayerTransform(),
    ) = PhotoLayer("l1", "layer-a", 4, 8, 100, true, filters = filters, transform = transform)

    @Test
    fun anUprightPhotoWithoutEditsNeedsNoProgram() {
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.base(1, emptyList()))
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.base(0, emptyList()))
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.base(9, emptyList()))
    }

    @Test
    fun everyExifOrientationBecomesTheNativeOrientStepFirst() {
        for (orientation in 2..8) {
            val program = PhotoProgram.base(orientation, listOf(PhotoEdit(PhotoEditKind.ROTATE_90)))
            assertEquals(
                listOf(PhotoStep.orient(orientation), PhotoStep.rotate(1)),
                program,
            )
        }
    }

    @Test
    fun onlyQuarterTurnOrientationsSwapTheSides() {
        for (orientation in 1..4) assertFalse(PhotoProgram.swapsAxes(orientation))
        for (orientation in 5..8) assertTrue(PhotoProgram.swapsAxes(orientation))
        assertFalse(PhotoProgram.swapsAxes(0))
        assertFalse(PhotoProgram.swapsAxes(9))
    }

    @Test
    fun geometryEditsKeepTheirHistoryOrder() {
        val straighten = PhotoAdjustments.straighten(400, 300, 250)
        val edits =
            listOf(
                PhotoEdit(PhotoEditKind.CROP, x = 10, y = 20, width = 300, height = 200),
                PhotoEdit(PhotoEditKind.ROTATE_180),
                PhotoEdit(PhotoEditKind.FLIP_HORIZONTAL),
                PhotoEdit(PhotoEditKind.ROTATE_270),
                PhotoEdit(PhotoEditKind.FLIP_VERTICAL),
                PhotoEdit(
                    PhotoEditKind.RESIZE,
                    width = 640,
                    height = 480,
                    resizePolicy = PhotoResizePolicy(),
                ),
                straighten,
            )
        assertEquals(
            listOf(
                PhotoStep.crop(10, 20, 300, 200),
                PhotoStep.rotate(2),
                PhotoStep.flip(horizontal = true),
                PhotoStep.rotate(3),
                PhotoStep.flip(horizontal = false),
                PhotoStep.resize(640, 480),
                PhotoStep.straighten(250, straighten.width, straighten.height),
            ),
            PhotoProgram.base(1, edits),
        )
    }

    @Test
    fun toneAndFilterEditsUseTheirNativeFilterIds() {
        val edits =
            listOf(
                PhotoAdjustments.exposure(-50),
                PhotoAdjustments.contrast(20),
                PhotoAdjustments.highlights(-30),
                PhotoAdjustments.shadows(40),
                PhotoAdjustments.saturation(-60),
                PhotoAdjustments.hue(-120),
                PhotoAdjustments.sepia(70),
                PhotoAdjustments.invert(100),
                PhotoAdjustments.blur(12),
                PhotoAdjustments.sharpen(35),
            )
        assertEquals(
            listOf(
                PhotoStep.filter(PhotoFilterId.EXPOSURE, -50),
                PhotoStep.filter(PhotoFilterId.CONTRAST, 20),
                PhotoStep.filter(PhotoFilterId.HIGHLIGHTS, -30),
                PhotoStep.filter(PhotoFilterId.SHADOWS, 40),
                PhotoStep.filter(PhotoFilterId.SATURATION, -60),
                PhotoStep.filter(PhotoFilterId.HUE, -120),
                PhotoStep.filter(PhotoFilterId.SEPIA, 70),
                PhotoStep.filter(PhotoFilterId.INVERT, 100),
                PhotoStep.filter(PhotoFilterId.BLUR, 12),
                PhotoStep.filter(PhotoFilterId.SHARPEN, 35),
            ),
            PhotoProgram.base(1, edits),
        )
    }

    @Test
    fun theFilterIdsAreTheNativeKindIdsOfTheDocumentKinds() {
        assertEquals(PhotoFilterId.EXPOSURE, PhotoFilterKind.EXPOSURE.native)
        assertEquals(PhotoFilterId.CONTRAST, PhotoFilterKind.CONTRAST.native)
        assertEquals(PhotoFilterId.HIGHLIGHTS, PhotoFilterKind.HIGHLIGHTS.native)
        assertEquals(PhotoFilterId.SHADOWS, PhotoFilterKind.SHADOWS.native)
        assertEquals(PhotoFilterId.SATURATION, PhotoFilterKind.SATURATION.native)
        assertEquals(PhotoFilterId.HUE, PhotoFilterKind.HUE.native)
        assertEquals(PhotoFilterId.SEPIA, PhotoFilterKind.SEPIA.native)
        assertEquals(PhotoFilterId.INVERT, PhotoFilterKind.INVERT.native)
        assertEquals(PhotoFilterId.GRAYSCALE, PhotoFilterKind.GRAYSCALE.native)
        assertEquals(PhotoFilterId.BLUR, PhotoFilterKind.BLUR.native)
        assertEquals(PhotoFilterId.SHARPEN, PhotoFilterKind.SHARPEN.native)
    }

    @Test
    fun grayscaleCountsOnlyWhileItIsTheActiveChoice() {
        val gray = PhotoEdit(PhotoEditKind.GRAYSCALE)
        val none = PhotoEdit(PhotoEditKind.GRAYSCALE_OFF)
        assertEquals(listOf(PhotoStep.grayscale()), PhotoProgram.base(1, listOf(gray)))
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.base(1, listOf(gray, none)))
        assertEquals(
            listOf(PhotoStep.crop(0, 0, 8, 8), PhotoStep.grayscale()),
            PhotoProgram.base(
                1,
                listOf(gray, none, PhotoEdit(PhotoEditKind.CROP, 0, 0, 8, 8), gray),
            ),
        )
    }

    @Test
    fun aLayerEditIsNotABaseEdit() {
        val layerEdit = PhotoLayerEdit(PhotoLayerOp.ADD, imageLayer())
        val edit = PhotoEdit(PhotoEditKind.LAYER, layer = layerEdit)
        assertThrows(IllegalStateException::class.java) { PhotoProgram.base(1, listOf(edit)) }
    }

    @Test
    fun aPlainLayerHasNoSteps() {
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.layer(imageLayer(), 1))
    }

    @Test
    fun aLayerTransformRunsFlipsThenTurnsThenScaleThenFiltersInCanonicalOrder() {
        val layer =
            imageLayer(
                filters =
                    listOf(
                        PhotoLayerFilter(PhotoFilterKind.EXPOSURE, 20),
                        PhotoLayerFilter(PhotoFilterKind.SEPIA, 40),
                        PhotoLayerFilter(PhotoFilterKind.BLUR, 5),
                    ),
                transform =
                    PhotoLayerTransform(
                        flipHorizontal = true,
                        flipVertical = true,
                        quarterTurns = 3,
                        scalePercent = 150,
                    ),
            )
        assertEquals(
            listOf(
                PhotoStep.flip(horizontal = true),
                PhotoStep.flip(horizontal = false),
                PhotoStep.rotate(3),
                PhotoStep.scale(150),
                PhotoStep.filter(PhotoFilterId.EXPOSURE, 20),
                PhotoStep.filter(PhotoFilterId.SEPIA, 40),
                PhotoStep.filter(PhotoFilterId.BLUR, 5),
            ),
            PhotoProgram.layer(layer, 1),
        )
    }

    @Test
    fun onlyAnImageLayerIsOrientedByItsOwnExif() {
        assertEquals(
            listOf(PhotoStep.orient(6), PhotoStep.scale(50)),
            PhotoProgram.layer(imageLayer(transform = PhotoLayerTransform(scalePercent = 50)), 6),
        )
        val text =
            PhotoLayer(
                "t1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.TEXT,
                text = PhotoTextStyle("Hi", 40, 0xFFFFFFFF.toInt()),
            )
        assertEquals(emptyList<PhotoStep>(), PhotoProgram.layer(text, 6))
        val paint =
            PhotoLayer(
                "p1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 64,
                height = 48,
                filters = listOf(PhotoLayerFilter(PhotoFilterKind.INVERT, 100)),
            )
        assertEquals(
            listOf(PhotoStep.filter(PhotoFilterId.INVERT, 100)),
            PhotoProgram.layer(paint, 6),
        )
    }

    @Test
    fun aStrokeCarriesEveryBrushValueIntoTheNativeStroke() {
        val stroke =
            LayerStroke(
                PhotoStrokeTarget.PAINT,
                PhotoStrokeMode.PAINT,
                listOf(16, 32, 48, 64),
                radiusPx16 = 160,
                hardnessPercent = 75,
                opacityPercent = 80,
                rgba = 0x11223344,
            )
        val native = PhotoProgram.stroke(stroke)
        assertEquals(PhotoStroke.PAINT, native.mode)
        assertArrayEquals(intArrayOf(16, 32, 48, 64), native.points)
        assertEquals(160, native.radiusPx16)
        assertEquals(75, native.hardnessPercent)
        assertEquals(80, native.opacityPercent)
        assertEquals(0x11223344, native.rgba)
        val erase =
            PhotoProgram.stroke(
                LayerStroke(
                    PhotoStrokeTarget.MASK,
                    PhotoStrokeMode.ERASE,
                    listOf(0, 0),
                    radiusPx16 = 8,
                    hardnessPercent = 0,
                    opacityPercent = 1,
                )
            )
        assertEquals(PhotoStroke.ERASE, erase.mode)
        assertEquals(0, erase.rgba)
    }
}
