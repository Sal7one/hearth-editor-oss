package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftShapeBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and validation`() {
        assertEquals(PhotoShapeBlurValues(10f, "circle"), photoShapeBlurValues(params("{}")))
        assertEquals(PhotoShapeBlurValues(30f, "heart"), photoShapeBlurValues(params("""{"radius":30,"shape":"heart"}""")))
        assertNull(photoShapeBlurValues(params("""{"radius":4}""")))
        assertNull(photoShapeBlurValues(params("""{"radius":"10"}""")))
        assertNull(photoShapeBlurValues(params("""{"shape":"other"}""")))
    }

    @Test fun `shape update retains radius and target`() {
        val initial = params("""{"radius":25,"shape":"circle","layer":7,"target":"mask"}""")
        val changed = photoShapeBlurUpdate(initial, "shape", JsonPrimitive("heart"))
        assertEquals(JsonPrimitive("heart"), changed["shape"])
        for (key in listOf("radius", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
