package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftAgentToolbox
import dev.hearth.core.automation.CraftBackend
import dev.hearth.core.automation.CraftCapability
import dev.hearth.core.automation.CraftCatalog
import dev.hearth.core.automation.CraftPhotoAgentContext
import dev.hearth.core.automation.CraftPhotoTools
import dev.hearth.core.automation.CraftRecipeCompiler
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.craft.CraftEdit
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftPhotoDraftRecipeConverterTest {

    private fun photoToolbox(): CraftAgentToolbox {
        val commands =
            listOf(
                "image.adjustments.exposure",
                "image.adjustments.brightnessContrast",
                "image.adjustments.vibrance",
                "image.adjustments.shadowsHighlights",
                "image.adjustments.photoFilter",
                "image.adjustments.desaturate",
                "image.adjustments.invert",
                "image.autoTone",
                "image.autoContrast",
                "image.autoColor",
                "filter.cameraRaw",
                "filter.blur.gaussianBlur",
                "filter.sharpen.unsharpMask",
                "filter.noise.reduceNoise",
                "filter.noise.addNoise",
                "filter.stylize.oilPaint",
                "layer.removeBackground",
                "image.imageRotation.90cw",
                "image.imageRotation.90ccw",
                "image.imageRotation.180",
                "image.imageRotation.flipCanvasHorizontal",
                "image.imageRotation.flipCanvasVertical",
            )
        val catalog =
            CraftCatalog(
                backend = CraftBackend.PHOTO,
                engineBuild = "test-build",
                projectId = "proj-1",
                sessionId = "session-1",
                revision = "1",
                contextToken = "photocraft:v1:1000:1000:1",
                capabilities =
                    commands.map { id ->
                        CraftCapability(
                            id = id,
                            label = id,
                            menu = listOf("Image"),
                            parameters = "{}",
                            enabled = true,
                            disabledReason = null,
                            journal = true,
                            previewable = true,
                        )
                    },
            )
        val context =
            CraftPhotoAgentContext(
                width = 1000,
                height = 1000,
                activeLayerId = "1",
                revision = "1",
                contextToken = catalog.contextToken,
            )
        return CraftPhotoTools.build(catalog, context)
    }

    @Test
    fun convertsExposureAdjustmentAndSkipsNeutralOrSubThreshold() {
        val positive =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.exposure",
                        buildJsonObject {
                            put("exposure", 0.65)
                            put("offset", 0.0)
                            put("gamma", 1.0)
                        },
                    )
                )
            )
        assertEquals(1, positive.convertedCount)
        assertTrue(positive.skippedCommands.isEmpty())
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_EXPOSURE, amount = 0.65)),
            positive.recipe?.steps,
        )

        val neutral =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.exposure",
                        buildJsonObject {
                            put("exposure", 0.0)
                            put("offset", 0.0)
                            put("gamma", 1.0)
                        },
                    ),
                    CraftEdit(
                        "image.adjustments.exposure",
                        buildJsonObject { put("exposure", 0.01) },
                    ),
                )
            )
        assertNull(neutral.recipe)
        assertEquals(0, neutral.convertedCount)
        assertTrue(neutral.skippedCommands.isEmpty())
    }

    @Test
    fun convertsBrightnessAndContrastBothAndIndividually() {
        val both =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject {
                            put("brightness", 24)
                            put("contrast", -15)
                            put("legacy", false)
                        },
                    )
                )
            )
        assertEquals(2, both.convertedCount)
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_BRIGHTNESS, amount = 24.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = -15.0),
            ),
            both.recipe?.steps,
        )

        val brightnessOnly =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject {
                            put("brightness", -30)
                            put("contrast", 0)
                        },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_BRIGHTNESS, amount = -30.0)),
            brightnessOnly.recipe?.steps,
        )

        val contrastOnly =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject {
                            put("brightness", 0)
                            put("contrast", 32)
                        },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 32.0)),
            contrastOnly.recipe?.steps,
        )
    }

    @Test
    fun convertsVibranceAndSaturationBothAndIndividually() {
        val both =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.vibrance",
                        buildJsonObject {
                            put("vibrance", 28)
                            put("saturation", -12)
                        },
                    )
                )
            )
        assertEquals(2, both.convertedCount)
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 28.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_SATURATION, amount = -12.0),
            ),
            both.recipe?.steps,
        )

        val saturationOnly =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.vibrance",
                        buildJsonObject { put("saturation", 40) },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_SATURATION, amount = 40.0)),
            saturationOnly.recipe?.steps,
        )
    }

    @Test
    fun convertsShadowsAndHighlightsBothAndIndividually() {
        val both =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject {
                            put("shadowAmount", 42)
                            put("highlightAmount", 25)
                        },
                    )
                )
            )
        assertEquals(2, both.convertedCount)
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_SHADOWS, amount = 42.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_HIGHLIGHTS, amount = 25.0),
            ),
            both.recipe?.steps,
        )

        val highlightsOnly =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject {
                            put("shadowAmount", 0)
                            put("highlightAmount", 30)
                        },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_HIGHLIGHTS, amount = 30.0)),
            highlightsOnly.recipe?.steps,
        )
    }

    @Test
    fun convertsPhotoFilterWarmingCoolingAndSkipsUnsupportedColorPresets() {
        val warming =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("filter", "warming85")
                            put("density", 30)
                            put("preserveLuminosity", true)
                        },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 30.0)),
            warming.recipe?.steps,
        )

        val cooling =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("filter", "cooling80")
                            put("density", 22)
                        },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = -22.0)),
            cooling.recipe?.steps,
        )

        val defaultDensity =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject { put("filter", "coolingLBB") },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = -25.0)),
            defaultDensity.recipe?.steps,
        )

        val neutralDensity =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("filter", "warming85")
                            put("density", 0)
                        },
                    )
                )
            )
        assertNull(neutralDensity.recipe)
        assertTrue(neutralDensity.skippedCommands.isEmpty())

        val unsupportedPreset =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("filter", "sepia")
                            put("density", 45)
                        },
                    )
                )
            )
        assertNull(unsupportedPreset.recipe)
        assertEquals(listOf("image.adjustments.photoFilter"), unsupportedPreset.skippedCommands)

        val customColor =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("color", "#ff6600")
                            put("density", 40)
                        },
                    )
                )
            )
        assertNull(customColor.recipe)
        assertEquals(listOf("image.adjustments.photoFilter"), customColor.skippedCommands)
    }

    @Test
    fun convertsCameraRawMultiFieldIncludingBothVignetteKeys() {
        val allEight =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "filter.cameraRaw",
                        buildJsonObject {
                            put("exposure", 0.45)
                            put("contrast", 18)
                            put("temperature", 24)
                            put("vibrance", 16)
                            put("saturation", -10)
                            put("clarity", 32)
                            put("dehaze", 20)
                            put("vignette", -40)
                        },
                    )
                )
            )
        assertEquals(8, allEight.convertedCount)
        assertTrue(allEight.skippedCommands.isEmpty())
        val stepsByTool = allEight.recipe!!.steps.associateBy { it.tool }
        assertEquals(0.45, stepsByTool[CraftRecipeTool.PHOTO_EXPOSURE]?.amount)
        assertEquals(18.0, stepsByTool[CraftRecipeTool.PHOTO_CONTRAST]?.amount)
        assertEquals(24.0, stepsByTool[CraftRecipeTool.PHOTO_WARMTH]?.amount)
        assertEquals(16.0, stepsByTool[CraftRecipeTool.PHOTO_VIBRANCE]?.amount)
        assertEquals(-10.0, stepsByTool[CraftRecipeTool.PHOTO_SATURATION]?.amount)
        assertEquals(32.0, stepsByTool[CraftRecipeTool.PHOTO_CLARITY]?.amount)
        assertEquals(20.0, stepsByTool[CraftRecipeTool.PHOTO_DEHAZE]?.amount)
        assertEquals(-40.0, stepsByTool[CraftRecipeTool.PHOTO_VIGNETTE]?.amount)

        val nativeVignetteAmount =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "filter.cameraRaw",
                        buildJsonObject { put("vignetteAmount", -35) },
                    )
                )
            )
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -35.0)),
            nativeVignetteAmount.recipe?.steps,
        )

        val unmappedOnly =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "filter.cameraRaw",
                        buildJsonObject { put("tint", 35) },
                    )
                )
            )
        assertNull(unmappedOnly.recipe)
        assertEquals(listOf("filter.cameraRaw"), unmappedOnly.skippedCommands)
    }

    @Test
    fun convertsBlurSharpenDenoiseGrainAndOilPaint() {
        val result =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 6.5) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 110) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 4.5) }),
                    CraftEdit("filter.noise.addNoise", buildJsonObject { put("amount", 9.5) }),
                    CraftEdit("filter.stylize.oilPaint"),
                )
            )
        assertEquals(5, result.convertedCount)
        assertTrue(result.skippedCommands.isEmpty())
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_BLUR, amount = 6.5),
                CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 110.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_DENOISE, amount = 4.5),
                CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 9.5),
                CraftRecipeStep(CraftRecipeTool.PHOTO_OIL_PAINT),
            ),
            result.recipe?.steps,
        )

        val zeroBlur =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 0) })
                )
            )
        assertNull(zeroBlur.recipe)
        assertTrue(zeroBlur.skippedCommands.isEmpty())

        val nativeDefaults =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("filter.sharpen.unsharpMask"),
                    CraftEdit("filter.noise.reduceNoise"),
                    CraftEdit("filter.noise.addNoise"),
                )
            )
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 50.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_DENOISE, amount = 6.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 12.5),
            ),
            nativeDefaults.recipe?.steps,
        )
    }

    @Test
    fun convertsDesaturateInvertRemoveBgAndDeduplicatesAutoToneCommands() {
        val result =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.autoTone"),
                    CraftEdit("image.autoContrast"),
                    CraftEdit("image.autoColor"),
                    CraftEdit("image.adjustments.desaturate"),
                    CraftEdit("image.adjustments.invert"),
                    CraftEdit("layer.removeBackground"),
                )
            )
        assertEquals(4, result.convertedCount)
        assertTrue(result.skippedCommands.isEmpty())
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_AUTO_TONE),
                CraftRecipeStep(CraftRecipeTool.PHOTO_MONO),
                CraftRecipeStep(CraftRecipeTool.PHOTO_INVERT),
                CraftRecipeStep(CraftRecipeTool.PHOTO_REMOVE_BG),
            ),
            result.recipe?.steps,
        )
    }

    @Test
    fun convertsRotateAndFlipCommands() {
        val cwAndH =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.imageRotation.90cw"),
                    CraftEdit("image.imageRotation.flipCanvasHorizontal"),
                )
            )
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_ROTATE, option = "right"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_FLIP, option = "horizontal"),
            ),
            cwAndH.recipe?.steps,
        )

        val ccwAndV =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.imageRotation.90ccw"),
                    CraftEdit("image.imageRotation.flipCanvasVertical"),
                )
            )
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_ROTATE, option = "left"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_FLIP, option = "vertical"),
            ),
            ccwAndV.recipe?.steps,
        )

        val rotate180 =
            convertPhotoDraftsToRecipe(listOf(CraftEdit("image.imageRotation.180")))
        assertEquals(
            listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_ROTATE, option = "around")),
            rotate180.recipe?.steps,
        )
    }

    @Test
    fun unwrapsPhotoIntensityWrapperWithIdAndCommandKeys() {
        val result =
            convertPhotoDraftsToRecipe(
                listOf(
                    // Native CraftViewModel / photo_intensity.rs shape ("id" + "params" + "opacity")
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject {
                            put("id", "filter.blur.gaussianBlur")
                            putJsonObject("params") { put("radius", 5.0) }
                            put("opacity", 100)
                        },
                    ),
                    // Alternate wrapper shape ("command" + "params")
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject {
                            put("command", "filter.noise.addNoise")
                            putJsonObject("params") { put("amount", 11.0) }
                        },
                    ),
                    // Wrapped flag command with omitted params
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject {
                            put("id", "image.adjustments.desaturate")
                            put("opacity", 100)
                        },
                    ),
                    // Zero-opacity wrapper is a no-op (not converted, not skipped)
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject {
                            put("id", "filter.stylize.oilPaint")
                            putJsonObject("params") {}
                            put("opacity", 0)
                        },
                    ),
                    // Wrapped unsupported command reports inner command ID
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject {
                            put("id", "filter.stylize.solarize")
                            putJsonObject("params") {}
                            put("opacity", 80)
                        },
                    ),
                )
            )
        assertEquals(3, result.convertedCount)
        assertEquals(listOf("filter.stylize.solarize"), result.skippedCommands)
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_BLUR, amount = 5.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 11.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_MONO),
            ),
            result.recipe?.steps,
        )

        val malformed =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit(
                        "hearth.photo.intensity",
                        buildJsonObject { put("opacity", 100) },
                    )
                )
            )
        assertNull(malformed.recipe)
        assertEquals(listOf("hearth.photo.intensity"), malformed.skippedCommands)
    }

    @Test
    fun clampsOutOfRangeValuesSafelyWithoutThrowing() {
        val highClamped =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 12.5) }),
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject {
                            put("brightness", 150)
                            put("contrast", 100)
                        },
                    ),
                    CraftEdit(
                        "image.adjustments.vibrance",
                        buildJsonObject {
                            put("vibrance", 100)
                            put("saturation", 100)
                        },
                    ),
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject {
                            put("shadowAmount", 100)
                            put("highlightAmount", 100)
                        },
                    ),
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject {
                            put("filter", "warming85")
                            put("density", 100)
                        },
                    ),
                )
            )
        val highSteps = highClamped.recipe!!.steps.associateBy { it.tool }
        assertEquals(1.5, highSteps[CraftRecipeTool.PHOTO_EXPOSURE]?.amount)
        assertEquals(70.0, highSteps[CraftRecipeTool.PHOTO_BRIGHTNESS]?.amount)
        assertEquals(60.0, highSteps[CraftRecipeTool.PHOTO_CONTRAST]?.amount)
        assertEquals(70.0, highSteps[CraftRecipeTool.PHOTO_VIBRANCE]?.amount)
        assertEquals(70.0, highSteps[CraftRecipeTool.PHOTO_SATURATION]?.amount)
        assertEquals(80.0, highSteps[CraftRecipeTool.PHOTO_SHADOWS]?.amount)
        assertEquals(80.0, highSteps[CraftRecipeTool.PHOTO_HIGHLIGHTS]?.amount)
        assertEquals(60.0, highSteps[CraftRecipeTool.PHOTO_WARMTH]?.amount)

        val lowClamped =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", -9.0) }),
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject {
                            put("brightness", -150)
                            put("contrast", -90)
                        },
                    ),
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject {
                            put("shadowAmount", 1)
                            put("highlightAmount", 2)
                        },
                    ),
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 0.1) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 5) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 0.2) }),
                )
            )
        val lowSteps = lowClamped.recipe!!.steps.associateBy { it.tool }
        assertEquals(-1.5, lowSteps[CraftRecipeTool.PHOTO_EXPOSURE]?.amount)
        assertEquals(-70.0, lowSteps[CraftRecipeTool.PHOTO_BRIGHTNESS]?.amount)
        assertEquals(-45.0, lowSteps[CraftRecipeTool.PHOTO_CONTRAST]?.amount)
        assertEquals(5.0, lowSteps[CraftRecipeTool.PHOTO_SHADOWS]?.amount)
        assertEquals(5.0, lowSteps[CraftRecipeTool.PHOTO_HIGHLIGHTS]?.amount)
        assertEquals(0.5, lowSteps[CraftRecipeTool.PHOTO_BLUR]?.amount)
        assertEquals(20.0, lowSteps[CraftRecipeTool.PHOTO_SHARPEN]?.amount)
        assertEquals(1.0, lowSteps[CraftRecipeTool.PHOTO_DENOISE]?.amount)

        val detailHighAndLow =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 80.0) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 500) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 25.0) }),
                    CraftEdit("filter.noise.addNoise", buildJsonObject { put("amount", 200.0) }),
                    CraftEdit(
                        "filter.cameraRaw",
                        buildJsonObject {
                            put("clarity", -100)
                            put("dehaze", -100)
                            put("vignetteAmount", 100)
                            put("temperature", -100)
                        },
                    ),
                )
            )
        val detailSteps = detailHighAndLow.recipe!!.steps.associateBy { it.tool }
        assertEquals(16.0, detailSteps[CraftRecipeTool.PHOTO_BLUR]?.amount)
        assertEquals(250.0, detailSteps[CraftRecipeTool.PHOTO_SHARPEN]?.amount)
        assertEquals(10.0, detailSteps[CraftRecipeTool.PHOTO_DENOISE]?.amount)
        assertEquals(25.0, detailSteps[CraftRecipeTool.PHOTO_GRAIN]?.amount)
        assertEquals(-60.0, detailSteps[CraftRecipeTool.PHOTO_CLARITY]?.amount)
        assertEquals(-40.0, detailSteps[CraftRecipeTool.PHOTO_DEHAZE]?.amount)
        assertEquals(80.0, detailSteps[CraftRecipeTool.PHOTO_VIGNETTE]?.amount)
        assertEquals(-60.0, detailSteps[CraftRecipeTool.PHOTO_WARMTH]?.amount)
    }

    @Test
    fun deduplicatesRepeatedToolsKeepingLastValueAndCapsAtMaxSteps() {
        val deduplicated =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 0.3) }),
                    CraftEdit("image.imageRotation.90cw"),
                    CraftEdit("filter.cameraRaw", buildJsonObject { put("exposure", -0.75); put("clarity", 25) }),
                    CraftEdit("image.imageRotation.180"),
                )
            )
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_EXPOSURE, amount = -0.75),
                CraftRecipeStep(CraftRecipeTool.PHOTO_ROTATE, option = "around"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_CLARITY, amount = 25.0),
            ),
            deduplicated.recipe?.steps,
        )

        val overLimit =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 0.4) }),
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject { put("brightness", 15); put("contrast", 12) },
                    ),
                    CraftEdit(
                        "image.adjustments.vibrance",
                        buildJsonObject { put("vibrance", 20); put("saturation", 10) },
                    ),
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject { put("shadowAmount", 30); put("highlightAmount", 25) },
                    ),
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 3.0) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 80) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 4.0) }),
                    CraftEdit("filter.noise.addNoise", buildJsonObject { put("amount", 6.0) }),
                    CraftEdit("image.adjustments.desaturate"),
                )
            )
        assertNotNull(overLimit.recipe)
        assertEquals(CraftEditRecipe.MAX_STEPS, overLimit.convertedCount)
        assertEquals(CraftEditRecipe.MAX_STEPS, overLimit.recipe!!.steps.size)
        // Re-validate CraftEditRecipe invariants directly.
        assertEquals(overLimit.recipe, CraftEditRecipe(overLimit.recipe!!.steps))
    }

    @Test
    fun reportsUnsupportedCommandsWithoutBreakingValidPeerStepsAndHandlesEmptyOrNeutral() {
        val mixed =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("paint.stroke", buildJsonObject { put("size", 18) }),
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 0.5) }),
                    CraftEdit("paint.stroke", buildJsonObject { put("size", 24) }),
                    CraftEdit("edit.transform.scale", buildJsonObject { put("x", 1.2) }),
                    CraftEdit("filter.stylize.oilPaint"),
                )
            )
        assertEquals(2, mixed.convertedCount)
        assertEquals(listOf("paint.stroke", "edit.transform.scale"), mixed.skippedCommands)
        assertEquals(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_EXPOSURE, amount = 0.5),
                CraftRecipeStep(CraftRecipeTool.PHOTO_OIL_PAINT),
            ),
            mixed.recipe?.steps,
        )

        val empty = convertPhotoDraftsToRecipe(emptyList())
        assertNull(empty.recipe)
        assertEquals(0, empty.convertedCount)
        assertTrue(empty.skippedCommands.isEmpty())

        val allNeutral =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 0) }),
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject { put("brightness", 0); put("contrast", 0) },
                    ),
                    CraftEdit("image.adjustments.vibrance", buildJsonObject { put("vibrance", 0); put("saturation", 0) }),
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject { put("shadowAmount", 0); put("highlightAmount", 0) },
                    ),
                    CraftEdit("image.adjustments.photoFilter", buildJsonObject { put("density", 0) }),
                    CraftEdit("filter.cameraRaw", buildJsonObject { put("clarity", 0); put("dehaze", 0); put("layer", 7) }),
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 0) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 0) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 0) }),
                    CraftEdit("filter.noise.addNoise", buildJsonObject { put("amount", 0) }),
                )
            )
        assertNull(allNeutral.recipe)
        assertEquals(0, allNeutral.convertedCount)
        assertTrue(allNeutral.skippedCommands.isEmpty())

        val onlyUnsupported =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("paint.stroke"),
                    CraftEdit("layer.duplicate"),
                )
            )
        assertNull(onlyUnsupported.recipe)
        assertEquals(0, onlyUnsupported.convertedCount)
        assertEquals(listOf("paint.stroke", "layer.duplicate"), onlyUnsupported.skippedCommands)

        val malformedValues =
            convertPhotoDraftsToRecipe(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", "bad") }),
                    CraftEdit("image.adjustments.vibrance", buildJsonObject { put("vibrance", JsonNull) }),
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", "4") }),
                )
            )
        assertNull(malformedValues.recipe)
        assertEquals(0, malformedValues.convertedCount)
    }

    @Test
    fun roundTripsEverySupportedToolThroughCraftEditRecipeAndCraftRecipeCompiler() {
        val toolbox = photoToolbox()
        val batches =
            listOf(
                listOf(
                    CraftEdit("image.adjustments.exposure", buildJsonObject { put("exposure", 0.5) }),
                    CraftEdit(
                        "image.adjustments.brightnessContrast",
                        buildJsonObject { put("brightness", 20); put("contrast", 15) },
                    ),
                    CraftEdit(
                        "image.adjustments.vibrance",
                        buildJsonObject { put("vibrance", 25); put("saturation", -18) },
                    ),
                    CraftEdit(
                        "image.adjustments.shadowsHighlights",
                        buildJsonObject { put("shadowAmount", 35); put("highlightAmount", 40) },
                    ),
                    CraftEdit(
                        "image.adjustments.photoFilter",
                        buildJsonObject { put("filter", "warming85"); put("density", 22) },
                    ),
                ),
                listOf(
                    CraftEdit(
                        "filter.cameraRaw",
                        buildJsonObject {
                            put("clarity", 30)
                            put("dehaze", 25)
                            put("vignetteAmount", -35)
                            put("temperature", -20)
                        },
                    ),
                    CraftEdit("filter.blur.gaussianBlur", buildJsonObject { put("radius", 4.0) }),
                    CraftEdit("filter.sharpen.unsharpMask", buildJsonObject { put("amount", 90) }),
                    CraftEdit("filter.noise.reduceNoise", buildJsonObject { put("strength", 6.0) }),
                    CraftEdit("filter.noise.addNoise", buildJsonObject { put("amount", 8.5) }),
                ),
                listOf(
                    CraftEdit("image.autoTone"),
                    CraftEdit("image.adjustments.desaturate"),
                    CraftEdit("image.adjustments.invert"),
                    CraftEdit("filter.stylize.oilPaint"),
                    CraftEdit("layer.removeBackground"),
                    CraftEdit("image.imageRotation.90cw"),
                    CraftEdit("image.imageRotation.flipCanvasHorizontal"),
                ),
            )

        batches.forEachIndexed { index, batch ->
            val converted = convertPhotoDraftsToRecipe(batch)
            assertTrue("Batch $index had unexpected skips: ${converted.skippedCommands}", converted.skippedCommands.isEmpty())
            val recipe = requireNotNull(converted.recipe) { "Batch $index produced null recipe" }
            assertEquals(MediaProjectKind.PHOTO, recipe.kind)
            assertEquals(recipe.steps.size, converted.convertedCount)
            // Re-validate CraftEditRecipe invariants directly.
            assertEquals(recipe, CraftEditRecipe(recipe.steps))

            // Forward-compile through CraftRecipeCompiler.photo(...) and invert back.
            val candidate = CraftRecipeCompiler.photo(recipe, toolbox, "Saved Preset $index")
            assertTrue(candidate.edits.isNotEmpty())
            val roundTripped =
                convertPhotoDraftsToRecipe(
                    candidate.edits.map { CraftEdit(it.commandId, it.parameters) }
                )
            assertTrue(roundTripped.skippedCommands.isEmpty())
            assertEquals(recipe, roundTripped.recipe)
        }
    }
}
