package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftWaveTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported values`() {
        assertEquals(PhotoWaveValues(5f, 10f, 120f, 5f, 35f, "sine", "wrap"), photoWaveValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_WAVE))
        assertNull(photoWaveValues(params("""{"generators":65}""")))
        assertNull(photoWaveValues(params("""{"type":"other"}""")))
        assertNull(photoWaveValues(params("""{"amplitudeMax":"35"}""")))
    }

    @Test fun `changing wave shape preserves seed target and other fields`() {
        val initial = params("""{"type":"sine","seed":4,"amplitudeMin":10,"layer":7,"target":"mask"}""")
        val changed = photoWaveUpdate(initial, "type", JsonPrimitive("triangle"))
        assertEquals(JsonPrimitive("triangle"), changed["type"])
        for (key in listOf("seed", "amplitudeMin", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
