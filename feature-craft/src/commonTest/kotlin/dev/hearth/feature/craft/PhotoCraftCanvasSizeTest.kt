package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftCanvasSizeTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `original dimensions are neutral while default anchor and extension stay editable`() {
        assertTrue(photoCanvasIsNeutral(obj("{}"), 640, 480))
        val params = obj("""{"anchor":"topLeft","extensionColor":"transparent"}""")
        assertTrue(photoCanvasIsNeutral(params, 640, 480))
        val current = photoCanvasSettings(params, 640, 480)!!
        val grown = photoCanvasUpdate(params, 640, 480, current.copy(width = 740))!!
        assertEquals(JsonPrimitive(740), grown["width"])
        assertEquals(JsonPrimitive(480), grown["height"])
        assertEquals(JsonPrimitive("topLeft"), grown["anchor"])
        assertEquals(JsonPrimitive("transparent"), grown["extensionColor"])
        assertFalse(photoCanvasIsNeutral(grown, 640, 480))
    }

    @Test
    fun `invalid and unrepresented native options fail closed`() {
        listOf(
            """{"width":0}""", """{"width":1.5}""", """{"width":"640"}""",
            """{"height":null}""", """{"relative":true}""", """{"relative":null}""",
            """{"anchor":"topleft"}""", """{"extensionColor":"#ffffff"}""", """{"other":1}""",
        ).forEach { raw ->
            assertNull(photoCanvasSettings(obj(raw), 640, 480), raw)
            assertFalse(photoCanvasIsNeutral(obj(raw), 640, 480), raw)
        }
        assertNull(photoCanvasUpdate(obj("{}"), 640, 480, PhotoCanvasSettings(300_001, 480, "center", "black")))
        assertFalse(photoCanvasCanReplace(setOf("image.crop")))
        assertFalse(photoCanvasCanReplace(setOf("layer.setProps")))
        assertTrue(photoCanvasCanReplace(setOf("image.canvasSize")))
    }
}
