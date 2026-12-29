package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftSmartBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `defaults and strict native ranges`() {
        assertEquals(PhotoSmartBlurValues(3f, 25f, "high", "normal"), photoSmartBlurValues(params("{}")))
        assertNull(photoSmartBlurValues(params("""{"radius":0}""")))
        assertNull(photoSmartBlurValues(params("""{"threshold":101}""")))
        assertNull(photoSmartBlurValues(params("""{"quality":"best"}""")))
        assertNull(photoSmartBlurValues(params("""{"mode":null}""")))
    }

    @Test fun `updating quality retains other settings and target`() {
        val initial = params("""{"radius":5,"threshold":12,"mode":"edgeOnly","layer":42,"target":"pixels"}""")
        val result = photoSmartBlurUpdate(initial, "quality", JsonPrimitive("medium"))
        assertEquals(JsonPrimitive("medium"), result["quality"])
        for (key in listOf("radius", "threshold", "mode", "layer", "target")) assertEquals(initial[key], result[key])
    }
}
