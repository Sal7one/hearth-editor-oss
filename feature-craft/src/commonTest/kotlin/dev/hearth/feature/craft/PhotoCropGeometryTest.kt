package dev.hearth.feature.craft

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoCropGeometryTest {
    @Test fun `supports classic photo and social banner aspect ratios`() {
        val space = photoCropSpace(PhotoGeometry(), 1200, 1200)!!
        assertNull(photoCropRatio(PhotoCropAspect.FREE, space))
        assertEquals(1.0, photoCropRatio(PhotoCropAspect.ORIGINAL, space))
        assertEquals(1.0, photoCropRatio(PhotoCropAspect.SQUARE, space))
        assertEquals(4.0 / 5.0, photoCropRatio(PhotoCropAspect.PORTRAIT, space))
        assertEquals(9.0 / 16.0, photoCropRatio(PhotoCropAspect.STORY, space))
        assertEquals(16.0 / 9.0, photoCropRatio(PhotoCropAspect.WIDE, space))
        assertEquals(1.5, photoCropRatio(PhotoCropAspect.CLASSIC_3_2, space))
        assertEquals(4.0 / 3.0, photoCropRatio(PhotoCropAspect.FOUR_THREE, space))
        assertEquals(3.0, photoCropRatio(PhotoCropAspect.HEADER_3_1, space))

        val classic = photoDefaultCropFrame(space, photoCropRatio(PhotoCropAspect.CLASSIC_3_2, space))
        assertEquals(1200.0, classic.width, 1e-6)
        assertEquals(800.0, classic.height, 1e-6)

        val fourThree = photoDefaultCropFrame(space, photoCropRatio(PhotoCropAspect.FOUR_THREE, space))
        assertEquals(1200.0, fourThree.width, 1e-6)
        assertEquals(900.0, fourThree.height, 1e-6)

        val header = photoDefaultCropFrame(space, photoCropRatio(PhotoCropAspect.HEADER_3_1, space))
        assertEquals(1200.0, header.width, 1e-6)
        assertEquals(400.0, header.height, 1e-6)
    }

    @Test fun `straighten micro-steps round cleanly and clamp to limit`() {
        assertEquals(0.5, photoStraightenValue(0.0 + 0.5))
        assertEquals(-0.5, photoStraightenValue(0.0 - 0.5))
        assertEquals(0.0, photoStraightenValue(-0.0))
        assertEquals(PHOTO_STRAIGHTEN_LIMIT, photoStraightenValue(60.0))
        assertEquals(-PHOTO_STRAIGHTEN_LIMIT, photoStraightenValue(-60.0))
        assertEquals(0.0, photoStraightenValue(Double.NaN))

        val leveled = PhotoGeometry().leveled(1.5, 1000, 800)
        assertEquals(1.5, leveled.straighten)
        val commands = photoGeometryCommands(leveled, 1000, 800)
        val crop = commands.firstOrNull { it.first == PHOTO_CROP_COMMAND }
        assertNotNull(crop)
        val size = photoGeometryOutputSize(leveled, 1000, 800)!!
        assertTrue(size.first in 1..1000 && size.second in 1..800)
        assertTrue(abs(leveled.straighten - 1.5) < 1e-9)
    }

    @Test fun straightenPreservesOffCenterCropAndRestoresOriginalAfterSweep() {
        val original = PhotoGeometry(frame = PhotoCropFrame(110.0, 140.0, 310.0, 240.0))
        val leveled = original.leveled(15.0, 1000, 800)
        val space = assertNotNull(photoCropSpace(leveled, 1000, 800))
        val crop = assertNotNull(leveled.frame)
        val (x, y) = space.toImage((crop.left + crop.right) / 2, (crop.top + crop.bottom) / 2)
        assertEquals(210.0, x, 1e-6)
        assertEquals(190.0, y, 1e-6)
        assertEquals(200 to 100, photoGeometryOutputSize(leveled, 1000, 800))
        assertEquals(original, leveled.leveled(-45.0, 1000, 800).leveled(0.0, 1000, 800))
    }

    @Test fun straightenRefitsOnlyWhenNeededAndNewDragReplacesTheAnchor() {
        val original = PhotoGeometry(aspect = PhotoCropAspect.SQUARE, frame = PhotoCropFrame(0.0, 0.0, 780.0, 780.0))
        val angled = original.leveled(45.0, 1000, 800)
        val space = assertNotNull(photoCropSpace(angled, 1000, 800))
        val fitted = assertNotNull(angled.frame)
        assertTrue(photoCropFrameFits(fitted, space))
        assertTrue(fitted.width < 780)
        assertEquals(fitted.width, fitted.height, 1e-6)
        assertEquals(original, angled.leveled(0.0, 1000, 800))
        val moved = angled.withFrame(PhotoCropFrame(500.0, 500.0, 600.0, 600.0), 1000, 800)
        val restored = moved.leveled(0.0, 1000, 800)
        assertEquals(100 to 100, photoGeometryOutputSize(restored, 1000, 800))
        assertEquals(moved, restored.leveled(45.0, 1000, 800))
    }
}
