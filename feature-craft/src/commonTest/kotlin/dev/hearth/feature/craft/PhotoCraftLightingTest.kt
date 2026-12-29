package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLightingTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native default and unsupported light arrays`() {
        assertEquals(PhotoLightingValues("spot", .25f, .2f, .6f, 75f, 0f, 8f, 135f, 45f), photoLightingValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_LIGHTING))
        assertNull(photoLightingValues(params("""{"lights":[]}""")))
        assertNull(photoLightingValues(params("""{"lightType":"unknown"}""")))
        assertNull(photoLightingValues(params("""{"lightX":"0.2"}""")))
    }

    @Test fun `changing light type retains additional configuration`() {
        val initial = params("""{"lightType":"spot","lightX":0.3,"cone":30,"texture":"red","layer":7,"target":"mask"}""")
        val changed = photoLightingUpdate(initial, "lightType", JsonPrimitive("point"))
        assertEquals(JsonPrimitive("point"), changed["lightType"])
        for (key in listOf("lightX", "cone", "texture", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
