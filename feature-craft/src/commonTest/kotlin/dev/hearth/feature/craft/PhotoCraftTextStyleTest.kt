package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftTextStyleTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `styled empty text remains an unsaved draft and editing retains style`() {
        val colored = photoTextStyleUpdate(obj("{}"), 500, 300, "color", JsonPrimitive("#ff3333"))!!
        assertTrue(photoStyledTextIsEmpty(colored, 500, 300))
        val bold = photoTextStyleUpdate(colored, 500, 300, "fauxBold", JsonPrimitive(true))!!
        val text = photoStyledTextUpdate(bold, 500, 300, text = "مرحبا", size = 40.0)!!
        assertFalse(photoStyledTextIsEmpty(text, 500, 300))
        assertEquals(JsonPrimitive("#ff3333"), text["color"])
        assertEquals(JsonPrimitive(true), text["fauxBold"])
        assertEquals("مرحبا", photoStyledTextValues(text, 500, 300)?.text)
        val inherited = photoTextStyleUpdate(text, 500, 300, "color", null)!!
        assertNull(inherited["color"])
        assertEquals(JsonPrimitive(true), inherited["fauxBold"])
    }

    @Test
    fun `advanced invalid and unrepresented settings remain untouched`() {
        listOf(
            """{"text":"","warpStyle":"arc"}""",
            """{"text":"","boxWidth":240}""",
            """{"fauxBold":"yes"}""",
            """{"fauxBold":"true"}""",
            """{"color":null}""",
            """{"color":"red"}""",
        ).forEach {
            assertNull(photoTextStyleBase(obj(it), 500, 300), it)
            assertFalse(photoStyledTextIsEmpty(obj(it), 500, 300), it)
        }
        assertNull(photoTextStyleUpdate(obj("{}"), 500, 300, "underline", JsonPrimitive("yes")))
        assertNull(photoTextStyleUpdate(obj("{}"), 500, 300, "warpStyle", JsonPrimitive("arc")))
        assertNull(photoTextStyleUpdate(obj("{}"), 500, 300, "boxWidth", JsonPrimitive(240)))

        val arabicFont = photoTextStyleUpdate(obj("{}"), 500, 300, "font", JsonPrimitive("Amiri"))!!
        assertEquals(JsonPrimitive("Amiri"), arabicFont["font"])
        assertTrue(photoStyledTextIsEmpty(arabicFont, 500, 300))
        val edited = photoStyledTextUpdate(arabicFont, 500, 300, text = "مرحبا")!!
        assertEquals(JsonPrimitive("Amiri"), edited["font"])
        assertEquals("مرحبا", photoStyledTextValues(edited, 500, 300)?.text)
    }
}
