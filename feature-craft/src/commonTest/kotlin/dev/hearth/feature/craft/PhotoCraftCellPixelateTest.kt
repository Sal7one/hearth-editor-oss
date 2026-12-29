package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftCellPixelateTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid sizes`() {
        assertEquals(10f, photoCellPixelateSize(PHOTO_CRYSTALLIZE, params("{}")))
        assertEquals(5f, photoCellPixelateSize(PHOTO_POINTILLIZE, params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_POINTILLIZE))
        assertNull(photoCellPixelateSize(PHOTO_POINTILLIZE, params("""{"cellSize":2}""")))
        assertNull(photoCellPixelateSize(PHOTO_CRYSTALLIZE, params("""{"cellSize":"10"}""")))
        assertNull(photoCellPixelateSize("other", params("{}")))
    }

    @Test fun `changing cell size keeps background seed and target`() {
        val initial = params("""{"cellSize":10,"seed":12,"background":"#fff000","layer":7,"target":"mask"}""")
        val changed = photoCellPixelateUpdate(initial, 25)
        assertEquals(JsonPrimitive(25), changed["cellSize"])
        for (key in listOf("seed", "background", "layer", "target")) assertEquals(initial[key], changed[key])
    }

    @Test fun `seed controls preserve peers and reject invalid seed`() {
        assertEquals(0L, photoCellPixelateSeed(params("{}")))
        assertNull(photoCellPixelateSeed(params("""{"seed":4294967296}""")))
        assertNull(photoCellPixelateSeed(params("""{"seed":"17"}""")))
        val initial = params("""{"cellSize":15,"seed":12,"background":"#fff000","layer":7}""")
        val changed = photoCellPixelateSeedUpdate(initial, 42)
        assertEquals(JsonPrimitive(42), changed["seed"])
        for (key in listOf("cellSize", "background", "layer")) assertEquals(initial[key], changed[key])
        assertEquals(listOf("background"), photoGalleryColorKeys(PHOTO_POINTILLIZE))
    }
}
