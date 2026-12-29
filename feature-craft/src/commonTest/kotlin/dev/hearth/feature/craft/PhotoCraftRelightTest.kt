package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftRelightTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults bounds and neutral blend`() {
        assertEquals(PhotoRelightValues(45f, 40f, 40f, 55f, 0f, 25f), photoRelightValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_RELIGHT))
        assertNull(photoRelightValues(params("""{"elevation":91}""")))
        assertNull(photoRelightValues(params("""{"softness":0}""")))
        assertNull(photoRelightValues(params("""{"intensity":"40"}""")))
    }

    @Test fun `editing lighting retains other fields and target`() {
        val initial = params("""{"angle":45,"intensity":40,"ambient":60,"layer":7,"target":"mask"}""")
        val changed = photoRelightUpdate(initial, "intensity", 75)
        assertEquals(JsonPrimitive(75), changed["intensity"])
        for (key in listOf("angle", "ambient", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
