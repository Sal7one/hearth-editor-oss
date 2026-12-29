package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftRippleTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid input`() {
        assertEquals(PhotoRippleValues(100f, "medium"), photoRippleValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_RIPPLE))
        assertNull(photoRippleValues(params("""{"amount":1000}""")))
        assertNull(photoRippleValues(params("""{"size":"unknown"}""")))
        assertNull(photoRippleValues(params("""{"amount":"10"}""")))
    }

    @Test fun `changing size retains other parameters and target`() {
        val initial = params("""{"amount":20,"layer":7,"target":"mask"}""")
        val changed = photoRippleUpdate(initial, "size", JsonPrimitive("large"))
        assertEquals(JsonPrimitive("large"), changed["size"])
        for (key in listOf("amount", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
