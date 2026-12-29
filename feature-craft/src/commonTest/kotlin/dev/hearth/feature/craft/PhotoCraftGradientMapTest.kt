package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftGradientMapTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported stops stay unmodified`() {
        assertEquals(PhotoGradientMapValues("#000000", "#ffffff", false, false), photoGradientMapValues(params("{}")))
        assertNull(photoGradientMapValues(params("""{"stops":[[0,"#000000"],[0.5,"#ff0000"],[1,"#ffffff"]]}""")))
        assertNull(photoGradientMapValues(params("""{"stops":[[0,"#000000"],[1,"#gggggg"]]}""")))
        assertNull(photoGradientMapValues(params("""{"reverse":"true"}""")))
    }

    @Test fun `reverse update preserves stops and other options`() {
        val initial = params("""{"stops":[[0,"#000000"],[1,"#ffffff"]],"dither":true,"layer":42}""")
        val changed = photoGradientMapUpdate(initial, "reverse", JsonPrimitive(true))!!
        assertEquals(JsonPrimitive(true), changed["reverse"])
        for (key in listOf("stops", "dither", "layer")) assertEquals(initial[key], changed[key])
    }
}
