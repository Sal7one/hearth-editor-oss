package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftMosaicTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native default and supported limits`() {
        assertEquals(10f, photoMosaicCellSize(params("{}")))
        assertEquals(200f, photoMosaicCellSize(params("""{"cellSize":200}""")))
        assertNull(photoMosaicCellSize(params("""{"cellSize":1}""")))
        assertNull(photoMosaicCellSize(params("""{"cellSize":201}""")))
        assertNull(photoMosaicCellSize(params("""{"cellSize":"20"}""")))
    }

    @Test fun `changing size preserves target and other settings`() {
        val initial = params("""{"cellSize":10,"layer":42,"target":"mask"}""")
        val changed = photoMosaicUpdate(initial, 25)
        assertEquals(JsonPrimitive(25), changed["cellSize"])
        assertEquals(initial["layer"], changed["layer"])
        assertEquals(initial["target"], changed["target"])
    }
}
