package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftPathBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported paths`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_PATH_BLUR))
        assertEquals(PhotoPathBlurValues(50f, 0f, .2f, .5f, .8f, .5f), photoPathBlurValues(params("{}")))
        assertNull(photoPathBlurValues(params("""{"paths":[]}""")))
        assertNull(photoPathBlurValues(params("""{"speed":501}""")))
        assertNull(photoPathBlurValues(params("""{"endY":"0.5"}""")))
    }

    @Test fun `path update retains settings and target`() {
        val initial = params("""{"speed":40,"startX":0.2,"endY":0.5,"layer":7,"target":"mask"}""")
        val changed = photoPathBlurUpdate(initial, "endX", .7)
        assertEquals(JsonPrimitive(.7), changed["endX"])
        for (key in listOf("speed", "startX", "endY", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
