package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLensFlareTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and validation`() {
        assertEquals(PhotoLensFlareValues(100f, .5f, .5f, "zoom"), photoLensFlareValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_LENS_FLARE))
        assertNull(photoLensFlareValues(params("""{"brightness":9}""")))
        assertNull(photoLensFlareValues(params("""{"centerY":2}""")))
        assertNull(photoLensFlareValues(params("""{"lens":"other"}""")))
    }

    @Test fun `position change retains lens and target`() {
        val initial = params("""{"brightness":130,"lens":"prime35","layer":7,"target":"mask"}""")
        val changed = photoLensFlareUpdate(initial, "centerX", JsonPrimitive(.25))
        assertEquals(JsonPrimitive(.25), changed["centerX"])
        for (key in listOf("brightness", "lens", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
