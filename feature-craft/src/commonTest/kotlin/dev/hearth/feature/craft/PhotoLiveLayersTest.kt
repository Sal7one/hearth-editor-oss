package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import kotlin.test.*
import kotlinx.serialization.json.*

class PhotoLiveLayersTest {
    private fun tool(id: String, params: String = "{}", enabled: Boolean = true) =
        CraftTool(id, id, "", "", params, enabled, null, true)

    @Test
    fun registryProvidesEveryFilterLayerAndParameterlessEffectsCanBeCreated() {
        val suffixes = listOf(
            "blur.blur", "blur.blurMore", "blur.boxBlur", "blur.gaussianBlur", "blur.motionBlur", "blur.surfaceBlur",
            "noise.addNoise", "noise.despeckle", "noise.dustAndScratches", "noise.median", "other.highPass",
            "other.minimum", "other.maximum", "pixelate.mosaic", "sharpen.sharpen", "sharpen.sharpenEdges",
            "sharpen.sharpenMore", "sharpen.smartSharpen", "sharpen.unsharpMask", "stylize.emboss",
            "stylize.findEdges", "stylize.solarize",
        )
        val tools = suffixes.map { tool("layer.newFilterLayer.$it") }
        val panel = craftToolsForPanel(CraftWorkspaceState(panel = CraftPanel.LAYERS, tools = tools))
        assertEquals(22, panel.size)
        panel.forEach {
            val spec = assertNotNull(photoLiveLayerSpec(it, panel, null))
            assertEquals("{}", spec.initialPayload().toString())
            assertEquals(CraftDockItem.ALL, photoPickerPane(it))
        }
    }

    @Test
    fun liveLayersAreSearchableButOnlyBackdropPixelsCanExportAlone() {
        val filter = CraftLayer("2", "Fog", "Filter")
        val pixel = CraftLayer("1", "Beach", "Pixel")
        val layers = listOf(filter, pixel)
        assertEquals(listOf(filter), filterVisiblePhotoLayers(layers, PhotoLayerTypeFilter.FILTER, ""))
        assertEquals(listOf(pixel), selectExportableLayers(layers, visibleOnly = true))
        val fx = tool("layer.newFilterLayer.blur.gaussianBlur")
        val tools = listOf(fx, tool("filter.blur.gaussianBlur"))
        assertEquals(listOf(fx), craftPickerTools(tools, null, "layer   Gaussian", emptySet(), false))
    }

    @Test
    fun filterEditsUseTheCurrentLayerAndKeepOtherFilterSettings() {
        val add = tool("layer.newFilterLayer.blur.motionBlur", """{"angle":-360..360=0,"distance":1..2000=10}""")
        val edit = tool("layer.setFilterLayer")
        val layer = CraftLayer("42", "renamed", "Filter", filterId = "filter.blur.motionBlur",
            filterParams = """{"angle":135,"distance":28}""", selected = true, active = true)
        val tools = listOf(edit, add)
        assertEquals(layer, listOf(layer.copy(id = "3", active = false), layer).activePhotoLayer())
        assertNull(listOf(layer.copy(active = false), layer.copy(id = "3", active = false)).activePhotoLayer())
        val spec = assertNotNull(photoLiveLayerSpec(edit, tools, layer))
        val payload = spec.initialPayload()
        assertEquals(JsonPrimitive(42), payload["layer"])
        assertEquals(JsonPrimitive(135), spec.values(payload)?.get("angle"))
        val changed = spec.encode(JsonObject(spec.initial + ("distance" to JsonPrimitive(56))))
        assertEquals(JsonPrimitive(135), changed["params"]!!.jsonObject["angle"])
        assertEquals(JsonPrimitive(56), changed["params"]!!.jsonObject["distance"])
        assertTrue(spec.issues(changed).isEmpty())
        assertTrue(spec.issues(spec.encode(buildJsonObject { put("distance", 0) })).isNotEmpty())
        assertTrue(spec.issues(buildJsonObject { put("layer", 42) }).isNotEmpty())
        assertTrue(spec.issues(JsonObject(payload + ("layer" to JsonPrimitive(77)))).isNotEmpty())
        assertNull(photoLiveLayerSpec(edit, listOf(edit), layer))
        assertNull(photoLiveLayerSpec(edit, tools, layer.copy(filterParams = null)))
    }

    @Test
    fun adjustmentsUseFlatPayloadAndReplacementExcludesCurrentOrDisabledKinds() {
        val light = tool("layer.newAdjustmentLayer.light", """{"exposure":-5..5=0,"contrast":-100..100=0}""")
        val clarity = tool("layer.newAdjustmentLayer.clarityDehaze")
        val grain = tool("layer.newAdjustmentLayer.grain", enabled = false)
        val set = tool("layer.setAdjustment")
        val replace = tool("layer.replaceAdjustment")
        val tools = listOf(light, clarity, grain, set, replace)
        val layer = CraftLayer("8", "Light", "Adjustment", adjustmentId = "light", adjustmentParams = """{"exposure":1.25}""")
        val spec = assertNotNull(photoLiveLayerSpec(set, tools, layer))
        assertFalse(spec.fields.first { it.key == "exposure" }.integral)
        assertEquals(JsonPrimitive(1.25), spec.initialPayload()["exposure"])
        assertFalse("params" in spec.initialPayload())
        val swap = assertNotNull(photoLiveLayerSpec(replace, tools, layer))
        assertEquals(listOf("clarityDehaze"), swap.fields.single().options)
        assertTrue(swap.issues(swap.initialPayload()).isNotEmpty())
        assertTrue(swap.issues(swap.encode(buildJsonObject { put("kind", "grain") })).isNotEmpty())
        assertTrue(swap.issues(swap.encode(buildJsonObject { put("kind", "clarityDehaze") })).isEmpty())
        assertNull(photoLiveLayerSpec(replace, tools, layer.copy(adjustmentId = null)))
        assertNull(photoLiveLayerSpec(set, tools, layer.copy(adjustmentId = "unsupported")))
    }

