package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftOilPaintTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid settings`() {
        assertEquals(PhotoOilPaintValues(4f, 5f, 1f, 5f, true, -60f, 1f), photoOilPaintValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_OIL_PAINT))
        assertNull(photoOilPaintValues(params("""{"scale":0}""")))
        assertNull(photoOilPaintValues(params("""{"lighting":"true"}""")))
        assertNull(photoOilPaintValues(params("""{"shine":11}""")))
    }

    @Test fun `switching lighting preserves brush parameters and target`() {
        val initial = params("""{"stylization":6,"scale":1.5,"angle":30,"layer":7,"target":"mask"}""")
        val changed = photoOilPaintUpdate(initial, "lighting", JsonPrimitive(false))
        assertEquals(JsonPrimitive(false), changed["lighting"])
        for (key in listOf("stylization", "scale", "angle", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
