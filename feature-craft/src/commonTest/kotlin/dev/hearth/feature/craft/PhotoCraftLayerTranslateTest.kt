package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class PhotoCraftLayerTranslateTest {
    private fun snapshot(link: String = "null", lock: String = "false", kind: String = "Pixel") = Json.parseToJsonElement(
        """{"activeLayer":42,"selectedLayers":[42],"layers":[{"id":42,"name":"Photo","kind":"$kind","visible":true,"opacity":1.0,"blend":"Normal","linkGroup":$link,"hearthPositionLocked":$lock}]}"""
    ).jsonObject

    @Test fun `only inspected unlocked unlinked non-group layers can move`() {
        assertEquals("42", photoCraftLayerTranslateContext(snapshot())?.target?.layer?.id)
        assertNull(photoCraftLayerTranslateContext(snapshot(link = "7")))
        assertNull(photoCraftLayerTranslateContext(snapshot(lock = "true")))
        assertNull(photoCraftLayerTranslateContext(snapshot(lock = "null")))
        assertNull(photoCraftLayerTranslateContext(snapshot(kind = "Group")))
        val missing = snapshot().toMutableMap()
        val layer = missing.getValue("layers").jsonArray.single().jsonObject
        missing["layers"] = JsonArray(listOf(JsonObject(layer.filterKeys { it != "hearthPositionLocked" })))
        assertNull(photoCraftLayerTranslateContext(JsonObject(missing)))
    }

    @Test fun `offsets target one layer and neutral has no change`() {
        val context = photoCraftLayerTranslateContext(snapshot())!!
        val neutral = photoLayerTranslateParameters(context, PhotoCraftLayerTranslation(0, 0))!!
        assertTrue(photoLayerTranslateIsNeutral(context, neutral))
        val move = photoLayerTranslateParameters(context, PhotoCraftLayerTranslation(10, -1))!!
        assertEquals(JsonPrimitive(42), move["layer"])
        assertEquals(PhotoCraftLayerTranslation(10, -1), photoLayerTranslation(context, move))
        assertFalse(photoLayerTranslateIsNeutral(context, move))
        assertNull(photoLayerTranslateParameters(context, PhotoCraftLayerTranslation(10_001, 0)))
        assertNull(photoLayerTranslation(context, Json.parseToJsonElement("""{"layer":42,"dx":1,"dy":0,"units":"px","target":"pixels","selection":true}""").jsonObject))
        assertNull(photoLayerTranslation(context, Json.parseToJsonElement("""{"layer":43,"dx":1,"dy":0,"units":"px","target":"pixels","selection":false}""").jsonObject))
    }

    @Test fun `transform needs one matching active layer and its own editable draft`() {
        val context = photoCraftLayerTranslateContext(snapshot())!!
        val selected = CraftLayer("42", "Photo", "Pixel", selected = true)
        val transform = CraftTool(PHOTO_FREE_TRANSFORM, "", "", "", "", true, null, true)
        val base = CraftWorkspaceState(
            layers = listOf(selected), tools = listOf(transform),
            photoLayerBlendTarget = context.target, photoLayerTranslateContext = context,
        )
        assertTrue(photoLayerTransformCanStage(base))
        assertFalse(photoLayerTransformCanStage(base.copy(tools = listOf(transform.copy(previewable = false)))))
        assertFalse(photoLayerTransformCanStage(base.copy(layers = listOf(selected.copy(positionLocked = true)))))
        assertFalse(photoLayerTransformCanStage(base.copy(layers = listOf(selected.copy(id = "43")))))
        assertFalse(photoLayerTransformCanStage(base.copy(layers = listOf(selected, selected.copy(id = "43")))))
        assertFalse(photoLayerTransformCanStage(base.copy(stagedTools = setOf("layer.translate"), draftCount = 1)))
        val pending = base.copy(
            stagedTools = setOf(PHOTO_FREE_TRANSFORM), draftCount = 1, canvasGeometryStable = false,
            parameters = mapOf(PHOTO_FREE_TRANSFORM to """{"layer":42,"rotate":15}"""),
        )
        assertTrue(photoLayerTransformCanStage(pending))
        assertFalse(photoLayerTranslateCanStage(pending, context))
        assertFalse(photoLayerTransformCanStage(pending.copy(parameters = mapOf(PHOTO_FREE_TRANSFORM to """{"layer":43}"""))))
        assertFalse(photoLayerTransformCanStage(pending.copy(parameters = mapOf(PHOTO_FREE_TRANSFORM to """{"matrix":[1,0,0,1,0,0]}"""))))
    }

    @Test fun `movement requires stable geometry and exclusive draft`() {
        val context = photoCraftLayerTranslateContext(snapshot())!!
        val state = CraftWorkspaceState(photoLayerBlendTarget = context.target, photoLayerTranslateContext = context)
        assertTrue(photoLayerTranslateCanStage(state, context))
        assertFalse(photoLayerTranslateCanStage(state.copy(canvasGeometryStable = false), context))
        assertFalse(photoLayerTranslateCanStage(state.copy(busy = true), context))
        assertFalse(photoLayerTranslateCanStage(state.copy(draftCount = 1, stagedTools = setOf("paint.gradient")), context))
        assertTrue(photoLayerTranslateCanStage(state.copy(draftCount = 1, stagedTools = setOf("layer.translate")), context))
        assertFalse(photoLayerTranslateCanStage(state.copy(photoLayerBlendTarget = null), context))
    }
}
