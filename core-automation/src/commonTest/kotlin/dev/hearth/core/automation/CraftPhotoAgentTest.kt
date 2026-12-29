package dev.hearth.core.automation

import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftPhotoFormat
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import kotlin.test.*
import kotlinx.serialization.json.*

class CraftPhotoAgentTest {
    private val raw = """{
      "width":601,"height":401,"revision":4,"mode":"Rgb","activeLayer":7,
      "selectedLayers":[7],"hasSelection":false,"quickMask":false,"layerMaskView":null,
      "channels":{"target":{"kind":"composite"},"compositeVisible":true},
      "layers":[{"id":7,"kind":"Pixel","selected":true,"visible":true,"hasMask":false,
                 "hasVectorMask":false,"clipped":false,"blend":"Normal"}]
    }"""
    private fun capability(id: String, enabled: Boolean = true) =
        CraftCapability(id, id, emptyList(), "{}", enabled, null, journal = true, previewable = true)
    private fun catalog() = CraftCatalog(
        CraftBackend.PHOTO, "build", "project", "session", "4", "photocraft:v1:601:401:7",
        listOf(capability("image.adjustments.desaturate"), capability("image.crop")),
    )
    private fun inspectionFor(width: Int, height: Int, revision: Int = 4, activeLayer: Int = 7) =
        """{
          "width":$width,"height":$height,"revision":$revision,"mode":"Rgb","activeLayer":$activeLayer,
          "selectedLayers":[$activeLayer],"hasSelection":false,"quickMask":false,"layerMaskView":null,
          "channels":{"target":{"kind":"composite"},"compositeVisible":true},
          "layers":[{"id":$activeLayer,"kind":"Pixel","selected":true,"visible":true,"hasMask":false,
                     "hasVectorMask":false,"clipped":false,"blend":"Normal"}]
        }"""
    private fun formatCatalog(width: Int, height: Int, revision: Int = 4, activeLayer: Int = 7) =
        CraftCatalog(
            CraftBackend.PHOTO, "build", "project", "session", revision.toString(),
            "photocraft:v1:$width:$height:$activeLayer",
            listOf(
                capability("image.adjustments.desaturate"),
                capability("image.crop"),
                capability("image.imageSize"),
            ),
        )

