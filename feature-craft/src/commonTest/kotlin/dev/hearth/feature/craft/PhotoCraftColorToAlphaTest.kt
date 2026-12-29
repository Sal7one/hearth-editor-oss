package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftColorToAlphaTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `defaults match PhotoCraft and malformed settings fail closed`() {
        assertEquals(PhotoColorToAlphaValues(0f, 1f), photoColorToAlphaValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_COLOR_TO_ALPHA))
        assertNull(photoColorToAlphaValues(params("""{"color":"blue"}""")))
        assertNull(photoColorToAlphaValues(params("""{"color":[1,2,0]}""")))
        assertNull(photoColorToAlphaValues(params("""{"transparencyThreshold":-0.1}""")))
        assertNull(photoColorToAlphaValues(params("""{"opacityThreshold":"0.5"}""")))
        assertNull(photoColorToAlphaValues(params("""{"params":{"color":"#ffffff"}}""")))
    }

    @Test fun `updating one threshold keeps color other threshold and target`() {
        val original = params("""{"color":[0.2,0.4,0.6,1],"transparencyThreshold":0.2,"opacityThreshold":0.8,"layer":7}""")
        val changed = photoColorToAlphaUpdate(original, "opacityThreshold", JsonPrimitive(0.7))
        assertEquals(JsonPrimitive(0.7), changed["opacityThreshold"])
        for (key in listOf("color", "transparencyThreshold", "layer")) assertEquals(original[key], changed[key])
    }
}
