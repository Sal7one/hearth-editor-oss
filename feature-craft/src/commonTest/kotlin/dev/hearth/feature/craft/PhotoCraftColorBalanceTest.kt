package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class PhotoCraftColorBalanceTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `default tone arrays are neutral and malformed input fails closed`() {
        val neutral = PhotoColorBalance(List(3) { List(3) { 0f } }, true)
        assertEquals(neutral, photoColorBalanceValues(params("{}")))
        assertTrue(photoColorBalanceIsNeutral(params("{}")))
        assertFalse(photoColorBalanceIsNeutral(params("{\"shadows\":[0,1,0]}")))
        assertFalse(photoColorBalanceIsNeutral(params("{\"target\":\"mask\"}")))
        assertNull(photoColorBalanceValues(params("{\"midtones\":[0,0]}")))
        assertNull(photoColorBalanceValues(params("{\"midtones\":[0,\"0\",0]}")))
        assertNull(photoColorBalanceValues(params("{\"preserveLuminosity\":1}")))
    }

    @Test
    fun `editing one channel preserves peer values other tones and target`() {
        val old = params("{\"shadows\":[10,20,30],\"highlights\":[0,-5,0],\"target\":\"mask\"}")
        val next = photoColorBalanceUpdate(old, "shadows", 1, -40)!!
        assertEquals(
            params("{\"shadows\":[10,-40,30],\"highlights\":[0,-5,0],\"target\":\"mask\"}"),
            next,
        )
        assertNull(photoColorBalanceUpdate(old, "invalid", 1, 0))
        assertNull(photoColorBalanceUpdate(old, "shadows", 3, 0))
    }
}
