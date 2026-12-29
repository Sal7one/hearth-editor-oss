package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftAddNoiseTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and strict bounds`() {
        assertEquals(PhotoAddNoiseValues(12.5f, "uniform", false, 0), photoAddNoiseValues(params("{}")))
        assertEquals(4_294_967_295L, photoAddNoiseValues(params("""{"seed":4294967295}"""))?.seed)
        assertNull(photoAddNoiseValues(params("""{"seed":4294967296}""")))
        assertNull(photoAddNoiseValues(params("""{"seed":1.5}""")))
        assertNull(photoAddNoiseValues(params("""{"amount":0}""")))
        assertNull(photoAddNoiseValues(params("""{"distribution":"random"}""")))
        assertNull(photoAddNoiseValues(params("""{"monochromatic":"true"}""")))
    }

    @Test fun `updating seed retains effect parameters and target`() {
        val original = params("""{"amount":22.5,"distribution":"gaussian","monochromatic":true,"seed":1,"target":"pixels"}""")
        val next = photoAddNoiseUpdate(original, "seed", JsonPrimitive(2))
        assertEquals(JsonPrimitive(2), next["seed"])
        for (key in listOf("amount", "distribution", "monochromatic", "target")) assertEquals(original[key], next[key])
    }
}
