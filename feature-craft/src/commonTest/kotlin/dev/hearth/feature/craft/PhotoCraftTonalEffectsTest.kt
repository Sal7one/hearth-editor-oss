package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftTonalEffectsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    private val posterize = "image.adjustments.posterize"
    private val threshold = "image.adjustments.threshold"

    @Test
    fun `native defaults clamping rounding and malformed input are represented`() {
        assertEquals(4, photoTonalEffectValue(posterize, params("{}")))
        assertEquals(128, photoTonalEffectValue(threshold, params("{}")))
        assertEquals(2, photoTonalEffectValue(posterize, params("{\"levels\":1}")))
        assertEquals(129, photoTonalEffectValue(threshold, params("{\"level\":128.6}")))
        assertNull(photoTonalEffectValue(threshold, params("{\"level\":\"128\"}")))
        assertNull(photoTonalEffectValue("other", params("{}")))
    }

    @Test
    fun `changing or resetting one tonal value preserves the target`() {
        val old = params("{\"level\":140,\"target\":\"mask\"}")
        val next = photoTonalEffectUpdate(threshold, old, 90)!!
        assertEquals(JsonPrimitive(90), next["level"])
        assertEquals(old["target"], next["target"])
        val repaired =
            photoTonalEffectReset(threshold, params("{\"level\":\"bad\",\"target\":\"mask\"}"))!!
        assertEquals(JsonPrimitive(128), repaired["level"])
        assertEquals(old["target"], repaired["target"])
    }
}
