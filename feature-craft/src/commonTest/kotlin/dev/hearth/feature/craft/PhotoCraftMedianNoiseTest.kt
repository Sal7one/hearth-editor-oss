package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftMedianNoiseTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and valid range are enforced`() {
        assertEquals(PhotoMedianNoiseValues(1f, null), photoMedianNoiseValues(PHOTO_MEDIAN, params("{}")))
        assertEquals(PhotoMedianNoiseValues(1f, 0f), photoMedianNoiseValues(PHOTO_DUST_SCRATCHES, params("{}")))
        assertNull(photoMedianNoiseValues(PHOTO_DUST_SCRATCHES, params("""{"radius":0}""")))
        assertNull(photoMedianNoiseValues(PHOTO_DUST_SCRATCHES, params("""{"threshold":256}""")))
        assertNull(photoMedianNoiseValues(PHOTO_MEDIAN, params("""{"radius":"12"}""")))
        assertNull(photoMedianNoiseValues("unknown", params("{}")))
    }

    @Test fun `updates retain other settings and target`() {
        val initial = params("""{"radius":3,"threshold":9,"target":"mask","layer":7}""")
        val changed = photoMedianNoiseUpdate(initial, "radius", 12f)
        assertEquals(JsonPrimitive(12), changed["radius"])
        for (key in listOf("threshold", "target", "layer")) assertEquals(initial[key], changed[key])
    }
}
