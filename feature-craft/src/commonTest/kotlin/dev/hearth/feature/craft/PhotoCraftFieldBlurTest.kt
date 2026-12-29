package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftFieldBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported pins`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_FIELD_BLUR))
        assertEquals(PhotoFieldBlurValues(15f, .5f, .5f), photoFieldBlurValues(params("{}")))
        assertNull(photoFieldBlurValues(params("""{"pins":[]}""")))
        assertNull(photoFieldBlurValues(params("""{"blur":501}""")))
        assertNull(photoFieldBlurValues(params("""{"centerX":"0.5"}""")))
    }

    @Test fun `blur update retains pin position and target`() {
        val initial = params("""{"blur":20,"centerX":0.2,"centerY":0.8,"layer":7,"target":"mask"}""")
        val changed = photoFieldBlurUpdate(initial, "blur", 25.0)
        assertEquals(JsonPrimitive(25.0), changed["blur"])
        for (key in listOf("centerX", "centerY", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
