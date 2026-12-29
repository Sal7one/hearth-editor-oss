package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftPhotoDecisionCoverageTest {
    private val raw = """{
        "width":600,"height":400,"revision":4,"mode":"Rgb","activeLayer":7,
        "hasSelection":false,"quickMask":false,"layerMaskView":null,
        "channels":{"target":{"kind":"composite"},"compositeVisible":true},
        "layers":[{"id":5,"kind":"Group","visible":true,"children":[
            {"id":7,"kind":"Pixel","visible":true,"hasMask":false}
        ]}]
    }"""
    private val lookup = "image.adjustments.colorLookup"
    private val remove = "layer.removeBackground"
    private fun capability(id: String) =
        CraftCapability(id, id, emptyList(), "{}", true, null, journal = true, previewable = true)
    private fun catalog(vararg commands: String) =
        CraftCatalog(CraftBackend.PHOTO, "build", "project", "session", "4", "photocraft:v1:600:400:7",
            commands.map(::capability))

    @Test fun cannotTargetAMaskChannelHiddenChildOrDuplicateLayer() {
        val invalid = listOf(
            raw.replace("composite\"", "red\""),
            raw.replace("\"layerMaskView\":null", "\"layerMaskView\":7"),
            raw.replaceFirst("\"visible\":true", "\"visible\":false"),
            raw.replace("\"kind\":\"Pixel\",\"visible\":true", "\"kind\":\"Pixel\",\"visible\":false"),
            raw.replace("\"id\":5", "\"id\":7"),
            raw.replace("\"hasSelection\":false", "\"hasSelection\":null"),
        )
        for (snapshot in invalid) {
            assertNotEquals(raw, snapshot)
            assertIs<CraftPhotoAgentInspection.Blocked>(CraftPhotoAgent.inspect(snapshot))
            assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "crop", catalog("image.crop"), snapshot))
        }
    }

    @Test fun nativeLookupOffersOnlyBuiltInsAndPreservesTheReviewGate() {
        val current = catalog(lookup)
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "cinematic", current, raw))
        val tools = assertIs<CraftPhotoAgentToolbox.Ready>(CraftPhotoAgent.toolbox(current, raw)).toolbox
        val modes = listOf("warm", "cool", "tealOrange", "bleachBypass", "fadedFilm", "dayForNight", "monoContrast", "crossProcess")
        assertEquals(modes.size, plan.candidates.size)
        fun d3(id: String) = tools.compose("""{"steps":[{"tool":"color_lookup","probability":0.98,"parameter":{"choice":"$id"}}]}""")
        for (id in modes) {
            val candidate = plan.candidates.single { it.id == "photo.look.$id" }
            assertEquals(candidate.edits, d3(id).steps.single().edits)
            val edit = candidate.edits.single()
            assertEquals(lookup, edit.commandId)
            assertEquals(setOf("lut", "interpolation", "dither"), edit.parameters.keys)
            assertEquals(id, edit.parameters.getValue("lut").jsonPrimitive.content)
            val receipt = plan.offer.renderedPreview(candidate, current, "image")
            assertEquals(candidate.edits, plan.offer.reviewedEdits(candidate, receipt, current, plan.policy))
            assertFails { plan.offer.reviewedEdits(candidate, receipt, current.copy(revision = "5"), plan.policy) }
        }
        assertFails { d3("file") }
        val disabled = current.copy(capabilities = listOf(capability(lookup).copy(previewable = false)))
        assertIs<CraftPhotoAgentToolbox.Blocked>(CraftPhotoAgent.toolbox(disabled, raw))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "grade", disabled, raw))
    }

    @Test fun highlightsDistinctOperationsWithinProtocolLimitAndProtectsExistingMask() {
        val current = catalog(*CraftPhotoTools.presetCommands.toTypedArray())
        val ready = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "edit", current, raw))
        assertEquals(20, ready.offer.request.candidates.size)
        assertTrue(ready.candidates.any { it.id == "photo.mono" && it.description.contains("active layer") })
        assertTrue(ready.candidates.any { it.id == "photo.auto_tone" })
        assertTrue(ready.candidates.any { it.id == "photo.remove_bg" })
        assertTrue(ready.candidates.any { it.id == "photo.vibrance" })
        assertTrue(ready.candidates.any { it.id == "photo.sharpen" })
        assertTrue(ready.candidates.any { it.id == "photo.denoise" })
        val masked = raw.replace("\"hasMask\":false", "\"hasMask\":true")
        val offer = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "edit", current, masked))
        assertFalse(offer.candidates.any { it.id == "photo.remove_bg" })
        val tools = assertIs<CraftPhotoAgentToolbox.Ready>(CraftPhotoAgent.toolbox(current, masked)).toolbox
        assertFalse(tools.tools.any { it.id == "remove_bg" })
        val selection = raw.replace("\"hasSelection\":false", "\"hasSelection\":true")
        val partial = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "edit", current, selection))
        assertTrue(partial.candidates.single { it.id == "photo.mono" }.description.contains("selected area"))
    }

    @Test fun fullCatalogCanSurfaceRareLooksCombinedEditsAndLiveAdjustments() {
        val current = catalog(*CraftPhotoTools.presetCommands.toTypedArray())
        for ((instruction, id) in listOf(
            "Make this day for night" to "photo.look.dayForNight",
            "Cross process film" to "photo.look.crossProcess",
            "Bleach bypass" to "photo.look.bleachBypass",
            "Make it monochrome, then rotate left" to "photo.mono.rotate.left",
            "Black and white and keep the right half" to "photo.mono.half.right",
            "Mirror horizontally" to "photo.flip.horizontal",
            "Recover the highlights" to "photo.highlights.1",
            "Pixelate this" to "photo.pixelate.1",
            "Add a vignette" to "photo.vignette.2",
            "Crop it to a square" to "photo.crop.square",
        )) {
            val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", instruction, current, raw))
            val offered = plan.offer.request.validate().candidates
            assertEquals(20, offered.size)
            assertEquals("keep_current", offered.first().id)
            assertTrue(offered.any { it.id == id }, instruction)
            val candidate = plan.candidates.single { it.id == id }
            val receipt = plan.offer.renderedPreview(candidate, current, "output")
            assertEquals(candidate.edits, plan.offer.reviewedEdits(candidate, receipt, current, plan.policy))
        }
    }

    @Test fun rankerAndD3UseTheSameBoundedFormatAndSkipNoOpCrops() {
        val current = catalog(*CraftPhotoTools.presetCommands.toTypedArray())
        val instruction = "Make a YouTube thumbnail"
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(current, raw, localInstruction = instruction)
        )
        val selected = ready.toolbox.compose(
            """{"steps":[{"tool":"format","probability":0.9,"parameter":{"choice":"youtube_thumbnail"}}]}"""
        ).steps.single()
        val offer = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", instruction, current, raw))
        val candidate = offer.candidates.single { it.id == "photo.format.youtube_thumbnail" }
        assertEquals(selected.edits, candidate.edits)
        assertEquals(listOf("image.crop", "image.imageSize"), candidate.edits.map { it.commandId })
        assertEquals(1280, candidate.edits.last().parameters.getValue("width").jsonPrimitive.int)
        assertEquals(720, candidate.edits.last().parameters.getValue("height").jsonPrimitive.int)
        val square = raw.replace("\"height\":400", "\"height\":600")
        val squareCatalog = current.copy(contextToken = "photocraft:v1:600:600:7")
        val squareOffer = assertIs<CraftPhotoAgentPlan.Ready>(
            CraftPhotoAgent.prepare("r", "crop to square", squareCatalog, square)
        )
        assertFalse(squareOffer.candidates.any { it.id == "photo.crop.square" })
        val noResize = current.copy(capabilities = current.capabilities.map {
            if (it.id == "image.imageSize") it.copy(journal = false) else it
        })
        val restricted = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", instruction, noResize, raw))
        assertFalse(restricted.candidates.any { it.id.startsWith("photo.format.") })
    }

    @Test fun d3PreservesClausePlanningAndNamedRegistryToolsUnderCatalogPressure() {
        val instruction = "Solarize and crop to a square"
        val ids = CraftPhotoTools.presetCommands + (1..55).map { "filter.demo$it" } + "filter.stylize.solarize"
        val current = catalog(*ids.toTypedArray())
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(current, raw, localInstruction = instruction)
        )
        val request = ready.toolbox.planRequest(instruction, CraftPhotoAgent.planState(ready.context), byPart = true)
        val options = request.getValue("tools").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        assertEquals(48, options.size)
        assertTrue(request.getValue("clauses").jsonPrimitive.boolean)
        assertFalse("groups" in request)
        assertTrue("cmd.filter.stylize.solarize" in options)
        assertTrue("crop" in options && "color_lookup" in options && "format" in options)
        assertFails { ready.toolbox.compose("""{"steps":[{"tool":"cmd.filter.demo55","probability":1.0}]}""") }
    }

    @Test fun currentMaskAndSelectionAreProjectedWithoutLayerNamesOrArbitraryKinds() {
        val current = catalog(*CraftPhotoTools.presetCommands.toTypedArray())
        val selection = raw.replace("\"hasMask\":false", "\"hasMask\":true")
            .replace("\"hasSelection\":false", "\"hasSelection\":true")
            .replace("\"kind\":\"Pixel\"", "\"kind\":\"private value\",\"name\":\"private name\"")
        val instruction = "Use content-aware fill on the selected area"
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", instruction, current, selection))
        assertTrue(plan.candidates.any { it.id == "photo.content_aware_fill" })
        assertFalse(plan.candidates.any { it.id == "photo.remove_bg" })
        val state = plan.offer.request.context
        assertTrue(state.getValue("hasLayerMask").jsonPrimitive.boolean)
        assertTrue(state.getValue("hasSelection").jsonPrimitive.boolean)
        assertEquals(2, state.getValue("layers").jsonPrimitive.int)
        assertEquals("Other", state.getValue("activeLayerKind").jsonPrimitive.content)
        assertFalse("private" in state.toString())
        val unselected = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", instruction, current, raw))
        assertFalse(unselected.candidates.any { it.id == "photo.content_aware_fill" })
    }

    @Test fun smallCanvasDoesNotSplitVotesAcrossIdenticalBlurRadii() {
        val current = catalog("filter.blur.gaussianBlur").copy(contextToken = "photocraft:v1:4:4:7")
        val snapshot = raw.replace("\"width\":600", "\"width\":4").replace("\"height\":400", "\"height\":4")
        val offer = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "Blur", current, snapshot))
        assertEquals(0.3, offer.candidates.single().edits.single().parameters.getValue("radius").jsonPrimitive.double)
        assertEquals(2, offer.offer.request.candidates.size)
    }

    @Test fun rankedAdjustmentRefinementRequiresANewOfferAndPreviewReceipt() {
        val current = catalog("image.adjustments.brightnessContrast")
        val instruction = "Make it darker"
        val first = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("start", instruction, current, raw))
        val id = first.offer.request.candidates.single { it.id == "photo.adjust.darker" }.id
        val selected = assertNotNull(first.offer.select(DecisionResult(
            requestId = "start", projectId = current.projectId, baseRevision = current.revision,
            backend = DecisionBackendInfo("test", "a".repeat(40), "b".repeat(64), "test", "test"),
            scoreKind = "cosine_similarity", ranked = listOf(DecisionScore(id, 0.9)),
            selectedCandidateId = id, elapsedMs = 1,
        )))
        val priorReceipt = first.offer.renderedPreview(selected, current, "first")
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(CraftPhotoAgent.toolbox(current, raw))
        fun brightness(candidate: CraftCandidate) = candidate.edits.single().parameters.getValue("brightness").jsonPrimitive.int
        val stronger = assertNotNull(CraftPhotoAgent.refinement(selected, true, ready))
        val softer = assertNotNull(CraftPhotoAgent.refinement(selected, false, ready))
        assertEquals(-15, brightness(selected))
        assertEquals(-19, brightness(stronger))
        assertEquals(-11, brightness(softer))
        assertEquals("Brightness -19", stronger.description)
        assertNotEquals(stronger.id, softer.id)
        val next = assertIs<CraftPhotoAgentPlan.Ready>(
            CraftPhotoAgent.offerPlan("again", instruction, current, ready, stronger, first.candidates)
        )
        assertFails { next.offer.reviewedEdits(stronger, priorReceipt, current, next.policy) }
        val receipt = next.offer.renderedPreview(stronger, current, "second")
        assertEquals(stronger.edits, next.offer.reviewedEdits(stronger, receipt, current, next.policy))
        assertFails { next.offer.reviewedEdits(stronger, receipt, current.copy(revision = "5"), next.policy) }
    }

    @Test fun d3RefinementKeepsTheSameFilterAndScalesBlurForThisCanvas() {
        val current = catalog("image.adjustments.photoFilter", "filter.blur.gaussianBlur", "image.crop")
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(current, raw, localInstruction = "Make it cooler")
        )
        fun planned(tool: String, score: Int) = assertNotNull(ready.toolbox.compose(
            """{"steps":[{"tool":"$tool","probability":0.9,"parameter":{"score":$score}}]}"""
        ).candidate)
        val cooler = planned("warmth", 1)
        val adjusted = assertNotNull(CraftPhotoAgent.refinement(cooler, true, ready)).edits.single()
        assertEquals("cooling80", adjusted.parameters.getValue("filter").jsonPrimitive.content)
        assertTrue(adjusted.parameters.getValue("preserveLuminosity").jsonPrimitive.boolean)
        assertEquals(44, adjusted.parameters.getValue("density").jsonPrimitive.int)
        val blur = planned("blur", 1)
        val softer = assertNotNull(CraftPhotoAgent.refinement(blur, false, ready)).edits.single()
        assertEquals(1.8, softer.parameters.getValue("radius").jsonPrimitive.double)
        assertNull(CraftPhotoAgent.refinement(planned("warmth", 0), true, ready))
        assertNull(CraftPhotoAgent.refinement(planned("blur", 0), false, ready))
        val crop = assertNotNull(ready.toolbox.compose(
            """{"steps":[{"tool":"crop","probability":1.0,"parameter":{"choice":"left"}}]}"""
        ).candidate)
        assertNull(CraftPhotoAgent.refinement(crop, true, ready))
        assertNull(CraftPhotoAgent.refinement(cooler.copy(edits = cooler.edits + blur.edits), true, ready))
        val edit = cooler.edits.single()
        val malformed = edit.copy(parameters = JsonObject(edit.parameters + ("unknown" to JsonPrimitive(8))))
        assertNull(CraftPhotoAgent.refinement(cooler.copy(edits = listOf(malformed)), true, ready))
        assertNull(CraftPhotoAgent.refinement(cooler.copy(edits = listOf(edit.copy(shared = true))), true, ready))
    }

    @Test fun tinyGeometryNeverOffersOffCanvasOrEmptyFrames() {
        val catalog = catalog("shape.create", "image.crop")
        for ((w, h) in listOf(1 to 4, 20 to 16, 32 to 32, 40 to 32000, 600 to 400)) {
            val context = CraftPhotoAgentContext(w, h, "7", "4", "token")
            val shapes = CraftPhotoTools.build(catalog, context).tools.singleOrNull { it.id == "add_shape" }
            if (minOf(w, h) < 32) {
                assertNull(shapes)
                continue
            }
            val options = assertIs<CraftAgentParameter.Choice>(assertNotNull(shapes).parameter).options
            for (option in options) {
                val (x, y, width, height) = option.edits.single().parameters.getValue("rect").jsonArray.map { it.jsonPrimitive.int }
                assertTrue(x >= 0 && y >= 0 && width > 0 && height > 0 && x + width <= w && y + height <= h)
            }
        }
    }
}
