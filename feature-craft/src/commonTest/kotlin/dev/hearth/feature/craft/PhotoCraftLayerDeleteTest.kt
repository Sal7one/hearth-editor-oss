package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerDeleteTest {
    private val layer = PhotoCraftLayerTarget("42", "Photo", true, 1.0)
    private val target = PhotoCraftLayerBlendTarget(layer, false, "Normal", "Pixel")
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `deletion targets exactly one supported layer or group`() {
        val params = photoLayerDeleteParameters(target)!!
        assertEquals(JsonPrimitive(42), params["layer"])
        assertTrue(photoLayerDeleteIsValid(target, params))
        assertFalse(photoLayerDeleteIsValid(target, obj("""{"layer":43}""")))
        assertFalse(photoLayerDeleteIsValid(target, obj("""{"layer":"42"}""")))
        assertFalse(photoLayerDeleteIsValid(target, obj("""{"layer":42,"layers":[42,43]}""")))
        val groupTarget = target.copy(kind = "Group", isGroup = true)
        val groupParams = photoLayerDeleteParameters(groupTarget)!!
        assertEquals(JsonPrimitive(42), groupParams["layer"])
        assertTrue(photoLayerDeleteIsValid(groupTarget, groupParams))
        assertNull(photoLayerDeleteParameters(target.copy(kind = "Unknown")))
        assertNull(photoLayerDeleteParameters(target.copy(layer = layer.copy(id = "1e2"))))
    }

    @Test fun `last layer and mixed drafts cannot be staged`() {
        val state = CraftWorkspaceState(photoLayerBlendTarget = target, layers = listOf(CraftLayer("42", "Photo", "Pixel")))
        assertFalse(photoLayerDeleteCanStage(state))
        val two = state.copy(layers = state.layers + CraftLayer("43", "Other", "Pixel"))
        assertTrue(photoLayerDeleteCanStage(two))
        assertTrue(photoLayerDeleteCanStage(two.copy(draftCount = 1, stagedTools = setOf("layer.delete"))))
        assertFalse(photoLayerDeleteCanStage(two.copy(draftCount = 1, stagedTools = setOf("layer.duplicate"))))
    }
}
