package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftBlackWhiteTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `default mix and tint follow the pinned PhotoCraft command`() {
        assertEquals(
            PhotoBlackWhite(listOf(40f, 60f, 40f, 60f, 20f, 80f), false),
            photoBlackWhiteValues(params("{}")),
        )
        assertEquals(-200f, photoBlackWhiteValues(params("{\"reds\":-500}"))!!.weights.first())
        assertNull(photoBlackWhiteValues(params("{\"reds\":\"40\"}")))
        assertNull(photoBlackWhiteValues(params("{\"tint\":\"true\"}")))
        assertNull(photoBlackWhiteValues(params("{\"tintColor\":\"invalid\"}")))
        assertTrue(
            photoBlackWhiteValues(params("{\"tint\":true,\"tintColor\":[0.2,0.4,0.7]}"))!!.tint
        )
    }

    @Test
    fun `adjusting one channel or resetting keeps target and unrelated settings`() {
        val old =
            params(
                "{\"reds\":10,\"greens\":21,\"tint\":true,\"tintColor\":\"#e9bc94\",\"target\":\"mask\"}"
            )
        val next = photoBlackWhiteUpdate(old, weight = "reds" to 50)
        assertEquals(JsonPrimitive(50), next["reds"])
        assertEquals(JsonPrimitive(21), next["greens"])
        assertEquals(JsonPrimitive("#e9bc94"), next["tintColor"])
        assertEquals(JsonPrimitive("mask"), next["target"])
        val reset = photoBlackWhiteReset(next)
        assertEquals(JsonPrimitive(40), reset["reds"])
        assertEquals(JsonPrimitive(false), reset["tint"])
        assertNull(reset["tintColor"])
        assertEquals(JsonPrimitive("mask"), reset["target"])
    }
}
