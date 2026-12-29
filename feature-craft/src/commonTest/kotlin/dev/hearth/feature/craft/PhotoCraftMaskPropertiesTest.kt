package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftMaskPropertiesTest {
    private val raw = """{"hasSelection":false,"quickMask":false,"layerMaskView":null,
        "channels":{"compositeVisible":true,"target":{"kind":"composite"}},
        "activeLayer":42,"selectedLayers":[42],"layers":[{"id":42,"name":"Photo",
        "kind":"Pixel","visible":true,"opacity":1,"blend":"Normal","hasMask":true,"hearthAllLocked":false,
        "hearthMaskProperties":{"enabled":true,"density":0.7,"feather":2}}]}"""
    private fun snapshot(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun `only an inspected enabled unlocked mask can be edited`() {
        assertEquals(0.7f, photoCraftMaskPropertiesContext(snapshot(raw))?.density)
        for (changed in listOf(
            raw.replace("\"hasMask\":true", "\"hasMask\":false"),
            raw.replace("\"hearthAllLocked\":false", "\"hearthAllLocked\":true"),
            raw.replace("\"enabled\":true", "\"enabled\":false"),
            raw.replace("\"density\":0.7", "\"density\":null"),
            raw.replace("\"quickMask\":false", "\"quickMask\":true"),
        )) assertNull(photoCraftMaskPropertiesContext(snapshot(changed)))
    }

    @Test fun `neutral values remove draft and changes preserve the untouched property`() {
        val context = photoCraftMaskPropertiesContext(snapshot(raw))!!
        val initial = PhotoCraftMaskPropertiesValues(context.density * 100f, context.feather)
        val neutral = photoMaskPropertiesParameters(context, initial)!!
        assertEquals(setOf("layer"), neutral.keys)
        assertTrue(photoMaskPropertiesAreUnchanged(context, neutral))
        val feather = photoMaskPropertiesParameters(context, initial.copy(feather = 5f))!!
        assertEquals(setOf("layer", "feather"), feather.keys)
        assertEquals(JsonPrimitive(5f), feather["feather"])
        assertFalse(photoMaskPropertiesAreUnchanged(context, feather))
        val density = photoMaskPropertiesParameters(context, initial.copy(density = 25f))!!
        assertEquals(setOf("layer", "density"), density.keys)
        assertNull(photoMaskPropertiesValues(context, snapshot("""{"layer":42,"feather":1001}""")))
        assertNull(photoMaskPropertiesValues(context, snapshot("""{"layer":43,"density":50}""")))
    }
}
