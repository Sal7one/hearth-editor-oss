package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftTiltShiftTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and supported values`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_TILT_SHIFT))
        assertEquals(PhotoTiltShiftValues(15f, 0.5f, 0.5f, 0f, 0.1f, 0.15f), photoTiltShiftValues(params("{}")))
        assertNull(photoTiltShiftValues(params("""{"transition":0}""")))
        assertNull(photoTiltShiftValues(params("""{"centerX":"0.5"}""")))
        assertNull(photoTiltShiftValues(params("""{"angle":91}""")))
    }

    @Test fun `editing position retains blur focus and target`() {
        val initial = params("""{"blur":20,"centerX":0.5,"focus":0.25,"layer":7,"target":"mask"}""")
        val changed = photoTiltShiftUpdate(initial, "centerX", 0.75)
        assertEquals(JsonPrimitive(0.75), changed["centerX"])
        for (key in listOf("blur", "focus", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
