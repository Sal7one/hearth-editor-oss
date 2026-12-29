package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftCropPresetsTest {
    @Test
    fun `preset rectangles stay centered and within committed image bounds`() {
        assertEquals(PhotoRectangle(60, 0, 480, 600), photoCraftCropRectangle(600, 600, 4, 5))
        assertEquals(PhotoRectangle(0, 131, 600, 338), photoCraftCropRectangle(600, 600, 16, 9))
        assertEquals(PhotoRectangle(0, 0, 1, 1), photoCraftCropRectangle(1, 1, 16, 9))
        assertNull(photoCraftCropRectangle(0, 600, 1, 1))
        assertNull(photoCraftCropRectangle(600, 600, 0, 1))
    }

    @Test
    fun `new rectangle preserves other native crop parameters`() {
        val old =
            Json.parseToJsonElement("{\"angle\":2,\"deleteCroppedPixels\":false,\"width\":12}")
                .jsonObject
        val actual = photoCraftCropParameters(old, PhotoRectangle(60, 0, 480, 600))
        assertEquals(JsonPrimitive(2), actual["angle"])
        assertEquals(JsonPrimitive(false), actual["deleteCroppedPixels"])
        assertEquals(JsonPrimitive(60), actual["x"])
        assertEquals(JsonPrimitive(480), actual["width"])
        assertEquals(JsonPrimitive(600), actual["height"])
    }

    @Test
    fun `other geometry blocks presets while replacing crop itself remains possible`() {
        assertTrue(photoCropCanReplace(emptySet()))
        assertTrue(photoCropCanReplace(setOf("image.crop", "filter.blur.gaussianBlur")))
        assertFalse(photoCropCanReplace(setOf("image.crop", "image.imageRotation.90cw")))
        assertFalse(photoCropCanReplace(setOf("image.imageSize")))
    }
}
