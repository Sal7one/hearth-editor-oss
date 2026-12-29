package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftRadialBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `defaults and native limits`() {
        assertEquals(PhotoRadialBlurValues(10f, "spin", "good", 0.5f, 0.5f), photoRadialBlurValues(params("{}")))
        assertNull(photoRadialBlurValues(params("""{"amount":0}""")))
        assertNull(photoRadialBlurValues(params("""{"method":"other"}""")))
        assertNull(photoRadialBlurValues(params("""{"quality":null}""")))
        assertNull(photoRadialBlurValues(params("""{"centerX":1.1}""")))
        assertNull(photoRadialBlurValues(params("""{"centerY":"0.5"}""")))
    }

    @Test fun `updating center preserves blur settings and target`() {
        val initial = params("""{"amount":25,"method":"zoom","quality":"best","centerY":0.3,"layer":42,"target":"pixels"}""")
        val changed = photoRadialBlurUpdate(initial, "centerX", JsonPrimitive(0.25f))
        assertEquals(JsonPrimitive(0.25f), changed["centerX"])
        for (key in listOf("amount", "method", "quality", "centerY", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
