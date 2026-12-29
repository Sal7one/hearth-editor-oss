package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerPropertiesTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    private val target = PhotoCraftLayerTarget("42", "Photo", true, 0.75)

    @Test
    fun `snapshot requires one selected exact active layer even in nested groups`() {
        val valid =
            params(
                """{"activeLayer":42,"selectedLayers":[42],"layers":[{"id":7,"children":[{"id":42,"name":"Photo","visible":true,"opacity":0.75}]}]}"""
            )
        assertEquals(target, photoCraftLayerTarget(valid))
        assertNull(
            photoCraftLayerTarget(
                params(
                    """{"activeLayer":42,"selectedLayers":[42,7],"layers":[{"id":42,"name":"Photo","visible":true,"opacity":0.75}]}"""
                )
            )
        )
        assertNull(
            photoCraftLayerTarget(
                params(
                    """{"activeLayer":42,"selectedLayers":[42],"layers":[{"id":42,"name":"Photo","visible":true,"opacity":75}]}"""
                )
            )
        )
        assertNull(
            photoCraftLayerTarget(
                params(
                    """{"activeLayer":"42","selectedLayers":[42],"layers":[{"id":42,"name":"Photo","visible":true,"opacity":0.75}]}"""
                )
            )
        )
    }

    @Test
    fun `changes use explicit numeric target and opacity is native fraction`() {
        val visible =
            photoLayerPropertyUpdate(target, params("{}"), pending = false, visible = false)!!
        assertEquals(JsonPrimitive(42), visible["layer"])
        assertEquals(JsonPrimitive(false), visible["visible"])
        assertNull(visible["opacity"], "visibility changes must not round the stored opacity")
        val both = photoLayerPropertyUpdate(target, visible, pending = true, opacityPercent = 50)!!
        assertEquals(JsonPrimitive(0.5), both["opacity"])
        assertEquals(JsonPrimitive(false), both["visible"])
        assertFalse(photoLayerPropsAreUnchanged(target, both))
        assertTrue(
            photoLayerPropsAreUnchanged(
                target,
                params("{\"layer\":42,\"visible\":true,\"opacity\":0.75}"),
            )
        )
    }

    @Test
    fun `wrong target multiple layers and hidden native properties cannot be overwritten`() {
        assertNull(
            photoLayerPropertyUpdate(
                target,
                params("{\"layer\":43}"),
                pending = true,
                opacityPercent = 50,
            )
        )
        assertNull(
            photoLayerPropertyUpdate(
                target,
                params("{\"layers\":[42,43]}"),
                pending = true,
                opacityPercent = 50,
            )
        )
        assertNull(
            photoLayerPropertyUpdate(
                target,
                params("{\"layer\":42,\"blend\":\"Multiply\"}"),
                pending = true,
                opacityPercent = 50,
            )
        )
        assertNull(
            photoLayerPropertyUpdate(
                target,
                params("{\"layer\":42,\"opacity\":75}"),
                pending = true,
                visible = false,
            )
        )
        assertNull(photoLayerPropertyUpdate(target, params("{}"), pending = true, visible = false))
    }
}
