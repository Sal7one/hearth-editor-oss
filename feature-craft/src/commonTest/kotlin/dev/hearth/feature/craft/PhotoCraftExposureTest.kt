package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftExposureTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `default gamma is one and native numerical bounds are reflected`() {
        assertEquals(PhotoExposure(0f, 0f, 1f), photoExposureValues(params("{}")))
        assertEquals(
            PhotoExposure(20f, -0.5f, 0.01f),
            photoExposureValues(params("{\"exposure\":25,\"offset\":-1,\"gamma\":0}")),
        )
        assertTrue(photoExposureIsNeutral(params("{\"exposure\":null,\"offset\":0,\"gamma\":1}")))
        assertFalse(photoExposureIsNeutral(params("{\"gamma\":0.9}")))
        assertFalse(photoExposureIsNeutral(params("{\"gamma\":\"1\"}")))
        assertNull(photoExposureValues(params("{\"offset\":true}")))
    }

    @Test
    fun `editing one parameter retains other values and the native target`() {
        val before = params("{\"exposure\":2,\"offset\":0.1,\"gamma\":1.5,\"target\":\"mask\"}")
        val after = photoExposureUpdate(before, offset = 0.2)
        assertEquals(JsonPrimitive(2), after["exposure"])
        assertEquals(JsonPrimitive(0.2), after["offset"])
        assertEquals(JsonPrimitive(1.5), after["gamma"])
        assertEquals(JsonPrimitive("mask"), after["target"])
    }
}
