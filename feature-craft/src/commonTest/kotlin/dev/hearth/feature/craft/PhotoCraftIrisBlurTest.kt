package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftIrisBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported pin forms`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_IRIS_BLUR))
        assertEquals(PhotoIrisBlurValues(15f, .5f, .5f, .35f, .25f, 0f, 0f, .5f), photoIrisBlurValues(params("{}")))
        assertNull(photoIrisBlurValues(params("""{"pins":[]}""")))
        assertNull(photoIrisBlurValues(params("""{"radiusX":0}""")))
        assertNull(photoIrisBlurValues(params("""{"feather":1}""")))
        assertNull(photoIrisBlurValues(params("""{"blur":"15"}""")))
    }

    @Test fun `position update keeps focus shape and target`() {
        val initial = params("""{"blur":20,"radiusX":0.4,"feather":0.7,"layer":7,"target":"mask"}""")
        val changed = photoIrisBlurUpdate(initial, "centerX", .75)
        assertEquals(JsonPrimitive(.75), changed["centerX"])
        for (key in listOf("blur", "radiusX", "feather", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
