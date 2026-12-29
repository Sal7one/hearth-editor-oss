package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftBrightnessContrastTest {
    @Test
    fun `defaults are neutral and native ranges depend on legacy`() {
        assertEquals(
            PhotoBrightnessContrast(0f, 0f, false),
            photoBrightnessContrastValues(Json.parseToJsonElement("{}").jsonObject),
        )
        assertEquals(
            PhotoBrightnessContrast(150f, -50f, false),
            photoBrightnessContrastValues(
                Json.parseToJsonElement("{\"brightness\":999,\"contrast\":-80}").jsonObject
            ),
        )
        assertEquals(
            PhotoBrightnessContrast(0f, -80f, true),
            photoBrightnessContrastValues(
                Json.parseToJsonElement("{\"contrast\":-80,\"legacy\":true}").jsonObject
            ),
        )
        assertNull(
            photoBrightnessContrastValues(
                Json.parseToJsonElement("{\"brightness\":\"3\"}").jsonObject
            )
        )
        assertNull(
            photoBrightnessContrastValues(
                Json.parseToJsonElement("{\"legacy\":\"true\"}").jsonObject
            )
        )
        assertTrue(photoBrightnessContrastIsNeutral(Json.parseToJsonElement("{}").jsonObject))
        assertTrue(
            photoBrightnessContrastIsNeutral(
                Json.parseToJsonElement("{\"legacy\":true}").jsonObject
            )
        )
        assertFalse(
            photoBrightnessContrastIsNeutral(
                Json.parseToJsonElement("{\"brightness\":1}").jsonObject
            )
        )
        assertFalse(
            photoBrightnessContrastIsNeutral(
                Json.parseToJsonElement("{\"brightness\":\"0\"}").jsonObject
            )
        )
    }

    @Test
    fun `one control preserves other values and exact native target`() {
        val old =
            Json.parseToJsonElement(
                    "{\"brightness\":5,\"contrast\":18,\"legacy\":true,\"target\":\"mask\"}"
                )
                .jsonObject
        val next = photoBrightnessContrastUpdate(old, brightness = 10)
        assertEquals(JsonPrimitive(10), next["brightness"])
        assertEquals(JsonPrimitive(18), next["contrast"])
        assertEquals(JsonPrimitive(true), next["legacy"])
        assertEquals(JsonPrimitive("mask"), next["target"])
    }
}
