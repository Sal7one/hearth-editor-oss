package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftVibranceTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `neutral defaults, native clamping and invalid values match PhotoCraft`() {
        assertEquals(PhotoVibrance(0f, 0f), photoVibranceValues(params("{}")))
        assertEquals(
            PhotoVibrance(100f, -100f),
            photoVibranceValues(params("{\"vibrance\":120,\"saturation\":-140}")),
        )
        assertTrue(photoVibranceIsNeutral(params("{\"vibrance\":null,\"saturation\":0}")))
        assertFalse(photoVibranceIsNeutral(params("{\"saturation\":1}")))
        assertFalse(photoVibranceIsNeutral(params("{\"vibrance\":\"0\"}")))
        assertNull(photoVibranceValues(params("{\"saturation\":false}")))
    }

    @Test
    fun `changing vibrance retains saturation and exact target`() {
        val before = params("{\"vibrance\":10,\"saturation\":-35,\"target\":\"mask\"}")
        val after = photoVibranceUpdate(before, vibrance = 15)
        assertEquals(JsonPrimitive(15), after["vibrance"])
        assertEquals(JsonPrimitive(-35), after["saturation"])
        assertEquals(JsonPrimitive("mask"), after["target"])
    }
}
