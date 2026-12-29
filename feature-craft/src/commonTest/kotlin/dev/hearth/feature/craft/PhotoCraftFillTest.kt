package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftFillTest {
    private val layer = PhotoCraftLayerTarget("42", "Photo", true, 1.0)
    private val target = PhotoCraftLayerBlendTarget(layer, false, "Normal", "Pixel")
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `defaults are transparent and changes retain exact target`() {
        val base = photoFillDefaults(target)!!
        assertTrue(photoFillIsNeutral(target, base))
        val color = photoFillUpdate(target, base, "color", JsonPrimitive("#ff3333"))!!
        assertTrue(photoFillIsNeutral(target, color))
        val opacity = photoFillUpdate(target, color, "opacity", JsonPrimitive(25))!!
        assertFalse(photoFillIsNeutral(target, opacity))
        assertEquals(JsonPrimitive(42), opacity["layer"])
        assertEquals(JsonPrimitive("pixels"), opacity["target"])
        assertEquals(JsonPrimitive("#ff3333"), opacity["color"])
        assertTrue(photoFillIsValid(target, opacity))
        val other = target.copy(layer = layer.copy(id = "43"))
        val rebased = photoFillRebaseNeutral(other, color)!!
        assertEquals(JsonPrimitive(43), rebased["layer"])
        assertEquals(JsonPrimitive("#ff3333"), rebased["color"])
        assertNull(photoFillRebaseNeutral(other, opacity))
    }

    @Test
    fun `other targets invalid values and advanced edits are refused`() {
        val base = photoFillDefaults(target)!!
        assertNull(photoFillDefaults(target.copy(kind = "Group", isGroup = true)))
        assertNull(photoFillDefaults(target.copy(layer = layer.copy(id = "1e2"))))
        assertNull(photoFillUpdate(target, base, "opacity", JsonPrimitive(101)))
        assertNull(photoFillUpdate(target, base, "target", JsonPrimitive("mask")))
        assertFalse(photoFillIsValid(target, obj("""{"layer":43,"contents":"color","color":"#ffffff","mode":"normal","opacity":0,"preserveTransparency":false,"target":"pixels"}""")))
        assertFalse(photoFillIsValid(target, obj("""{"layer":42,"contents":"color","color":"#ffffff","mode":"normal","opacity":0,"preserveTransparency":false,"target":"pixels","extra":true}""")))
        val state = CraftWorkspaceState(photoLayerBlendTarget = target)
        assertTrue(photoFillCanStage(state))
        assertTrue(photoFillCanStage(state.copy(draftCount = 1, stagedTools = setOf("edit.fill"))))
        assertFalse(photoFillCanStage(state.copy(draftCount = 1, stagedTools = setOf("paint.gradient"))))
    }
}
