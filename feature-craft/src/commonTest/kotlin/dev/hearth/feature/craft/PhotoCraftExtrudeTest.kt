package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftExtrudeTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `PhotoCraft defaults and invalid parameters`() {
        assertEquals(PhotoExtrudeValues("blocks", 30f, 30f, "random", false, false, 0), photoExtrudeValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_EXTRUDE))
        assertNull(photoExtrudeValues(params("""{"type":"other"}""")))
        assertNull(photoExtrudeValues(params("""{"size":1}""")))
        assertNull(photoExtrudeValues(params("""{"seed":4294967296}""")))
        assertNull(photoExtrudeValues(params("""{"solidFrontFaces":"true"}""")))
    }

    @Test fun `changing depth preserves all peers and target`() {
        val initial = params("""{"type":"pyramids","size":45,"depth":20,"seed":17,"layer":7}""")
        val changed = photoExtrudeUpdate(initial, "depth", JsonPrimitive(40))
        assertEquals(JsonPrimitive(40), changed["depth"])
        for (key in listOf("type", "size", "seed", "layer")) assertEquals(initial[key], changed[key])
    }
}
