package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class CraftParameterDescriptionTest {
    @Test
    fun `fractional native parameters keep fractional slider precision`() {
        assertFalse(craftNumericRangeIsIntegral("0..1=0.5", JsonPrimitive(0.5)))
        assertFalse(craftNumericRangeIsIntegral("0.1..1000=1", JsonPrimitive(1)))
        assertTrue(craftNumericRangeIsIntegral("1..100=10", JsonPrimitive(10)))
    }

    @Test
    fun `unquoted and malformed literals cannot pass as JSON to native filters`() {
        assertNull(parseCraftParameters("{\"color\":foreground}"))
        assertNull(parseCraftParameters("{\"nested\":{\"values\":[1,invalid]}}"))
        assertNull(parseCraftParameters("{\"radius\":01}"))
        assertNull(parseCraftParameters("{\"radius\":NaN}"))
        assertNull(parseCraftParameters("{radius:1}"))
        assertNull(parseCraftParameters("{\"radius\":1,}"))
        assertNull(parseCraftParameters("{\"value\":\"bad\\q\"}"))
        assertNull(parseCraftParameters("{\"value\":\"bad\nvalue\"}"))
        assertNotNull(parseCraftParameters("{\"nested\":{\"values\":[1,-0.25e2,true,null,\"foreground\"]}}"))
        assertEquals(JsonPrimitive("foreground"), craftParameterEntryValue("foreground"))
        assertEquals(JsonPrimitive("01"), craftParameterEntryValue("01"))
        assertEquals(JsonPrimitive(1.5), craftParameterEntryValue("1.5"))
        assertEquals("{\"color\":foreground}", updateCraftParameter("{\"color\":foreground}", "radius", JsonPrimitive(3)))
    }
    @Test
    fun `upstream adjustment descriptions keep their neutral defaults`() {
        val defaults =
            craftDefaultParameters(
                "{\"brightness\":-150..150=0,\"contrast\":-50..100=0,\"legacy\":bool=false}"
            )
        val parsed = Json.parseToJsonElement(defaults).jsonObject
        assertEquals(JsonPrimitive(0), parsed["brightness"])
        assertEquals(JsonPrimitive(0), parsed["contrast"])
        assertEquals(JsonPrimitive(false), parsed["legacy"])
    }

    @Test
    fun `editing one field retains untouched native parameters`() {
        val raw = "{\"brightness\":10,\"contrast\":25,\"legacy\":false}"
        val updated =
            Json.parseToJsonElement(updateCraftParameter(raw, "brightness", JsonPrimitive(15)))
                .jsonObject
        assertEquals(JsonPrimitive(15), updated["brightness"])
        assertEquals(JsonPrimitive(25), updated["contrast"])
        assertEquals(JsonPrimitive(false), updated["legacy"])
    }

    @Test
    fun `descriptive defaults are not emitted as invalid JSON literals`() {
        val raw = craftDefaultParameters("{\"color\":\"#rrggbb\"=foreground,\"zoom\":number=1}")
        assertEquals("{\"zoom\":1}", raw)
        assertEquals("{\"mode\":\"normal\",\"block\":false}", craftDefaultParameters("{\"color\":\"#rrggbb\"=foreground,\"mode\":\"normal|clear\"=\"normal\",\"block\":bool=false}"))
    }

    @Test
    fun `fully applied filters have independent intensity while geometry does not`() {
        assertTrue(craftUsesIntensity("filter.blur.gaussianBlur"))
        assertEquals(100, craftDefaultIntensity("filter.blur.gaussianBlur"))
        assertEquals(0, craftDefaultIntensity("image.adjustments.invert"))
        assertTrue(craftUsesIntensity("image.adjustments.invert"))
        assertFalse(craftUsesIntensity("image.crop"))
        assertFalse(craftUsesIntensity("timeline.razor"))
    }
}
