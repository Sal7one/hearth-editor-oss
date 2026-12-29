package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLensBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `defaults and unsupported depth settings`() {
        assertEquals(PhotoLensBlurValues(15f, "hexagon", 0f, 0f, 0f, 255f, 0f, "uniform", false), photoLensBlurValues(params("{}")))
        assertNull(photoLensBlurValues(params("""{"depthMap":"layerMask"}""")))
        assertNull(photoLensBlurValues(params("""{"depthMap":"channel","depthChannel":1}""")))
        assertNull(photoLensBlurValues(params("""{"shape":"circle"}""")))
        assertNull(photoLensBlurValues(params("""{"threshold":256}""")))
        assertNull(photoLensBlurValues(params("""{"monochromatic":"true"}""")))
    }

    @Test fun `slider changes retain peer settings and target`() {
        val initial = params("""{"radius":15,"shape":"triangle","noise":5,"seed":42,"layer":7,"target":"pixels"}""")
        val changed = photoLensBlurUpdate(initial, "radius", JsonPrimitive(20))
        assertEquals(JsonPrimitive(20), changed["radius"])
        for (key in listOf("shape", "noise", "seed", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
