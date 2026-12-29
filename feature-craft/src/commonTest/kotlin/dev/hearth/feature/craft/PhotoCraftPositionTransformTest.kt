package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class PhotoCraftPositionTransformTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `free transform neutral detection and serialization match PhotoCraft contract`() {
        val neutral = photoFreeTransformParameters(PhotoFreeTransformValues())
        assertTrue(photoFreeTransformIsNeutral(neutral))
        assertEquals(JsonPrimitive("center"), neutral["reference"])
        assertEquals(JsonPrimitive("bicubic"), neutral["interpolation"])

        val moved = photoFreeTransformParameters(
            PhotoFreeTransformValues(scaleX = 125.0, scaleY = 125.0, rotate = -12.5, dx = 30, dy = -18),
            layerId = "42",
        )
        assertFalse(photoFreeTransformIsNeutral(moved))
        assertEquals(JsonPrimitive(42), moved["layer"])
        val parsed = photoFreeTransformValues(moved)
        assertEquals(125.0, parsed.scaleX)
        assertEquals(125.0, parsed.scaleY)
        assertEquals(-12.5, parsed.rotate)
        assertEquals(30, parsed.dx)
        assertEquals(-18, parsed.dy)

        assertFalse(photoFreeTransformIsNeutral(obj("""{"matrix":[1,0,0,1,10,0]}""")))
        assertFalse(photoFreeTransformIsNeutral(obj("""{"quad":[[0,0],[10,0],[10,10],[0,10]]}""")))
    }

    @Test
    fun `perspective quad validates convexity and clamps corners inside image`() {
        val def = photoPerspectiveDefaultQuad(200, 100)
        assertTrue(photoPerspectiveQuadIsConvex(def))
        assertTrue(photoPerspectiveQuadIsNeutral(def, 200, 100))

        val tilted = photoPerspectiveQuadFromTilt(16f, 0f, 200, 100)
        assertTrue(photoPerspectiveQuadIsConvex(tilted))
        assertFalse(photoPerspectiveQuadIsNeutral(tilted, 200, 100))

        val encoded = photoPerspectiveQuadToParams(tilted, 200, 100)
        assertEquals(4, encoded["corners"]?.jsonArray?.size)
        val roundTrip = photoPerspectiveQuadFromParams(encoded, 200, 100)
        assertTrue(photoPerspectiveQuadIsConvex(roundTrip))
        assertFalse(photoPerspectiveQuadIsNeutral(roundTrip, 200, 100))

        // Self-intersecting bowtie quad must be rejected so Rust homography never fails
        val bowtie = PhotoPerspectiveQuad(
            tl = PhotoPerspectiveCorner(0f, 0f),
            tr = PhotoPerspectiveCorner(100f, 100f),
            br = PhotoPerspectiveCorner(100f, 0f),
            bl = PhotoPerspectiveCorner(0f, 100f),
        )
        assertFalse(photoPerspectiveQuadIsConvex(bowtie))

        // Out-of-bounds corners clamp safely inside [0..w, 0..h]
        val out = def.withCorner(0, PhotoPerspectiveCorner(-50f, -20f))
        val clamped = photoPerspectiveQuadFromParams(photoPerspectiveQuadToParams(out, 200, 100), 200, 100)
        assertEquals(0f, clamped.tl.x)
        assertEquals(0f, clamped.tl.y)
    }

    @Test
    fun `keystone uses the existing manual pins and resets without cumulative shifts`() {
        val pins = PhotoPerspectiveQuad(
            PhotoPerspectiveCorner(20f, 8f), PhotoPerspectiveCorner(160f, 18f),
            PhotoPerspectiveCorner(180f, 94f), PhotoPerspectiveCorner(12f, 83f),
        )
        val top = photoPerspectiveTiltWithinPins(pins, 20f, 0f)
        assertEquals(32.6f, top.tl.x, 0.001f)
        assertEquals(8.9f, top.tl.y, 0.001f)
        assertEquals(pins.br, top.br)
        assertEquals(pins.bl, top.bl)
        assertEquals(pins, photoPerspectiveTiltWithinPins(pins, 0f, 0f))
        assertEquals(pins, photoPerspectiveTiltWithinPins(pins, Float.NaN, 12f))
        for (v in listOf(-35f, 0f, 35f)) for (h in listOf(-35f, 0f, 35f)) {
            val tilted = photoPerspectiveTiltWithinPins(pins, v, h)
            assertTrue(photoPerspectiveQuadIsConvex(tilted))
            assertTrue(tilted.corners.all { it.x in 12f..180f && it.y in 8f..94f })
            val standard = photoPerspectiveQuadFromTilt(v, h, 200, 100)
            val adjusted = photoPerspectiveTiltWithinPins(photoPerspectiveDefaultQuad(200, 100), v, h)
            assertEquals(photoPerspectiveQuadToParams(standard, 200, 100), photoPerspectiveQuadToParams(adjusted, 200, 100))
        }
    }

    @Test
    fun `canvas presets include 2x and square for small non-square logo`() {
        val presets = photoCanvasPresetsFor(54, 62)
        assertTrue(presets.any { it.width == 108 && it.height == 124 })
        assertTrue(presets.any { it.width == 62 && it.height == 62 })
        assertTrue(presets.any { it.width == 1024 && it.height == 1024 })
        assertTrue(presets.any { it.width == 1080 && it.height == 1080 })
        assertEquals(presets.size, presets.distinctBy { it.width to it.height }.size)
    }

    @Test
    fun `numeric stepper input sanitization and clamping handle signed and unsigned values`() {
        assertEquals("2", sanitizeIntegerInput("2", allowNegative = true))
        assertEquals("-14", sanitizeIntegerInput("-14px", allowNegative = true))
        assertEquals("14", sanitizeIntegerInput("-14", allowNegative = false))
        assertEquals("-", sanitizeIntegerInput("-", allowNegative = true))
        assertEquals(2, parseClampedInteger("2", -10_000, 10_000))
        assertEquals(-10_000, parseClampedInteger("-99999", -10_000, 10_000))
        assertEquals(1, parseClampedInteger("0", 1, 300_000))
        assertEquals(null, parseClampedInteger("-", -10_000, 10_000))
        assertEquals(null, parseClampedInteger("", -10_000, 10_000))
    }
}
