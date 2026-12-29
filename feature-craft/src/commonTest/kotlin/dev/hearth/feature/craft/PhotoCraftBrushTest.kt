package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftBrushTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `overrides preserve peers and default removes only selected override`() {
        val base = obj("""{"fill":false,"mode":"normal","zoom":1,"size":40,"opacity":0.5}""")
        assertTrue(photoBrushParametersAreSimple(base))
        val color = photoBrushOverride(base, "color", JsonPrimitive("#ff3333"))!!
        assertEquals(JsonPrimitive(40), color["size"])
        assertEquals(JsonPrimitive(0.5), color["opacity"])
        val restore = photoBrushOverride(color, "size", null)!!
        assertNull(restore["size"])
        assertEquals(JsonPrimitive("#ff3333"), restore["color"])
        assertEquals(JsonPrimitive("normal"), restore["mode"])
    }

    @Test
    fun `invalid and unrepresented brush options do not silently change`() {
        listOf(
            """{"size":0}""", """{"size":5001}""", """{"opacity":"1"}""",
            """{"hardness":null}""", """{"fill":true}""", """{"mode":"clear"}""",
            """{"brush":{}}""", """{"color":"#123456"}""", """{"zoom":0}""",
        ).forEach { assertFalse(photoBrushParametersAreSimple(obj(it)), it) }
        assertNull(photoBrushOverride(obj("{}"), "opacity", JsonPrimitive(1.1)))
        assertNull(photoBrushOverride(obj("{}"), "mode", JsonPrimitive("normal")))
    }
}
