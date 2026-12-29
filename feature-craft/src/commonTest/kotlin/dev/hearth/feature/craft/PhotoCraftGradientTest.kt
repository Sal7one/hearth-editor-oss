package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PhotoCraftGradientTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `defaults describe a real explicit canvas-spanning gradient`() {
        val params = photoGradientDefaults(640, 480)!!
        assertTrue(photoGradientIsSimple(params, 640, 480))
        val radial = photoGradientUpdate(params, 640, 480, "style", JsonPrimitive("radial"))!!
        assertEquals(JsonPrimitive("radial"), radial["style"])
        assertEquals(params["colors"], radial["colors"])
        assertEquals(params["from"], radial["from"])
    }

    @Test
    fun `unsupported targets and advanced gradient details are never overwritten`() {
        val base = photoGradientDefaults(100, 100)!!
        assertNull(photoGradientUpdate(base, 100, 100, "style", JsonPrimitive("unknown")))
        assertNull(photoGradientUpdate(base, 100, 100, "target", JsonPrimitive("mask")))
        assertFalse(photoGradientIsSimple(obj("""{"from":[0,0],"to":[1,1],"colors":["#000000","#ffffff"],"target":"mask"}"""), 100, 100))
        assertFalse(photoGradientIsSimple(obj("""{"from":[0,0],"to":[0,0],"colors":["#000000","#ffffff"]}"""), 100, 100))
        assertFalse(photoGradientIsSimple(obj("""{"from":[0,0],"to":[1,1],"colors":["#000000","#ffffff"],"stops":[]}"""), 100, 100))
        assertNull(photoGradientDefaults(1, 1))
    }

    @Test
    fun `drag replaces both endpoints while preserving existing style and colors`() {
        val first = photoGradientDefaults(100, 100)!!
        val radial = photoGradientUpdate(first, 100, 100, "style", JsonPrimitive("radial"))!!
        val moved = photoGradientDragParameters(radial.toString(), 100, 100, 99.0, 50.0, 0.0, 50.0)!!
        assertEquals(radial["colors"], moved["colors"])
        assertEquals(JsonPrimitive("radial"), moved["style"])
        assertEquals(
            radial.getValue("to").jsonArray.map { it.jsonPrimitive.double },
            moved.getValue("from").jsonArray.map { it.jsonPrimitive.double },
        )
        assertNull(photoGradientDragParameters("{bad", 100, 100, 0.0, 0.0, 1.0, 1.0))
        assertNull(photoGradientDragParameters(null, 100, 100, 0.0, 0.0, 0.0, 0.0))
        assertNull(photoGradientDragParameters(null, 100, 100, 0.0, 0.0, Double.NaN, 1.0))
        assertNull(photoGradientDragParameters(null, 100, 100, 0.0, 0.0, 101.0, 1.0))
    }

    @Test
    fun `gradient allows only one pixel layer and an exclusive replaceable draft`() {
        val layer = PhotoCraftLayerTarget("42", "Photo", true, 1.0)
        val pixel = PhotoCraftLayerBlendTarget(layer, false, "Normal", "Pixel")
        val state = CraftWorkspaceState(width = 100, height = 100, photoLayerBlendTarget = pixel)
        assertTrue(photoGradientCanStage(state))
        assertTrue(photoGradientCanStage(state.copy(draftCount = 1, stagedTools = setOf("paint.gradient"))))
        assertFalse(photoGradientCanStage(state.copy(photoLayerBlendTarget = pixel.copy(kind = "Group", isGroup = true))))
        assertFalse(photoGradientCanStage(state.copy(photoLayerBlendTarget = pixel.copy(kind = "Smart Object"))))
        assertFalse(photoGradientCanStage(state.copy(photoLayerBlendTarget = null)))
        assertFalse(photoGradientCanStage(state.copy(draftCount = 1, stagedTools = setOf("select.rect"))))
        assertFalse(photoGradientCanStage(state.copy(draftCount = 2, stagedTools = setOf("paint.gradient"))))
        assertFalse(photoGradientCanStage(state.copy(canvasGeometryStable = false)))
    }
}
