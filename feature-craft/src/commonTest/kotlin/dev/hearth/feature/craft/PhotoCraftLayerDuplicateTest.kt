package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerDuplicateTest {
    private val layer = PhotoCraftLayerTarget("42", "Photo", true, 1.0)
    private val target = PhotoCraftLayerBlendTarget(layer, false, "Normal", "Pixel")
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `duplicate has exact numeric layer and preserves artboard position`() {
        val params = photoLayerDuplicateParameters(target)!!
        assertEquals(JsonPrimitive(42), params["layer"])
        assertEquals(JsonPrimitive(true), params["inPlace"])
        assertTrue(photoLayerDuplicateIsValid(target, params))
        assertTrue(photoLayerDuplicateIsValid(target.copy(kind = "Group", isGroup = true), params))
    }

    @Test
    fun `wrong target arbitrary destinations and mixed drafts are refused`() {
        assertFalse(photoLayerDuplicateIsValid(target, obj("""{"layer":43,"inPlace":true}""")))
        assertFalse(photoLayerDuplicateIsValid(target, obj("""{"layer":"42","inPlace":true}""")))
        assertFalse(photoLayerDuplicateIsValid(target, obj("""{"layer":42,"inPlace":true,"document":"new"}""")))
        assertFalse(photoLayerDuplicateIsValid(target, obj("""{"layer":42,"inPlace":false}""")))
        assertNull(photoLayerDuplicateParameters(target.copy(layer = layer.copy(id = "1e2"))))
        val state = CraftWorkspaceState(photoLayerBlendTarget = target)
        assertTrue(photoLayerDuplicateCanStage(state))
        assertTrue(photoLayerDuplicateCanStage(state.copy(draftCount = 1, stagedTools = setOf("layer.duplicate"))))
        assertFalse(photoLayerDuplicateCanStage(state.copy(draftCount = 1, stagedTools = setOf("layer.renameLayer"))))
        assertFalse(photoLayerDuplicateCanStage(state.copy(draftCount = 2, stagedTools = setOf("layer.duplicate"))))
    }
}
