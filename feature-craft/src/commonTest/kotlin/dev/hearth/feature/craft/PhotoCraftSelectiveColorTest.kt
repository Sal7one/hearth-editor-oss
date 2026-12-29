package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftSelectiveColorTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `native flat fields override only their selected color range`() {
        val raw =
            params("{\"reds\":[1,2,3,4],\"greens\":[5,6,7,8],\"colors\":\"reds\",\"cyan\":25}")
        val value = photoSelectiveColorValues(raw)!!
        assertEquals(listOf(25f, 2f, 3f, 4f), value.rows[0])
        assertEquals(listOf(5f, 6f, 7f, 8f), value.rows[2])
        val changed = photoSelectiveColorUpdate(raw, "reds", 0, 50)!!
        assertEquals(JsonPrimitive(50), changed["cyan"])
        assertEquals(raw["reds"], changed["reds"])
        val green = photoSelectiveColorUpdate(changed, "greens", 1, -30)!!
        assertEquals(JsonPrimitive(50), green["cyan"])
        assertEquals(params("{\"v\":[5,-30,7,8]}")["v"], green["greens"])
    }

    @Test
    fun `invalid unknown and nonzero ranges cannot be removed as neutral`() {
        assertTrue(photoSelectiveColorIsNeutral(params("{}")))
        assertTrue(photoSelectiveColorIsNeutral(params("{\"colors\":\"reds\",\"cyan\":0}")))
        assertFalse(photoSelectiveColorIsNeutral(params("{\"blues\":[0,0,1,0]}")))
        assertFalse(photoSelectiveColorIsNeutral(params("{\"target\":\"mask\"}")))
        assertNull(photoSelectiveColorValues(params("{\"reds\":[0,0,0]}")))
        assertNull(photoSelectiveColorValues(params("{\"colors\":\"reds\",\"cyan\":\"0\"}")))
        assertNull(photoSelectiveColorValues(params("{\"cyan\":5}")))
    }
}
