package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftHalftoneTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid fields`() {
        assertEquals(PhotoHalftoneValues(8f, listOf(108f, 162f, 90f, 45f)), photoHalftoneValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_HALFTONE))
        assertNull(photoHalftoneValues(params("""{"maxRadius":3}""")))
        assertNull(photoHalftoneValues(params("""{"channel3":"90"}""")))
        assertNull(photoHalftoneValues(params("""{"channel1":361}""")))
    }

    @Test fun `changing one screen angle keeps other angles and target`() {
        val initial = params("""{"maxRadius":10,"channel1":90,"channel2":45,"layer":7,"target":"mask"}""")
        val changed = photoHalftoneUpdate(initial, "channel1", 60)
        assertEquals(JsonPrimitive(60), changed["channel1"])
        for (key in listOf("maxRadius", "channel2", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