    @Test
    fun rawDevelopKeepsStoredValuesButOnlyShowsRenderedControls() {
        val create = tool("layer.newAdjustmentLayer.rawDevelop",
            """{"exposure":-5..5=0,"clarity":-100..100=0,"vibrance":-100..100=0,"pointCurve":[[in,out]]}""")
        val spec = assertNotNull(photoLiveLayerSpec(create, listOf(create), null))
        assertEquals(listOf("exposure", "vibrance"), spec.fields.map { it.key })
        assertEquals(JsonPrimitive(0), spec.initialPayload()["clarity"])
    }

    @Test
    fun brushPreservesSettingsBetweenStrokesWithoutReusingOldPoints() {
        val brush = photoSelectionBrushSettings("""{"mode":"subtract","size":9000,"hardness":-8,"opacity":0,"points":[[1,1]]}""")
        assertEquals(PhotoSelectionBrush(5000, 0, 1, true), brush)
        assertFalse("points" in brush.settings())
        val pts = listOf(Offset(7f, 9f), Offset(18f, 20f), Offset(7f, 9f))
        assertEquals(1, brush.withPoints(pts.take(1))["points"]!!.jsonArray.size)
        assertFalse("includeEndpoint" in brush.withPoints(pts.take(1)))
        assertEquals(JsonPrimitive(true), brush.withPoints(pts.take(2))["includeEndpoint"])
        assertFalse("includeEndpoint" in brush.withPoints(pts))
        assertEquals(PhotoSelectionBrush(), photoSelectionBrushSettings("bad"))
    }

    @Test
    fun pickerOnlyOpensDedicatedStudiosForToolsTheyActuallyImplement() {
        assertEquals(CraftDockItem.SELECT, photoPickerPane(tool("select.brush")))
        assertEquals(CraftDockItem.DRAW, photoPickerPane(tool("paint.stroke")))
        assertEquals(CraftDockItem.SHAPES, photoPickerPane(tool("path.set")))
        assertEquals(CraftDockItem.DRAW, photoPickerPane(tool("paint.outlineFill")))
        assertEquals(CraftDockItem.DRAW, photoPickerPane(tool("paint.adjustmentBrush")))
        listOf("paint.adjustmentBrush.addLayer", "shape.roundCorners", "path.copyComponents",
            "select.modify.feather", "type.dynamicText.set", "layer.setPosition").forEach {
            assertEquals(CraftDockItem.ALL, photoPickerPane(tool(it)))
        }
        assertTrue(craftIsUsefulMobileTool(tool("channel.load.slot11")))
        assertFalse(craftIsUsefulMobileTool(tool("file.rawSaveImages")))
    }

    @Test
    fun paintGesturesDiscardStalePathsAndRequireCompleteOutlines() {
        val pts = listOf(Offset(4f, 2f), Offset(26f, 8f), Offset(12f, 10f))
        assertNull(photoPaintPathPayload(PHOTO_OUTLINE_FILL, null, pts.take(2)))
        val old = parseCraftParameters("""{"path":{},"points":[],"erase":true,"newLayer":true}""")
        val shape = assertNotNull(photoPaintPathPayload(PHOTO_OUTLINE_FILL, old, pts))
        assertFalse("path" in shape)
        assertEquals(JsonPrimitive(false), shape["newLayer"])
        assertEquals(3, shape["points"]!!.jsonArray.size)
        val brush = assertNotNull(photoPaintPathPayload(PHOTO_ADJUSTMENT_BRUSH, old, pts.take(1)))
        assertFalse("erase" in brush)
        assertEquals(JsonPrimitive("light"), brush["kind"])
        assertEquals(1, brush["points"]!!.jsonArray.size)
    }

    @Test
    fun requiredFieldsAndPositionShortcutsUseDocumentCoordinates() {
        val center = photoLayerPosition("center", 641, 481)
        assertEquals(JsonPrimitive(320), center["x"])
        assertEquals(JsonPrimitive(240), center["y"])
        val corner = photoLayerPosition("bottomRight", 640, 480)
        assertEquals(JsonPrimitive(640), corner["x"])
        assertEquals(JsonPrimitive(480), corner["y"])
        assertTrue(photoCommandIssues("layer.setPosition", center, emptyList()).isEmpty())
        assertTrue(photoCommandIssues("layer.setPosition", buildJsonObject { put("x", 1) }, emptyList()).isNotEmpty())
        val hints = craftParameters("""{"wordSpacing":0..300?,"lineSpacing":0..200?}""")
        assertTrue(photoCommandIssues("type.dynamicText.set", JsonObject(emptyMap()), hints).isNotEmpty())
        assertTrue(photoCommandIssues("type.dynamicText.set", buildJsonObject { put("lineSpacing", 201) }, hints).isNotEmpty())
        assertTrue(photoCommandIssues("type.dynamicText.set", buildJsonObject { put("wordSpacing", 100) }, hints).isEmpty())
    }
}
