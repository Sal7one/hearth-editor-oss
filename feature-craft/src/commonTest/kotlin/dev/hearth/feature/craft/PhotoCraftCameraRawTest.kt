package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftCameraRawTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `default represented controls are neutral and unknown settings never disappear`() {
        assertTrue(photoCameraRawIsNeutral(photoCameraRawDefaults()))
        assertTrue(photoCameraRawIsNeutral(params("""{"exposure":0,"temperature":0,"layer":42}""")))
        assertFalse(photoCameraRawIsNeutral(params("""{"exposure":0.1}""")))
        assertFalse(photoCameraRawIsNeutral(params("""{"pointCurve":[[0,0],[255,255]]}""")))
        assertNull(photoCameraRawValues(params("""{"noiseColor":101}""")))
        assertNull(photoCameraRawValues(params("""{"exposure":"0"}""")))
        assertNull(photoCameraRawValues(params("""{"layer":-1}""")))
    }

    @Test fun `updating one slider retains other settings and target`() {
        val initial = params("""{"exposure":0.5,"temperature":10,"layer":42}""")
        val changed = photoCameraRawUpdate(initial, "contrast", 20f)!!
        assertEquals(JsonPrimitive(20f), changed["contrast"])
        for (key in listOf("exposure", "temperature", "layer")) assertEquals(initial[key], changed[key])
        assertNull(photoCameraRawUpdate(initial, "unsupported", 0f))
    }
}
