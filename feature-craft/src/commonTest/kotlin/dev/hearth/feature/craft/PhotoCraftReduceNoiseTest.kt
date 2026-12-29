package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftReduceNoiseTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and strict parameter bounds`() {
        assertEquals(PhotoReduceNoiseValues(6f, 60f, 45f, 25f, false), photoReduceNoiseValues(params("{}")))
        assertNull(photoReduceNoiseValues(params("""{"strength":11}""")))
        assertNull(photoReduceNoiseValues(params("""{"preserveDetails":-1}""")))
        assertNull(photoReduceNoiseValues(params("""{"reduceColorNoise":"10"}""")))
        assertNull(photoReduceNoiseValues(params("""{"removeJpegArtifact":null}""")))
        assertNull(photoReduceNoiseValues(params("""{"removeJpegArtifact":"true"}""")))
    }

    @Test fun `changing one parameter preserves other settings`() {
        val initial = params("""{"strength":8,"preserveDetails":50,"removeJpegArtifact":true,"target":"pixels"}""")
        val updated = photoReduceNoiseUpdate(initial, "reduceColorNoise", JsonPrimitive(20))
        assertEquals(JsonPrimitive(20), updated["reduceColorNoise"])
        assertEquals(initial["strength"], updated["strength"])
        assertEquals(initial["preserveDetails"], updated["preserveDetails"])
        assertEquals(initial["removeJpegArtifact"], updated["removeJpegArtifact"])
        assertEquals(initial["target"], updated["target"])
    }
}
