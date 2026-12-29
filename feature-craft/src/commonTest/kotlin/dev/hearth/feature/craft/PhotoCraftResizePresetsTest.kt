package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftResizePresetsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `proportional presets round pixels and refuse unsupported huge dimensions`() {
        assertEquals(PhotoResizeSize(301, 201), photoResizePercentage(601, 401, 50))
        assertEquals(PhotoResizeSize(1202, 802), photoResizePercentage(601, 401, 200))
        assertNull(photoResizePercentage(200_000, 100_000, 200))
        assertNull(photoResizePercentage(0, 100, 50))
    }

    @Test
    fun `native defaults and single dimension preserve ratio, advanced options fail closed`() {
        assertEquals(
            PhotoResizeSize(300, 200),
            photoResizeSize(params("{\"width\":300}"), 600, 400),
        )
        assertEquals(
            PhotoResizeSize(600, 400),
            photoResizeSize(params("{\"resample\":\"bicubic\",\"keepPrintSize\":false}"), 600, 400),
        )
        assertNull(photoResizeSize(params("{\"resolution\":300}"), 600, 400))
        assertNull(photoResizeSize(params("{\"resample\":\"none\"}"), 600, 400))
        assertNull(photoResizeSize(params("{\"width\":\"300\"}"), 600, 400))
        assertTrue(photoResizeIsNeutral(params("{}"), 600, 400))
        assertFalse(photoResizeIsNeutral(params("{\"percent\":100}"), 600, 400))
    }

    @Test
    fun `preset changes preserve resampling and block conflicting geometry`() {
        val old = params("{\"resample\":\"lanczos\",\"keepPrintSize\":false}")
        val next = photoResizeParameters(old, PhotoResizeSize(300, 200))!!
        assertEquals(JsonPrimitive("lanczos"), next["resample"])
        assertEquals(JsonPrimitive(false), next["keepPrintSize"])
        assertEquals(JsonPrimitive(300), next["width"])
        assertTrue(photoResizeCanReplace(setOf("image.imageSize", "image.adjustments.exposure")))
        assertFalse(photoResizeCanReplace(setOf("image.crop")))
        assertFalse(photoResizeCanReplace(setOf("hearth.place")))
    }

    @Test
    fun `exact pixel presets cover sticker social and display standards with valid bounds`() {
        val expectedDimensions =
            listOf(
                512 to 512,
                1080 to 1080,
                1080 to 1350,
                1500 to 500,
                1080 to 1920,
                1920 to 1080,
                2048 to 2048,
                3840 to 2160,
            )
        assertEquals(expectedDimensions, photoResizeExactPresets.map { it.width to it.height })
        assertEquals(
            photoResizeExactPresets.size,
            photoResizeExactPresets.map { it.id }.distinct().size,
        )
        photoResizeExactPresets.forEach { preset ->
            assertTrue(preset.id.isNotBlank())
            assertTrue(preset.label.isNotBlank())
            assertTrue(preset.width in PHOTO_RESIZE_MIN_PX..PHOTO_RESIZE_MAX_PX)
            assertTrue(preset.height in PHOTO_RESIZE_MIN_PX..PHOTO_RESIZE_MAX_PX)
        }
    }

    @Test
    fun `photoResizeForWidth preserves source aspect when locked and clamps safely`() {
        assertEquals(
            PhotoResizeSize(960, 540),
            photoResizeForWidth(960, sourceWidth = 1920, sourceHeight = 1080, lockAspect = true, currentHeight = 1080),
        )
        assertEquals(
            PhotoResizeSize(300, 200),
            photoResizeForWidth(300, sourceWidth = 601, sourceHeight = 401, lockAspect = true, currentHeight = 401),
        )
        assertEquals(
            PhotoResizeSize(800, 1200),
            photoResizeForWidth(800, sourceWidth = 1920, sourceHeight = 1080, lockAspect = false, currentHeight = 1200),
        )
        assertEquals(
            PhotoResizeSize(1, 1),
            photoResizeForWidth(0, sourceWidth = 1000, sourceHeight = 1000, lockAspect = true, currentHeight = 500),
        )
        assertEquals(
            PhotoResizeSize(16_384, 8_192),
            photoResizeForWidth(25_000, sourceWidth = 1000, sourceHeight = 500, lockAspect = true, currentHeight = 500),
        )
        assertEquals(
            PhotoResizeSize(5_000, 16_384),
            photoResizeForWidth(5_000, sourceWidth = 10, sourceHeight = 1000, lockAspect = true, currentHeight = 1000),
        )
        assertEquals(
            PhotoResizeSize(800, 1),
            photoResizeForWidth(800, sourceWidth = 1920, sourceHeight = 1080, lockAspect = false, currentHeight = -50),
        )
        assertNull(photoResizeForWidth(800, sourceWidth = 0, sourceHeight = 1080, lockAspect = true, currentHeight = 1080))
        assertNull(photoResizeForWidth(800, sourceWidth = 1920, sourceHeight = -1, lockAspect = false, currentHeight = 1080))
        assertNull(photoResizeForWidth(800, sourceWidth = 300_001, sourceHeight = 1080, lockAspect = true, currentHeight = 1080))
    }

    @Test
    fun `photoResizeForHeight preserves source aspect when locked and clamps safely`() {
        assertEquals(
            PhotoResizeSize(960, 540),
            photoResizeForHeight(540, sourceWidth = 1920, sourceHeight = 1080, lockAspect = true, currentWidth = 1920),
        )
        assertEquals(
            PhotoResizeSize(540, 960),
            photoResizeForHeight(960, sourceWidth = 1080, sourceHeight = 1920, lockAspect = true, currentWidth = 1080),
        )
        assertEquals(
            PhotoResizeSize(1200, 800),
            photoResizeForHeight(800, sourceWidth = 1920, sourceHeight = 1080, lockAspect = false, currentWidth = 1200),
        )
        assertEquals(
            PhotoResizeSize(1, 1),
            photoResizeForHeight(-10, sourceWidth = 1000, sourceHeight = 1000, lockAspect = true, currentWidth = 500),
        )
        assertEquals(
            PhotoResizeSize(8_192, 16_384),
            photoResizeForHeight(25_000, sourceWidth = 500, sourceHeight = 1000, lockAspect = true, currentWidth = 500),
        )
        assertEquals(
            PhotoResizeSize(16_384, 5_000),
            photoResizeForHeight(5_000, sourceWidth = 1000, sourceHeight = 10, lockAspect = true, currentWidth = 1000),
        )
        assertEquals(
            PhotoResizeSize(16_384, 800),
            photoResizeForHeight(800, sourceWidth = 1920, sourceHeight = 1080, lockAspect = false, currentWidth = 20_000),
        )
        assertNull(photoResizeForHeight(540, sourceWidth = 0, sourceHeight = 1080, lockAspect = true, currentWidth = 1920))
        assertNull(photoResizeForHeight(540, sourceWidth = 1920, sourceHeight = 0, lockAspect = false, currentWidth = 1920))
        assertNull(photoResizeForHeight(540, sourceWidth = 1920, sourceHeight = 300_001, lockAspect = true, currentWidth = 1920))
    }

    @Test
    fun `megapixel readout formats sub-megapixel standard and large sizes cleanly`() {
        assertEquals("2.1 MP", photoResizeMegapixelsLabel(1920, 1080))
        assertEquals("0.26 MP", photoResizeMegapixelsLabel(512, 512))
        assertEquals("8.3 MP", photoResizeMegapixelsLabel(3840, 2160))
        assertEquals("4.2 MP", photoResizeMegapixelsLabel(2048, 2048))
        assertEquals("1.0 MP", photoResizeMegapixelsLabel(1000, 1000))
        assertEquals("1.0 MP", photoResizeMegapixelsLabel(999, 1000))
        assertEquals("0.04 MP", photoResizeMegapixelsLabel(200, 200))
        assertEquals("<0.01 MP", photoResizeMegapixelsLabel(32, 32))
        assertEquals("268.4 MP", photoResizeMegapixelsLabel(16_384, 16_384))
        assertEquals("0.0 MP", photoResizeMegapixelsLabel(0, 1080))
        assertEquals("0.0 MP", photoResizeMegapixelsLabel(1920, -10))
    }

    @Test
    fun `scale badge reports uniform and non-proportional ratios accurately`() {
        assertEquals("100%", photoResizeScaleBadge(1920, 1080, 1920, 1080))
        assertEquals("150%", photoResizeScaleBadge(1920, 1080, 2880, 1620))
        assertEquals("200%", photoResizeScaleBadge(1920, 1080, 3840, 2160))
        assertEquals("50%", photoResizeScaleBadge(601, 401, 301, 201))
        assertEquals("56%×100%", photoResizeScaleBadge(1920, 1080, 1080, 1080))
        assertEquals("150%×50%", photoResizeScaleBadge(1000, 1000, 1500, 500))
        assertEquals("100%", photoResizeScaleBadge(0, 1080, 1080, 1080))
    }

    @Test
    fun `all native resampling engines are accepted and preserved`() {
        val methods =
            listOf(
                "automatic",
                "preserveDetails",
                "bicubicSharper",
                "bicubicSmoother",
                "bicubic",
                "lanczos",
                "nearest",
            )
        methods.forEach { method ->
            val raw = params("""{"width":1080,"height":1080,"resample":"$method"}""")
            assertEquals(PhotoResizeSize(1080, 1080), photoResizeSize(raw, 1920, 1080), method)
            val updated = photoResizeParameters(raw, PhotoResizeSize(512, 512))!!
            assertEquals(JsonPrimitive(method), updated["resample"], method)
            assertEquals(JsonPrimitive(512), updated["width"], method)
            assertEquals(JsonPrimitive(512), updated["height"], method)
        }
    }
}
