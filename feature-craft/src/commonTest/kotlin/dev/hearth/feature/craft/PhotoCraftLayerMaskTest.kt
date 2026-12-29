package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerMaskTest {
    private val raw = """{"hasSelection":false,"quickMask":false,"layerMaskView":null,
        "channels":{"compositeVisible":true,"target":{"kind":"composite"}},
        "activeLayer":42,"selectedLayers":[42],"layers":[{"id":42,"name":"Photo",
        "kind":"Pixel","visible":true,"opacity":1,"blend":"Normal","hasMask":false,"hearthAllLocked":false}]}"""
    private fun context(value: String) = photoCraftLayerMaskContext(Json.parseToJsonElement(value).jsonObject)

    @Test fun `only one unlocked mask-free pixel layer in composite mode is accepted`() {
        assertEquals("42", context(raw)?.target?.layer?.id)
        for (changed in listOf(
            raw.replace("\"hasMask\":false", "\"hasMask\":true"),
            raw.replace("\"hearthAllLocked\":false", "\"hearthAllLocked\":true"),
            raw.replace("\"hearthAllLocked\":false", "\"hearthAllLocked\":null"),
            raw.replace("\"kind\":\"Pixel\"", "\"kind\":\"Group\""),
            raw.replace("\"selectedLayers\":[42]", "\"selectedLayers\":[42,43]"),
            raw.replace("\"quickMask\":false", "\"quickMask\":true"),
        )) assertNull(context(changed))
    }

    @Test fun `parameters target exactly one explicit layer`() {
        val target = context(raw)!!
        val params = photoLayerMaskParameters(target)!!
        assertTrue(photoLayerMaskParametersValid(target, params))
        assertFalse(photoLayerMaskParametersValid(target, Json.parseToJsonElement("""{"layer":43}""").jsonObject))
        assertFalse(photoLayerMaskParametersValid(target, Json.parseToJsonElement("""{"layer":42,"extra":true}""").jsonObject))
    }
}