    @Test
    fun offeredPhotoRankingContextIncludesOnlyAllowedUiFacts() {
        val ui = buildJsonObject {
            put("editor", "PHOTO"); put("panel", "CROP"); put("hasDraft", false)
            put("path", "/private/photo.jpg"); put("width", "private text")
        }
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "crop", catalog(), raw, ui))
        val projected = plan.offer.request.context.getValue("ui").jsonObject
        assertEquals("CROP", projected.getValue("panel").jsonPrimitive.content)
        assertFalse(projected.toString().contains("private"))
        assertFalse(projected.containsKey("width"))
        assertEquals(601, plan.offer.request.context.getValue("width").jsonPrimitive.int)
        assertTrue(plan.offer.request.context.toString().length <= 2048)
    }

    @Test
    fun brightnessAndContrastChoicesAreBoundedAndRequireNativePreview() {
        val id = "image.adjustments.brightnessContrast"
        val current = catalog().copy(capabilities = catalog().capabilities + capability(id))
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "brighten", current, raw))
        val options = plan.candidates.filter { it.id.startsWith("photo.adjust.") }
        assertEquals(4, options.size)
        for ((candidateId, brightness, contrast) in listOf(
            Triple("brighter", 15, 0), Triple("darker", -15, 0),
            Triple("more_contrast", 0, 15), Triple("less_contrast", 0, -15),
        )) {
            val edit = options.single { it.id == "photo.adjust.$candidateId" }.edits.single()
            assertEquals(id, edit.commandId)
            assertEquals(brightness, edit.parameters.getValue("brightness").jsonPrimitive.int)
            assertEquals(contrast, edit.parameters.getValue("contrast").jsonPrimitive.int)
            assertFalse(edit.parameters.getValue("legacy").jsonPrimitive.boolean)
        }
        val disabled = current.copy(capabilities = current.capabilities.map {
            if (it.id == id) it.copy(previewable = false) else it
        })
        val without = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "brighten", disabled, raw))
        assertTrue(without.candidates.none { it.id.startsWith("photo.adjust.") })
    }

    @Test
    fun completePhotoOfferFitsTheDecisionProtocolLimit() {
        val extra = listOf("image.adjustments.brightnessContrast", "image.imageRotation.90cw",
            "image.imageRotation.90ccw", "image.imageRotation.180")
        val current = catalog().copy(capabilities = catalog().capabilities + extra.map { capability(it) })
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "adjust", current, raw))
        assertEquals(19, plan.candidates.size)
        assertEquals(20, plan.offer.request.candidates.size) // Includes the no-change option.
    }

    @Test
    fun combinedBlackAndWhiteHalfCandidatesUseOnlyAppOwnedNativeArguments() {
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("request", "black and white and crop half", catalog(), raw))
        assertEquals(4, plan.candidates.count { it.id.startsWith("photo.mono.half.") })
        assertEquals(4, plan.candidates.count { it.id.startsWith("photo.half.") })
        assertEquals(6, plan.candidates.count { it.id.startsWith("photo.crop.") })
        assertEquals(15, plan.candidates.size)
        val candidate = plan.candidates.single { it.id == "photo.mono.half.right" }
        assertEquals(listOf("image.adjustments.desaturate", "image.crop"), candidate.edits.map { it.commandId })
        val crop = candidate.edits.last().parameters
        assertEquals(300, crop.getValue("x").jsonPrimitive.int)
        assertEquals(301, crop.getValue("width").jsonPrimitive.int)
        assertEquals(401, crop.getValue("height").jsonPrimitive.int)
        assertEquals("keep_current", plan.offer.request.candidates.first().id)
    }

    @Test
    fun inspectionAcceptsRichRgbDocumentsAndBlocksUnsafePhotoStates() {
        val blockedVariants = listOf(
            raw.replace("\"quickMask\":false", "\"quickMask\":true"),
            raw.replace("\"compositeVisible\":true", "\"compositeVisible\":false"),
            raw.replace("\"channels\":{\"target\":{\"kind\":\"composite\"},\"compositeVisible\":true}", "\"channels\":null"),
            raw.replace("\"mode\":\"Rgb\"", "\"mode\":\"Grayscale\""),
            raw.replace("\"mode\":\"Rgb\"", "\"mode\":\"CMYK\""),
            raw.replace("\"activeLayer\":7", "\"activeLayer\":99"),
            raw.replace("\"width\":601", "\"width\":0"),
            raw.replace("\"height\":401", "\"height\":0"),
            raw.replace("\"width\":601,\"height\":401", "\"width\":9000,\"height\":9000"),
            raw.replace("\"hasSelection\":false", "\"hasSelection\":\"true\""),
            raw.replace("\"revision\":4", "\"revision\":\"4\""),
            """{
              "width":601,"height":401,"revision":4,"mode":"Rgb","activeLayer":7,
              "selectedLayers":[7],"hasSelection":false,"quickMask":false,"layerMaskView":null,
              "channels":{"target":{"kind":"composite"},"compositeVisible":true},
              "layers":[]
            }""",
        )
        blockedVariants.forEach {
            assertNotEquals(raw, it)
            assertIs<CraftPhotoAgentInspection.Blocked>(CraftPhotoAgent.inspect(it))
        }

        val withSelection = assertIs<CraftPhotoAgentInspection.Ready>(
            CraftPhotoAgent.inspect(raw.replace("\"hasSelection\":false", "\"hasSelection\":true"))
        ).context
        assertTrue(withSelection.hasSelection)
        assertTrue(CraftPhotoAgent.planState(withSelection).getValue("hasSelection").jsonPrimitive.boolean)

        val adjustmentLayer = assertIs<CraftPhotoAgentInspection.Ready>(
            CraftPhotoAgent.inspect(raw.replace("\"kind\":\"Pixel\"", "\"kind\":\"Adjustment\""))
        ).context
        assertEquals("Adjustment", adjustmentLayer.activeLayerKind)

        val maskedAndStyled = assertIs<CraftPhotoAgentInspection.Ready>(
            CraftPhotoAgent.inspect(
                raw.replace("\"hasMask\":false", "\"hasMask\":true")
                    .replace("\"blend\":\"Normal\"", "\"blend\":\"Normal\",\"effects\":{}")
                    .replace("\"mode\":\"Rgb\"", "\"mode\":\"RGB\"")
            )
        ).context
        assertEquals("7", maskedAndStyled.activeLayerId)

        val multiLayer = """{
          "width":601,"height":401,"revision":4,"mode":"Rgb","activeLayer":7,
          "selectedLayers":[7,8],"hasSelection":false,"quickMask":false,"layerMaskView":null,
          "channels":{"target":{"kind":"composite"},"compositeVisible":true},
          "layers":[
            {"id":5,"kind":"Group","selected":false,"visible":true,"children":[
              {"id":7,"kind":"Type","selected":true,"visible":true,"hasMask":true,"effects":{}}
            ]},
            {"id":8,"kind":"Pixel","selected":true,"visible":true,"hasMask":false}
          ]
        }"""
        val nested = assertIs<CraftPhotoAgentInspection.Ready>(CraftPhotoAgent.inspect(multiLayer)).context
        assertEquals(3, nested.layerCount)
        assertEquals("Type", nested.activeLayerKind)
        assertEquals("photocraft:v1:601:401:7", nested.contextToken)
    }

    @Test
    fun catalogMustMatchTheCurrentInspectionAndEveryOfferedOperationMustBeAvailable() {
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "crop", catalog().copy(revision = "5"), raw))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "crop", catalog().copy(contextToken = "other"), raw))
        val cropOnly = catalog().copy(capabilities = listOf(capability("image.crop")))
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "crop", cropOnly, raw))
        assertEquals(10, plan.candidates.size)
        assertEquals(4, plan.candidates.count { it.id.startsWith("photo.half.") })
        assertTrue(plan.candidates.all { it.edits.single().commandId == "image.crop" })
        val disabled = catalog().copy(capabilities = listOf(capability("image.crop", false)))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "crop", disabled, raw))
    }

    @Test
    fun originalOfferCannotApproveAChangedSessionOrCandidate() {
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "crop left", catalog(), raw))
        val candidate = plan.candidates.single { it.id == "photo.half.left" }
        val receipt = plan.offer.renderedPreview(candidate, catalog(), "frame-1")
        val policy = CraftAutomationPolicy(setOf("image.crop", "image.adjustments.desaturate"))
        assertFails { plan.offer.reviewedEdits(candidate, receipt, catalog().copy(sessionId = "reopened"), policy) }
        assertFails { plan.offer.reviewedEdits(candidate.copy(id = "photo.half.right"), receipt, catalog(), policy) }
        assertEquals(candidate.edits, plan.offer.reviewedEdits(candidate, receipt, catalog(), policy))
    }

    @Test
    fun rotationCandidatesUsePhotoCraftCanvasTurnsAndAdvertiseDimensions() {
        val rotations = listOf("image.imageRotation.90cw", "image.imageRotation.90ccw", "image.imageRotation.180")
        val current = catalog().copy(capabilities = catalog().capabilities + rotations.map { capability(it) })
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "rotate", current, raw))
        assertEquals(19, plan.candidates.size)
        for ((side, id, size) in listOf(
            Triple("right", rotations[0], "401 × 601 px"),
            Triple("left", rotations[1], "401 × 601 px"),
            Triple("180", rotations[2], "601 × 401 px"),
        )) {
            val rotation = plan.candidates.single { it.id == "photo.rotate.$side" }
            assertEquals(listOf(id), rotation.edits.map { it.commandId })
            assertTrue(rotation.edits.single().parameters.isEmpty())
            assertTrue(rotation.description.contains(size))
            val combined = plan.candidates.single { it.id == "photo.mono.rotate.$side" }
            assertEquals(listOf("image.adjustments.desaturate", id), combined.edits.map { it.commandId })
            assertTrue(combined.edits.all { it.parameters.isEmpty() })
            assertTrue(combined.description.contains(size))
        }
        val candidate = plan.candidates.single { it.id == "photo.mono.rotate.right" }
        val receipt = plan.offer.renderedPreview(candidate, current, "frame-1")
        val policy = CraftAutomationPolicy(rotations.toSet() + "image.adjustments.desaturate" + "image.crop")
        assertEquals(candidate.edits, plan.offer.reviewedEdits(candidate, receipt, current, policy))
        assertFails { plan.offer.reviewedEdits(candidate, receipt, current.copy(sessionId = "reopened"), policy) }
        assertFails { plan.offer.reviewedEdits(candidate.copy(edits = candidate.edits.reversed()), receipt, current, policy) }
    }

    @Test
    fun rotationsRequireRealCapabilitiesAndTheSameStrictPhotoContext() {
        val turn = capability("image.imageRotation.90cw")
        val noMono = catalog().copy(capabilities = listOf(turn))
        val plan = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "rotate", noMono, raw))
        assertEquals(listOf("photo.rotate.right"), plan.candidates.map { it.id })
        val disabled = noMono.copy(capabilities = listOf(turn.copy(enabled = false)))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "rotate", disabled, raw))
        val noPreview = noMono.copy(capabilities = listOf(turn.copy(previewable = false)))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "rotate", noPreview, raw))
        val noJournal = noMono.copy(capabilities = listOf(turn.copy(journal = false)))
        assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "rotate", noJournal, raw))
        for (unsafe in listOf(
            raw.replace("\"quickMask\":false", "\"quickMask\":true"),
            raw.replace("\"compositeVisible\":true", "\"compositeVisible\":false"),
            raw.replace("\"mode\":\"Rgb\"", "\"mode\":\"Grayscale\""),
            raw.replace("\"activeLayer\":7", "\"activeLayer\":99"),
        )) {
            assertIs<CraftPhotoAgentPlan.Blocked>(CraftPhotoAgent.prepare("r", "rotate", noMono, unsafe))
        }
        val selected = raw.replace("\"hasSelection\":false", "\"hasSelection\":true")
        val withSelection = assertIs<CraftPhotoAgentPlan.Ready>(CraftPhotoAgent.prepare("r", "rotate", noMono, selected))
        assertEquals(listOf("photo.rotate.right"), withSelection.candidates.map { it.id })
    }

    @Test
    fun xHeaderFormatCompilesToExact1500By500Dimensions() {
        assertEquals(1500, CraftPhotoFormat.X_HEADER.width)
        assertEquals(500, CraftPhotoFormat.X_HEADER.height)

        val catalog = formatCatalog(601, 401)
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(catalog, raw, workshopFormats = true)
        )
        val recipe = CraftEditRecipe(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_FORMAT, option = CraftPhotoFormat.X_HEADER.wireId))
        )
        val candidate = CraftRecipeCompiler.photo(recipe, ready.toolbox, "X Header")
        assertEquals(listOf("image.crop", "image.imageSize"), candidate.edits.map { it.commandId })

        val crop = candidate.edits[0].parameters
        assertEquals(0, crop.getValue("x").jsonPrimitive.int)
        assertEquals(100, crop.getValue("y").jsonPrimitive.int)
        assertEquals(600, crop.getValue("width").jsonPrimitive.int)
        assertEquals(200, crop.getValue("height").jsonPrimitive.int)

        val resize = candidate.edits[1].parameters
        assertEquals(1500, resize.getValue("width").jsonPrimitive.int)
        assertEquals(500, resize.getValue("height").jsonPrimitive.int)
        assertEquals("automatic", resize.getValue("resample").jsonPrimitive.content)

        assertIs<CraftPhotoAgentPlan.Ready>(
            CraftPhotoAgent.offerPlan("r-x-header", "X Header", catalog, ready, candidate, emptyList())
        )

        // A canvas already at 3:1 aspect skips crop and only resizes to 1500 × 500.
        val wideReady = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(formatCatalog(900, 300), inspectionFor(900, 300), workshopFormats = true)
        )
        val resizeOnly = CraftRecipeCompiler.photo(recipe, wideReady.toolbox, "X Header")
        assertEquals(listOf("image.imageSize"), resizeOnly.edits.map { it.commandId })
        assertEquals(1500, resizeOnly.edits.single().parameters.getValue("width").jsonPrimitive.int)
        assertEquals(500, resizeOnly.edits.single().parameters.getValue("height").jsonPrimitive.int)
    }

    @Test
    fun whatsAppStickerFormatCompilesToExact512By512Dimensions() {
        assertEquals(512, CraftPhotoFormat.WHATSAPP_STICKER_SIZE.width)
        assertEquals(512, CraftPhotoFormat.WHATSAPP_STICKER_SIZE.height)

        val catalog = formatCatalog(601, 401)
        val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(catalog, raw, workshopFormats = true)
        )
        val recipe = CraftEditRecipe(
            listOf(
                CraftRecipeStep(
                    CraftRecipeTool.PHOTO_FORMAT,
                    option = CraftPhotoFormat.WHATSAPP_STICKER_SIZE.wireId,
                )
            )
        )
        val candidate = CraftRecipeCompiler.photo(recipe, ready.toolbox, "WhatsApp Sticker")
        assertEquals(listOf("image.crop", "image.imageSize"), candidate.edits.map { it.commandId })

        val crop = candidate.edits[0].parameters
        assertEquals(100, crop.getValue("x").jsonPrimitive.int)
        assertEquals(0, crop.getValue("y").jsonPrimitive.int)
        assertEquals(401, crop.getValue("width").jsonPrimitive.int)
        assertEquals(401, crop.getValue("height").jsonPrimitive.int)

        val resize = candidate.edits[1].parameters
        assertEquals(512, resize.getValue("width").jsonPrimitive.int)
        assertEquals(512, resize.getValue("height").jsonPrimitive.int)
        assertEquals("automatic", resize.getValue("resample").jsonPrimitive.content)

        assertIs<CraftPhotoAgentPlan.Ready>(
            CraftPhotoAgent.offerPlan("r-wa-sticker", "WhatsApp Sticker", catalog, ready, candidate, emptyList())
        )

        // A canvas already at 1:1 square skips crop and only resizes to 512 × 512.
        val squareReady = assertIs<CraftPhotoAgentToolbox.Ready>(
            CraftPhotoAgent.toolbox(formatCatalog(1024, 1024), inspectionFor(1024, 1024), workshopFormats = true)
        )
        val resizeOnly = CraftRecipeCompiler.photo(recipe, squareReady.toolbox, "WhatsApp Sticker")
        assertEquals(listOf("image.imageSize"), resizeOnly.edits.map { it.commandId })
        assertEquals(512, resizeOnly.edits.single().parameters.getValue("width").jsonPrimitive.int)
        assertEquals(512, resizeOnly.edits.single().parameters.getValue("height").jsonPrimitive.int)
    }

    @Test
    fun followUpMonochromeStepCompilesToSingleDesaturateWithoutReRunningCropOrResize() {
        for ((format, width, height) in listOf(
            Triple(CraftPhotoFormat.X_HEADER, 1500, 500),
            Triple(CraftPhotoFormat.WHATSAPP_STICKER_SIZE, 512, 512),
        )) {
            val formattedCatalog = formatCatalog(width, height, revision = 5)
            val formattedRaw = inspectionFor(width, height, revision = 5)
            val ready = assertIs<CraftPhotoAgentToolbox.Ready>(
                CraftPhotoAgent.toolbox(formattedCatalog, formattedRaw, workshopFormats = true)
            )

            // Follow-up monochrome recipe compiles to a single desaturate step with no crop/resize.
            val monoOnly = CraftRecipeCompiler.photo(
                CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_MONO))),
                ready.toolbox,
                "Black and white",
            )
            assertEquals(listOf("image.adjustments.desaturate"), monoOnly.edits.map { it.commandId })
            assertTrue(monoOnly.edits.single().parameters.isEmpty())

            // Even a combined [PHOTO_MONO, PHOTO_FORMAT] recipe on an already-formatted canvas
            // emits only the single desaturate edit and does not re-run crop or resize.
            val combined = CraftRecipeCompiler.photo(
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_MONO),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_FORMAT, option = format.wireId),
                    )
                ),
                ready.toolbox,
                "Monochrome ${format.wireId}",
            )
            assertEquals(listOf("image.adjustments.desaturate"), combined.edits.map { it.commandId })
            assertTrue(combined.edits.single().parameters.isEmpty())

            // Re-running the format step alone on an already-matching canvas is rejected as a no-op.
            assertFailsWith<IllegalStateException> {
                CraftRecipeCompiler.photo(
                    CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_FORMAT, option = format.wireId))),
                    ready.toolbox,
                    format.wireId,
                )
            }
        }
    }
}
