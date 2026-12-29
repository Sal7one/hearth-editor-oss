package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerBlendTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun snapshot(kind: String = "Pixel", blend: String = "Normal") = obj(
        """{"activeLayer":42,"selectedLayers":[42],"layers":[{"id":42,"name":"Photo","kind":"$kind","visible":true,"opacity":0.75,"blend":"$blend"}]}"""
    )

    @Test
    fun `snapshot rejects unknown modes and group-only mode on raster`() {
        assertEquals("Normal", photoCraftLayerBlendTarget(snapshot())?.blend)
        assertEquals("Pixel", photoCraftLayerBlendTarget(snapshot())?.kind)
        assertNull(photoCraftLayerBlendTarget(snapshot(blend = "Pass Through")))
        assertEquals(true, photoCraftLayerBlendTarget(snapshot("Group", "Pass Through"))?.isGroup)
        assertEquals("Group", photoCraftLayerBlendTarget(snapshot("Group", "Pass Through"))?.kind)
        assertNull(photoCraftLayerBlendTarget(snapshot(blend = "unknown")))
        assertNull(photoCraftLayerBlendTarget(snapshot(kind = "Unknown")))
    }

    @Test
    fun `blend change retains peer properties and requires exact target`() {
        val target = photoCraftLayerBlendTarget(snapshot())!!
        val old = obj("""{"layer":42,"visible":false,"opacity":0.5}""")
        val next = photoLayerBlendUpdate(target, old, true, "Multiply")!!
        assertEquals(JsonPrimitive(false), next["visible"])
        assertEquals(JsonPrimitive(0.5), next["opacity"])
        assertEquals(JsonPrimitive("Multiply"), next["blend"])
        assertNull(photoLayerBlendUpdate(target, obj("""{"layer":43}"""), true, "Multiply"))
        assertNull(photoLayerBlendUpdate(target, obj("""{"layer":42,"fill":0.5}"""), true, "Multiply"))
        assertNull(photoLayerBlendUpdate(target, old, true, "Pass Through"))
        assertFalse(photoLayerBlendPropsAreUnchanged(target, next))
        assertTrue(photoLayerBlendPropsAreUnchanged(target, obj("""{"layer":42,"blend":"Normal"}""")))
    }

    @Test
    fun `visibility and opacity updates retain and validate staged blend`() {
        val target = photoCraftLayerBlendTarget(snapshot())!!
        val blend = photoLayerBlendUpdate(target, obj("{}"), false, "Multiply")!!
        val hidden = photoLayerPropertyUpdate(target.layer, blend, true, visible = false, blendTarget = target)!!
        val dimmed = photoLayerPropertyUpdate(target.layer, hidden, true, opacityPercent = 30, blendTarget = target)!!
        assertEquals(JsonPrimitive("Multiply"), dimmed["blend"])
        assertEquals(JsonPrimitive(false), dimmed["visible"])
        assertEquals(JsonPrimitive(0.3), dimmed["opacity"])
        assertTrue(photoLayerBlendPropsAreValid(target, dimmed))
        assertNull(photoLayerPropertyUpdate(target.layer, blend, true, visible = false))
        assertNull(photoLayerPropertyUpdate(target.layer, obj("""{"layer":42,"blend":"Pass Through"}"""), true, visible = false, blendTarget = target))
        assertFalse(photoLayerBlendPropsAreValid(target, obj("""{"layer":43,"blend":"Multiply"}""")))
        assertFalse(photoLayerBlendPropsAreValid(target, obj("""{"blend":"Multiply"}""")))
        assertFalse(photoLayerBlendPropsAreValid(target, obj("""{"layer":42,"blend":"Multiply","fill":0.5}""")))
        assertFalse(photoLayerBlendPropsAreValid(target, obj("""{"layer":42,"blend":null}""")))
        val group = photoCraftLayerBlendTarget(snapshot("Group", "Pass Through"))!!
        assertTrue(photoLayerBlendPropsAreValid(group, obj("""{"layer":42,"blend":"Pass Through"}""")))
        val otherLayer = group.copy(layer = group.layer.copy(id = "43"))
        assertNull(photoLayerPropertyUpdate(target.layer, blend, true, visible = false, blendTarget = otherLayer))
    }
}
