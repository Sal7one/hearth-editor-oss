package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftHueSaturationTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `colorize defaults to 25 but explicit zero remains grayscale and non-neutral`() {
        assertEquals(PhotoHueSaturation(0f, 0f, 0f, false), photoHueSaturationValues(params("{}")))
        assertTrue(photoHueSaturationIsNeutral(params("{}")))
        assertEquals(
            PhotoHueSaturation(0f, 25f, 0f, true),
            photoHueSaturationValues(params("{\"colorize\":true}")),
        )
        assertEquals(
            PhotoHueSaturation(0f, 0f, 0f, true),
            photoHueSaturationValues(params("{\"colorize\":true,\"saturation\":0}")),
        )
        assertFalse(photoHueSaturationIsNeutral(params("{\"colorize\":true,\"saturation\":0}")))
    }

    @Test
    fun `unknown per-color settings and invalid fields are never classified as neutral`() {
        val withRanges = params("{\"reds\":{\"hue\":20},\"hue\":0}")
        assertTrue(photoHueHasColorRanges(withRanges))
        assertNull(photoHueSaturationValues(withRanges))
        assertFalse(photoHueSaturationIsNeutral(withRanges))
        assertFalse(photoHueSaturationIsNeutral(params("{\"target\":\"mask\"}")))
        assertFalse(photoHueSaturationIsNeutral(params("{\"hue\":\"0\"}")))
        assertNull(photoHueSaturationValues(params("{\"colorize\":1}")))
    }

    @Test
    fun `updating master preserves peer and unsupported settings exactly`() {
        val before =
            params("{\"hue\":5,\"saturation\":-10,\"reds\":{\"hue\":20},\"target\":\"mask\"}")
        val after = photoHueSaturationUpdate(before, hue = 12)
        assertEquals(JsonPrimitive(12), after["hue"])
        assertEquals(before["saturation"], after["saturation"])
        assertEquals(before["reds"], after["reds"])
        assertEquals(before["target"], after["target"])
    }
}
