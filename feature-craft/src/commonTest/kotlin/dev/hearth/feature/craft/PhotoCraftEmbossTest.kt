package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftEmbossTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and malformed values`() {
        assertEquals(PhotoEmbossValues(135f, 3f, 100f), photoEmbossValues(params("{}")))
        assertNull(photoEmbossValues(params("""{"angle":181}""")))
        assertNull(photoEmbossValues(params("""{"height":0}""")))
        assertNull(photoEmbossValues(params("""{"amount":"100"}""")))
    }

    @Test fun `editing a parameter preserves peers and target`() {
        val initial = params("""{"angle":45,"height":7,"amount":200,"target":"mask","layer":7}""")
        val changed = photoEmbossUpdate(initial, "height", 12f)
        assertEquals(JsonPrimitive(12), changed["height"])
        for (key in listOf("angle", "amount", "target", "layer")) assertEquals(initial[key], changed[key])
    }
}
