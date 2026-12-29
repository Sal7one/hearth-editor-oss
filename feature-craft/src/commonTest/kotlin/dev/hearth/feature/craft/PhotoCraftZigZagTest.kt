package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftZigZagTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid settings`() {
        assertEquals(PhotoZigZagValues(10f, 5f, "pondRipples"), photoZigZagValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_ZIGZAG))
        assertNull(photoZigZagValues(params("""{"amount":101}""")))
        assertNull(photoZigZagValues(params("""{"ridges":"5"}""")))
        assertNull(photoZigZagValues(params("""{"style":"unknown"}""")))
    }

    @Test fun `style updates retain amount and target`() {
        val initial = params("""{"amount":40,"ridges":10,"layer":7,"target":"mask"}""")
        val changed = photoZigZagUpdate(initial, "style", JsonPrimitive("aroundCenter"))
        assertEquals(JsonPrimitive("aroundCenter"), changed["style"])
        for (key in listOf("amount", "ridges", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
