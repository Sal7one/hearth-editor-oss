package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftStylizeModesTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported choices`() {
        assertEquals(PhotoStylizeModeValues("normal", null), photoStylizeModeValues(PHOTO_DIFFUSE, params("{}")))
        assertEquals(PhotoStylizeModeValues("wind", "fromRight"), photoStylizeModeValues(PHOTO_WIND, params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_WIND))
        assertNull(photoStylizeModeValues(PHOTO_DIFFUSE, params("""{"mode":"other"}""")))
        assertNull(photoStylizeModeValues(PHOTO_WIND, params("""{"direction":4}""")))
        assertNull(photoStylizeModeValues("other", params("{}")))
    }

    @Test fun `changing method retains seed direction and target`() {
        val initial = params("""{"method":"wind","direction":"fromLeft","seed":5,"layer":7,"target":"mask"}""")
        val changed = photoStylizeModeUpdate(initial, "method", "blast")
        assertEquals(JsonPrimitive("blast"), changed["method"])
        for (key in listOf("seed", "direction", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
