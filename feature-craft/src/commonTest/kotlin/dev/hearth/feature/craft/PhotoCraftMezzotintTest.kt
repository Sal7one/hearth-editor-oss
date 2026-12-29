package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftMezzotintTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native default and supported choices`() {
        assertEquals("fineDots", photoMezzotintType(params("{}")))
        assertEquals("longStrokes", photoMezzotintType(params("""{"type":"longStrokes"}""")))
        assertNull(photoMezzotintType(params("""{"type":"other"}""")))
        assertNull(photoMezzotintType(params("""{"type":3}""")))
        assertEquals(0, craftDefaultIntensity(PHOTO_MEZZOTINT))
    }

    @Test fun `changing texture retains seed and target`() {
        val initial = params("""{"type":"fineDots","seed":5,"layer":7,"target":"mask"}""")
        val changed = photoMezzotintUpdate(initial, "coarseDots")
        assertEquals(JsonPrimitive("coarseDots"), changed["type"])
        for (key in listOf("seed", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
