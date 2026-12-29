package dev.hearth.feature.photo

import kotlin.test.*

class CropSelectionTest {
    @Test
    fun pixelCropStaysWithinOriginalAfterLargeDrag() {
        val crop = CropSelection.aspect(4000, 3000, 1, 1).move(100f, -100f).toEdit(4000, 3000)
        assertEquals(1000, crop.x)
        assertEquals(0, crop.y)
        assertEquals(3000, crop.width)
        assertEquals(3000, crop.height)
    }

    @Test
    fun cornerResizeCannotInvertOrEscapeTheImage() {
        val crop =
            CropSelection(.2f, .2f, .8f, .8f).resize(CropHandle.TOP_LEFT, 99f, -99f, .01f, .01f)
        assertTrue(crop.left < crop.right && crop.top >= 0 && crop.right <= 1)
        val expanded = crop.resize(CropHandle.BOTTOM_RIGHT, 99f, 99f, .01f, .01f)
        assertEquals(1f, expanded.right)
        assertEquals(1f, expanded.bottom)
    }

    @Test
    fun edgeResizeChangesOnlyTheDraggedAxisAndClampsAtMinimum() {
        val initial = CropSelection(.2f, .25f, .8f, .75f)
        val top = initial.resize(CropHandle.TOP, 100f, .6f, .1f, .1f)
        assertEquals(.2f, top.left)
        assertEquals(.8f, top.right)
        assertEquals(.65f, top.top)
        assertEquals(.75f, top.bottom)

        val right = initial.resize(CropHandle.RIGHT, -.9f, 100f, .1f, .1f)
        assertEquals(.3f, right.right)
        assertEquals(.25f, right.top)
        assertEquals(.75f, right.bottom)

        val bottom = initial.resize(CropHandle.BOTTOM, 100f, 100f, .1f, .1f)
        assertEquals(1f, bottom.bottom)
        assertEquals(.2f, bottom.left)

        val left = initial.resize(CropHandle.LEFT, -.9f, 100f, .1f, .1f)
        assertEquals(0f, left.left)
        assertEquals(.25f, left.top)
    }

    @Test
    fun tallAndTinyImagesAlwaysProducePositiveCrops() {
        val crop = CropSelection.aspect(1, 2, 16, 9).toEdit(1, 2)
        assertTrue(
            crop.width > 0 &&
                crop.height > 0 &&
                crop.x + crop.width <= 1 &&
                crop.y + crop.height <= 2
        )
    }

    @Test
    fun exactPixelFieldsRoundTripWithoutLosingAnEdgePixel() {
        val selection = CropSelection.fromPixels(4032, 5040, 1, 2, 3024, 3780)
        val edit = selection.toEdit(4032, 5040)
        assertEquals(1, edit.x)
        assertEquals(2, edit.y)
        assertEquals(3024, edit.width)
        assertEquals(3780, edit.height)
    }
}
