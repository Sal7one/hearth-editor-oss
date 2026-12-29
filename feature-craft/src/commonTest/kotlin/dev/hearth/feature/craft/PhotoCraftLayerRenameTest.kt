package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerRenameTest {
    private val layer = PhotoCraftLayerTarget("42", "Photo", true, 1.0)
    private val target = PhotoCraftLayerBlendTarget(layer, false, "Normal", "Pixel")
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `typed name preserves explicit exact layer and recognizes unchanged value`() {
        val unchanged = photoLayerRenameParameters(target, "Photo")!!
        assertEquals(JsonPrimitive(42), unchanged["layer"])
        assertTrue(photoLayerRenameIsNeutral(target, unchanged))
        val draft = photoLayerRenameParameters(target, "صورة جميلة")!!
        assertTrue(photoLayerRenameIsValid(target, draft))
        assertFalse(photoLayerRenameIsNeutral(target, draft))
    }

    @Test
    fun `empty input invalidates preview and other targets are refused`() {
        val empty = photoLayerRenameParameters(target, "")!!
        assertEquals("", photoLayerRenameName(target, empty))
        assertFalse(photoLayerRenameIsValid(target, empty))
        assertNull(photoLayerRenameParameters(target, "a".repeat(257)))
        assertNull(photoLayerRenameParameters(target, "line\nbreak"))
        assertNull(photoLayerRenameName(target, obj("""{"layer":43,"name":"Photo"}""")))
        assertNull(photoLayerRenameName(target, obj("""{"layer":42,"name":"Photo","layers":[42,43]}""")))
        val state = CraftWorkspaceState(photoLayerBlendTarget = target)
        assertTrue(photoLayerRenameCanStage(state))
        assertTrue(photoLayerRenameCanStage(state.copy(draftCount = 1, stagedTools = setOf("layer.renameLayer"))))
        assertFalse(photoLayerRenameCanStage(state.copy(draftCount = 1, stagedTools = setOf("layer.setProps"))))
    }
}
