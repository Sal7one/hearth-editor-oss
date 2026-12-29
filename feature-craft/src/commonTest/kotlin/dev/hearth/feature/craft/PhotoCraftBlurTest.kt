package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `uses native defaults and fails closed outside native bounds`() {
        assertEquals(PhotoBlurValues(0f, null), photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("{}")))
        assertEquals(PhotoBlurValues(0f, null), photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("""{"radius":0}""")))
        assertEquals(PhotoBlurValues(1f, null), photoBlurValues(PHOTO_BOX_BLUR, params("{}")))
        assertEquals(PhotoBlurValues(10f, 0f), photoBlurValues(PHOTO_MOTION_BLUR, params("{}")))
        assertEquals(PhotoBlurValues(5f, 15f), photoBlurValues(PHOTO_SURFACE_BLUR, params("{}")))
        assertNull(photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("""{"radius":0.05}""")))
        assertNull(photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("""{"radius":1001}""")))
        assertNull(photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("""{"radius":-1}""")))
        assertNull(photoBlurValues(PHOTO_BOX_BLUR, params("""{"radius":2001}""")))
        assertNull(photoBlurValues(PHOTO_MOTION_BLUR, params("""{"angle":361}""")))
        assertNull(photoBlurValues(PHOTO_SURFACE_BLUR, params("""{"threshold":1}""")))
        assertNull(photoBlurValues(PHOTO_GAUSSIAN_BLUR, params("""{"radius":"5"}""")))
    }

    @Test fun `changing radius preserves target and other native settings`() {
        val initial = params("""{"radius":5,"threshold":18,"layer":42,"target":"mask"}""")
        val result = photoBlurUpdate(initial, "radius", 12f)
        assertEquals(JsonPrimitive(12f), result["radius"])
        for (key in listOf("threshold", "layer", "target")) assertEquals(initial[key], result[key])
    }
}
