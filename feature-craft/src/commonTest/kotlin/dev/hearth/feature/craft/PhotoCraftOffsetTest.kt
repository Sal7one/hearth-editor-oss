package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftOffsetTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native neutral default and unsupported values`() {
        assertEquals(PhotoOffsetValues(0f, 0f, "wrap"), photoOffsetValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_OFFSET))
        assertNull(photoOffsetValues(params("""{"horizontal":2049}""")))
        assertNull(photoOffsetValues(params("""{"vertical":"2"}""")))
        assertNull(photoOffsetValues(params("""{"undefinedAreas":"other"}""")))
    }

    @Test fun `changing edge policy keeps offsets and target`() {
        val initial = params("""{"horizontal":10,"vertical":-20,"layer":7,"target":"mask"}""")
        val changed = photoOffsetUpdate(initial, "undefinedAreas", JsonPrimitive("repeat"))
        assertEquals(JsonPrimitive("repeat"), changed["undefinedAreas"])
        for (key in listOf("horizontal", "vertical", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
