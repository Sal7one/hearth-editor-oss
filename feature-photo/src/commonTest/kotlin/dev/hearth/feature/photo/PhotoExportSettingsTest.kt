package dev.hearth.feature.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoExportSettingsTest {
    private fun pixels(target: PhotoExportTarget) = target as PhotoExportTarget.Pixels

    @Test
    fun fullSizeKeepsTheRenderedPixels() {
        // Photos are at most 12 MP in this version; 3000 x 4000 is exactly that bound.
        val target = pixels(photoExportTarget(3000, 4000, null))
        assertEquals(3000 to 4000, target.width to target.height)
        assertFalse(target.downscaled)
        assertFalse(target.keptFullSize)
    }

    @Test
    fun preset2048ScalesTheLongEdgeAndRoundsTheShortEdgeHalfUp() {
        val landscape = PhotoExportSettings(size = PhotoExportSize.LONG_EDGE_2048)
        assertEquals(PhotoExportTarget.Pixels(2048, 1365, true, 2048), landscape.target(6000, 4000))
        // 4032 * 2048 / 5040 = 1638.4
        assertEquals(PhotoExportTarget.Pixels(1638, 2048, true, 2048), landscape.target(4032, 5040))
        // 2000 * 2048 / 6000 = 682.67
        assertEquals(PhotoExportTarget.Pixels(2048, 683, true, 2048), landscape.target(6000, 2000))
        assertEquals(PhotoExportTarget.Pixels(2048, 2048, true, 2048), landscape.target(3000, 3000))
    }

    @Test
    fun preset2048NeverUpscalesASmallerPhoto() {
        val target =
            pixels(PhotoExportSettings(size = PhotoExportSize.LONG_EDGE_2048).target(600, 400))
        assertEquals(600 to 400, target.width to target.height)
        assertFalse(target.downscaled)
        assertTrue(target.keptFullSize)
        // Exactly 2048 is also full size, not a resample.
        assertTrue(pixels(photoExportTarget(2048, 1000, 2048)).keptFullSize)
    }

    @Test
    fun customLongEdgeKeepsAspectAndNeverUpscales() {
        assertEquals(
            PhotoExportTarget.Pixels(300, 200, true, 300),
            photoExportTarget(600, 400, 300),
        )
        assertEquals(
            PhotoExportTarget.Pixels(200, 300, true, 300),
            photoExportTarget(400, 600, 300),
        )
        val larger = pixels(photoExportTarget(600, 400, 5000))
        assertEquals(600 to 400, larger.width to larger.height)
        assertTrue(larger.keptFullSize)
        // An extreme strip keeps at least one pixel on its short side.
        assertEquals(PhotoExportTarget.Pixels(16, 1, true, 16), photoExportTarget(12_000, 1, 16))
    }

    @Test
    fun customLongEdgeOutsideTheSupportedRangeIsRefused() {
        val outOfRange = PhotoExportTarget.Invalid(PhotoExportTarget.Problem.LONG_EDGE_OUT_OF_RANGE)
        assertEquals(outOfRange, photoExportTarget(600, 400, 15))
        assertEquals(outOfRange, photoExportTarget(600, 400, 16_385))
        assertEquals(PhotoExportTarget.Pixels(16, 11, true, 16), photoExportTarget(600, 400, 16))
        assertFailsWith<IllegalArgumentException> { PhotoExportSettings(customLongEdge = 15) }
        assertFailsWith<IllegalArgumentException> { PhotoExportSettings(quality = 0) }
        assertFailsWith<IllegalArgumentException> { PhotoExportSettings(quality = 101) }
    }

    @Test
    fun outputAbove12MegapixelsOr16384PerSideIsRefused() {
        val tooMany = PhotoExportTarget.Invalid(PhotoExportTarget.Problem.TOO_MANY_PIXELS)
        assertEquals(tooMany, photoExportTarget(4000, 3001, null))
        assertEquals(tooMany, photoExportTarget(16_385, 1, null))
        assertEquals(
            PhotoExportTarget.Pixels(4000, 3000, false, null),
            photoExportTarget(4000, 3000, null),
        )
        // Scaling an oversized render down to the budget is allowed; 3001 * 2048 / 4000 = 1536.5.
        assertEquals(
            PhotoExportTarget.Pixels(2048, 1537, true, 2048),
            photoExportTarget(4000, 3001, 2048),
        )
        assertEquals(
            PhotoExportTarget.Invalid(PhotoExportTarget.Problem.EMPTY_SOURCE),
            photoExportTarget(0, 10, null),
        )
    }

    @Test
    fun savedStateRoundTripsAndRejectsAnythingElse() {
        val chosen =
            PhotoExportSettings(
                PhotoExportFormat.WEBP,
                quality = 71,
                size = PhotoExportSize.CUSTOM,
                customLongEdge = 300,
                removeLocation = false,
            )
        assertEquals(chosen, PhotoExportSettings.decode(chosen.encode()))
        assertEquals(
            PhotoExportSettings.LEGACY_PNG,
            PhotoExportSettings.decode(PhotoExportSettings.LEGACY_PNG.encode()),
        )
        val encoded = chosen.encode()
        assertNull(PhotoExportSettings.decode(null))
        assertNull(PhotoExportSettings.decode(encoded.dropLast(1)))
        assertNull(
            PhotoExportSettings.decode(encoded.toMutableList().also { it[0] = "photo-export-0" })
        )
        assertNull(PhotoExportSettings.decode(encoded.toMutableList().also { it[1] = "GIF" }))
        assertNull(PhotoExportSettings.decode(encoded.toMutableList().also { it[2] = "0" }))
        assertNull(PhotoExportSettings.decode(encoded.toMutableList().also { it[4] = "99999" }))
        assertNull(PhotoExportSettings.decode(encoded.toMutableList().also { it[5] = "yes" }))
        assertNull(PhotoExportSettings.decode(listOf<Any>(1, 2, 3, 4, 5, 6)))
    }

    @Test
    fun formatsCarryTheirMimeTypeExtensionAndMetadataPolicy() {
        assertEquals("image/jpeg", PhotoExportFormat.JPEG.mimeType)
        assertEquals("image/png", PhotoExportFormat.PNG.mimeType)
        assertEquals("image/webp", PhotoExportFormat.WEBP.mimeType)
        assertEquals(PhotoExportFormat.JPEG, PhotoExportFormat.forFileName("Dunes.JPG"))
        assertEquals(PhotoExportFormat.PNG, PhotoExportFormat.forFileName("Dunes.png"))
        assertEquals(PhotoExportFormat.WEBP, PhotoExportFormat.forFileName("Dunes.webp"))
        assertNull(PhotoExportFormat.forFileName("Dunes.hearthproj"))
        assertFalse(PhotoExportFormat.PNG.usesQuality)
        assertFalse(PhotoExportFormat.PNG.carriesCameraMetadata)
        assertFalse(PhotoExportFormat.JPEG.keepsTransparency)
        assertTrue(PhotoExportFormat.WEBP.keepsTransparency && PhotoExportFormat.WEBP.usesQuality)
        assertEquals(100, PhotoExportSettings(PhotoExportFormat.PNG, quality = 40).effectiveQuality)
        assertEquals(40, PhotoExportSettings(PhotoExportFormat.JPEG, quality = 40).effectiveQuality)
    }

    @Test
    fun estimateOnlyMatchesTheExactEncodedChoice() {
        val jpeg = PhotoExportSettings(quality = 80)
        val target = pixels(jpeg.target(600, 400))
        val measured = PhotoExportEstimate.pending(jpeg, target).copy(bytes = 51_234)
        assertTrue(measured.matches(jpeg, target))
        assertFalse(measured.matches(jpeg.copy(quality = 81), target))
        assertFalse(measured.matches(jpeg.copy(format = PhotoExportFormat.WEBP), target))
        assertFalse(measured.matches(jpeg, pixels(photoExportTarget(600, 400, 300))))
        // Custom at or above full size is the same pixels as Full size.
        assertTrue(
            measured.matches(jpeg.copy(size = PhotoExportSize.CUSTOM, customLongEdge = 900), target)
        )
        val png = PhotoExportSettings(PhotoExportFormat.PNG, quality = 10)
        assertTrue(PhotoExportEstimate.pending(png, target).matches(png.copy(quality = 90), target))
    }

    @Test
    fun byteSizesUseDecimalUnitsWithHalfUpRounding() {
        assertEquals("3.8 MB", formatPhotoExportBytes(3_849_999))
        assertEquals("3.9 MB", formatPhotoExportBytes(3_850_000))
        assertEquals("1.0 MB", formatPhotoExportBytes(999_500))
        assertEquals("999 KB", formatPhotoExportBytes(999_499))
        assertEquals("1 KB", formatPhotoExportBytes(1_000))
        assertEquals("999 B", formatPhotoExportBytes(999))
        assertEquals("12.0 ميغابايت", formatPhotoExportBytes(12_000_000, mb = "ميغابايت"))
    }
}
