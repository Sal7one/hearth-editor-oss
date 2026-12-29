package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftDistortTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and limits are respected`() {
        assertEquals(PhotoDistortValues(50f, null), photoDistortValues(PHOTO_TWIRL, params("{}")))
        assertEquals(PhotoDistortValues(50f, null), photoDistortValues(PHOTO_PINCH, params("{}")))
        assertEquals(PhotoDistortValues(100f, "normal"), photoDistortValues(PHOTO_SPHERIZE, params("{}")))
        assertNull(photoDistortValues(PHOTO_TWIRL, params("""{"angle":1000}""")))
        assertNull(photoDistortValues(PHOTO_PINCH, params("""{"amount":-101}""")))
        assertNull(photoDistortValues(PHOTO_SPHERIZE, params("""{"mode":"other"}""")))
        assertNull(photoDistortValues(PHOTO_SPHERIZE, params("""{"amount":"0"}""")))
    }

    @Test fun `mode changes preserve amount and explicit target`() {
        val initial = params("""{"amount":30,"mode":"normal","layer":42,"target":"pixels"}""")
        val updated = photoDistortUpdate(initial, "mode", JsonPrimitive("verticalOnly"))
        assertEquals(JsonPrimitive("verticalOnly"), updated["mode"])
        for (key in listOf("amount", "layer", "target")) assertEquals(initial[key], updated[key])
    }
}
