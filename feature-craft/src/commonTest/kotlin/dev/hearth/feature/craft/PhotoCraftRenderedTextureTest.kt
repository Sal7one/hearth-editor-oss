package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftRenderedTextureTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and bounded seeds`() {
        assertEquals(PhotoRenderedTextureValues(0, null, null), photoRenderedTextureValues(PHOTO_CLOUDS, params("{}")))
        assertEquals(PhotoRenderedTextureValues(0, 16f, 4f), photoRenderedTextureValues(PHOTO_FIBERS, params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_FIBERS))
        assertNull(photoRenderedTextureValues(PHOTO_CLOUDS, params("""{"seed":4294967296}""")))
        assertNull(photoRenderedTextureValues(PHOTO_FIBERS, params("""{"variance":0}""")))
        assertNull(photoRenderedTextureValues("unknown", params("{}")))
    }

    @Test fun `seed updates retain custom colors and target`() {
        val initial = params("""{"seed":0,"variance":20,"foreground":"#ff0000","layer":7,"target":"mask"}""")
        val changed = photoRenderedTextureUpdate(initial, "seed", JsonPrimitive(42))
        assertEquals(JsonPrimitive(42), changed["seed"])
        for (key in listOf("variance", "foreground", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
