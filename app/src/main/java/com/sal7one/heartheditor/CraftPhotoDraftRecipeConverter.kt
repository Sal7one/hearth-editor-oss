package com.sal7one.heartheditor

import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.craft.CraftEdit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

/**
 * Result of converting staged PhotoCraft drafts into a portable [CraftEditRecipe].
 *
 * [convertedCount] matches `recipe?.steps?.size ?: 0` (the deduplicated, capped step count).
 * [skippedCommands] lists unsupported (or non-convertible) PhotoCraft command IDs in first-seen
 * order without duplicates.
 */
internal data class PhotoDraftRecipeConversion(
    val recipe: CraftEditRecipe?,
    val convertedCount: Int,
    val skippedCommands: List<String>,
)

/**
 * Deterministically converts staged PhotoCraft [CraftEdit] drafts into a valid portable
 * [CraftEditRecipe] suitable for saving as a reusable Photo preset.
 *
 * - Unwraps `hearth.photo.intensity` wrappers cleanly (supporting both native `"id"` and `"command"`
 *   inner keys, and treating `opacity <= 0` as a no-op).
 * - Clamps numeric values into each [CraftRecipeTool.amountRange] and filters out neutral or
 *   sub-threshold values so every emitted step satisfies both [CraftRecipeStep] invariants and
 *   [dev.hearth.core.automation.CraftRecipeCompiler.photo] compilation thresholds.
 * - Deduplicates repeated steps for the same [CraftRecipeTool], keeping the last value while
 *   preserving first-seen tool order.
 * - Caps the final recipe at [CraftEditRecipe.MAX_STEPS] steps.
 */
internal fun convertPhotoDraftsToRecipe(
    stagedEdits: List<CraftEdit>,
): PhotoDraftRecipeConversion {
    val stepsByTool = linkedMapOf<CraftRecipeTool, CraftRecipeStep>()
    val skipped = linkedSetOf<String>()

    fun recordStep(step: CraftRecipeStep?) {
        if (step != null) {
            stepsByTool[step.tool] = step
        }
    }

    fun recordSkipped(commandId: String) {
        if (commandId.isNotBlank()) {
            skipped += commandId
        }
    }

    for (edit in stagedEdits) {
        when (val unwrapped = unwrapIntensityDraft(edit)) {
            UnwrappedPhotoDraft.NoOp -> continue
            is UnwrappedPhotoDraft.Invalid -> {
                recordSkipped(unwrapped.commandId)
                continue
            }
            is UnwrappedPhotoDraft.Active -> {
                convertSinglePhotoDraft(
                    commandId = unwrapped.id,
                    params = unwrapped.params,
                    recordStep = ::recordStep,
                    recordSkipped = ::recordSkipped,
                )
            }
        }
    }

    val cappedSteps = stepsByTool.values.take(CraftEditRecipe.MAX_STEPS)
    val recipe =
        if (cappedSteps.isEmpty()) null
        else runCatching { CraftEditRecipe(cappedSteps) }.getOrNull()

    return PhotoDraftRecipeConversion(
        recipe = recipe,
        convertedCount = recipe?.steps?.size ?: 0,
        skippedCommands = skipped.toList(),
    )
}

private const val PHOTO_INTENSITY_COMMAND = "hearth.photo.intensity"
private const val MAX_INTENSITY_UNWRAP_DEPTH = 4
private const val EXPOSURE_MIN_EFFECTIVE_STOPS = 0.05
private const val BIPOLAR_MIN_EFFECTIVE_AMOUNT = 3.0
private const val DEFAULT_PHOTO_FILTER_DENSITY = 25.0
private const val DEFAULT_UNSHARP_AMOUNT = 50.0
private const val DEFAULT_REDUCE_NOISE_STRENGTH = 6.0
private const val DEFAULT_ADD_NOISE_AMOUNT = 12.5

private val WARMING_FILTER_PRESETS = setOf("warming85", "warmingLBA", "warming81")
private val COOLING_FILTER_PRESETS = setOf("cooling80", "coolingLBB", "cooling82")

private val CAMERA_RAW_MAPPED_KEYS =
    setOf(
        "exposure",
        "contrast",
        "temperature",
        "vibrance",
        "saturation",
        "clarity",
        "dehaze",
        "vignetteAmount",
        "vignette",
    )

private val CAMERA_RAW_METADATA_KEYS = setOf("layer")

private sealed interface UnwrappedPhotoDraft {
    data class Active(val id: String, val params: JsonObject) : UnwrappedPhotoDraft
    data object NoOp : UnwrappedPhotoDraft
    data class Invalid(val commandId: String) : UnwrappedPhotoDraft
}

private fun unwrapIntensityDraft(edit: CraftEdit): UnwrappedPhotoDraft {
    var currentId = edit.id
    var currentParams = edit.params
    var depth = 0

    while (currentId == PHOTO_INTENSITY_COMMAND) {
        if (depth >= MAX_INTENSITY_UNWRAP_DEPTH) {
            return UnwrappedPhotoDraft.Invalid(PHOTO_INTENSITY_COMMAND)
        }
        val opacityElement = currentParams["opacity"]
        if (opacityElement != null && opacityElement !is JsonNull) {
            val opacity = opacityElement.finiteDoubleOrNull()
                ?: return UnwrappedPhotoDraft.Invalid(PHOTO_INTENSITY_COMMAND)
            if (opacity <= 0.0) {
                return UnwrappedPhotoDraft.NoOp
            }
        }
        val innerId =
            currentParams.nonBlankStringOrNull("id")
                ?: currentParams.nonBlankStringOrNull("command")
                ?: return UnwrappedPhotoDraft.Invalid(PHOTO_INTENSITY_COMMAND)
        val rawInnerParams = currentParams["params"]
        val innerParams =
            when (rawInnerParams) {
                null, JsonNull -> buildJsonObject {}
                is JsonObject -> rawInnerParams
                else -> return UnwrappedPhotoDraft.Invalid(PHOTO_INTENSITY_COMMAND)
            }
        currentId = innerId
        currentParams = innerParams
        depth++
    }

    if (currentId.isBlank()) {
        return UnwrappedPhotoDraft.NoOp
    }
    return UnwrappedPhotoDraft.Active(currentId, currentParams)
}

private fun convertSinglePhotoDraft(
    commandId: String,
    params: JsonObject,
    recordStep: (CraftRecipeStep?) -> Unit,
    recordSkipped: (String) -> Unit,
) {
    when (commandId) {
        "image.adjustments.exposure" -> {
            val step =
                bipolarAmountStep(
                    tool = CraftRecipeTool.PHOTO_EXPOSURE,
                    raw = params.finiteDoubleOrNull("exposure"),
                    decimals = 2,
                    minEffectiveAbs = EXPOSURE_MIN_EFFECTIVE_STOPS,
                )
            if (step != null) {
                recordStep(step)
            } else {
                val offset = params.finiteDoubleOrNull("offset") ?: 0.0
                val gamma = params.finiteDoubleOrNull("gamma") ?: 1.0
                if (offset != 0.0 || gamma != 1.0) {
                    recordSkipped(commandId)
                }
            }
        }

        "image.adjustments.brightnessContrast" -> {
            recordStep(
                bipolarAmountStep(
                    tool = CraftRecipeTool.PHOTO_BRIGHTNESS,
                    raw = params.finiteDoubleOrNull("brightness"),
                    decimals = 0,
                    minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
                )
            )
            recordStep(
                bipolarAmountStep(
                    tool = CraftRecipeTool.PHOTO_CONTRAST,
                    raw = params.finiteDoubleOrNull("contrast"),
                    decimals = 0,
                    minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
                )
            )
        }

        "image.adjustments.vibrance" -> {
            recordStep(
                bipolarAmountStep(
                    tool = CraftRecipeTool.PHOTO_VIBRANCE,
                    raw = params.finiteDoubleOrNull("vibrance"),
                    decimals = 0,
                    minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
                )
            )
            recordStep(
                bipolarAmountStep(
                    tool = CraftRecipeTool.PHOTO_SATURATION,
                    raw = params.finiteDoubleOrNull("saturation"),
                    decimals = 0,
                    minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
                )
            )
        }

        "image.adjustments.shadowsHighlights" -> {
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_SHADOWS,
                    raw = params.finiteDoubleOrNull("shadowAmount"),
                    decimals = 0,
                )
            )
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_HIGHLIGHTS,
                    raw = params.finiteDoubleOrNull("highlightAmount"),
                    decimals = 0,
                )
            )
        }

        "image.adjustments.photoFilter" -> {
            convertPhotoFilterDraft(params, recordStep, recordSkipped)
        }

        "image.adjustments.desaturate" -> {
            recordStep(flagStep(CraftRecipeTool.PHOTO_MONO))
        }

        "image.adjustments.invert" -> {
            recordStep(flagStep(CraftRecipeTool.PHOTO_INVERT))
        }

        "image.autoTone",
        "image.autoContrast",
        "image.autoColor" -> {
            recordStep(flagStep(CraftRecipeTool.PHOTO_AUTO_TONE))
        }

        "filter.cameraRaw" -> {
            convertCameraRawDraft(params, recordStep, recordSkipped)
        }

        "filter.blur.gaussianBlur" -> {
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_BLUR,
                    raw = params.finiteDoubleOrNull("radius"),
                    decimals = 1,
                )
            )
        }

        "filter.sharpen.unsharpMask" -> {
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_SHARPEN,
                    raw = params.finiteDoubleOrDefault("amount", DEFAULT_UNSHARP_AMOUNT),
                    decimals = 0,
                )
            )
        }

        "filter.noise.reduceNoise" -> {
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_DENOISE,
                    raw = params.finiteDoubleOrDefault("strength", DEFAULT_REDUCE_NOISE_STRENGTH),
                    decimals = 1,
                )
            )
        }

        "filter.noise.addNoise" -> {
            recordStep(
                positiveAmountStep(
                    tool = CraftRecipeTool.PHOTO_GRAIN,
                    raw = params.finiteDoubleOrDefault("amount", DEFAULT_ADD_NOISE_AMOUNT),
                    decimals = 1,
                )
            )
        }

        "filter.stylize.oilPaint" -> {
            recordStep(flagStep(CraftRecipeTool.PHOTO_OIL_PAINT))
        }

        "layer.removeBackground" -> {
            recordStep(flagStep(CraftRecipeTool.PHOTO_REMOVE_BG))
        }

        "image.imageRotation.90cw" -> {
            recordStep(optionStep(CraftRecipeTool.PHOTO_ROTATE, "right"))
        }

        "image.imageRotation.90ccw" -> {
            recordStep(optionStep(CraftRecipeTool.PHOTO_ROTATE, "left"))
        }

        "image.imageRotation.180" -> {
            recordStep(optionStep(CraftRecipeTool.PHOTO_ROTATE, "around"))
        }

        "image.imageRotation.flipCanvasHorizontal" -> {
            recordStep(optionStep(CraftRecipeTool.PHOTO_FLIP, "horizontal"))
        }

        "image.imageRotation.flipCanvasVertical" -> {
            recordStep(optionStep(CraftRecipeTool.PHOTO_FLIP, "vertical"))
        }

        else -> {
            recordSkipped(commandId)
        }
    }
}

private fun convertPhotoFilterDraft(
    params: JsonObject,
    recordStep: (CraftRecipeStep?) -> Unit,
    recordSkipped: (String) -> Unit,
) {
    val commandId = "image.adjustments.photoFilter"
    val density = params.finiteDoubleOrDefault("density", DEFAULT_PHOTO_FILTER_DENSITY)
    if (density == null) {
        recordSkipped(commandId)
        return
    }
    if (density <= 0.0) {
        return
    }
    val customColor = params["color"]
    if (customColor != null && customColor !is JsonNull) {
        recordSkipped(commandId)
        return
    }
    val rawFilter = params["filter"]
    val filter =
        when (rawFilter) {
            null, JsonNull -> "warming85"
            is JsonPrimitive ->
                rawFilter.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                    ?: run {
                        recordSkipped(commandId)
                        return
                    }
            else -> {
                recordSkipped(commandId)
                return
            }
        }
    val normalized = filter.lowercase()
    val signedWarmth =
        when {
            filter in WARMING_FILTER_PRESETS || normalized.startsWith("warming") -> density
            filter in COOLING_FILTER_PRESETS || normalized.startsWith("cooling") -> -density
            else -> {
                recordSkipped(commandId)
                return
            }
        }
    recordStep(
        bipolarAmountStep(
            tool = CraftRecipeTool.PHOTO_WARMTH,
            raw = signedWarmth,
            decimals = 0,
            minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
        )
    )
}

private fun convertCameraRawDraft(
    params: JsonObject,
    recordStep: (CraftRecipeStep?) -> Unit,
    recordSkipped: (String) -> Unit,
) {
    val rawVignette =
        params.finiteDoubleOrNull("vignetteAmount")?.takeIf { it != 0.0 }
            ?: params.finiteDoubleOrNull("vignette")

    val emitted =
        listOfNotNull(
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_EXPOSURE,
                raw = params.finiteDoubleOrNull("exposure"),
                decimals = 2,
                minEffectiveAbs = EXPOSURE_MIN_EFFECTIVE_STOPS,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_CONTRAST,
                raw = params.finiteDoubleOrNull("contrast"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_WARMTH,
                raw = params.finiteDoubleOrNull("temperature"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_VIBRANCE,
                raw = params.finiteDoubleOrNull("vibrance"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_SATURATION,
                raw = params.finiteDoubleOrNull("saturation"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_CLARITY,
                raw = params.finiteDoubleOrNull("clarity"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_DEHAZE,
                raw = params.finiteDoubleOrNull("dehaze"),
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
            bipolarAmountStep(
                tool = CraftRecipeTool.PHOTO_VIGNETTE,
                raw = rawVignette,
                decimals = 0,
                minEffectiveAbs = BIPOLAR_MIN_EFFECTIVE_AMOUNT,
            ),
        )

    if (emitted.isNotEmpty()) {
        emitted.forEach(recordStep)
        return
    }

    val hasUnmappedActiveSetting =
        params.entries.any { (key, value) ->
            key !in CAMERA_RAW_MAPPED_KEYS &&
                key !in CAMERA_RAW_METADATA_KEYS &&
                value !is JsonNull &&
                (value.finiteDoubleOrNull()?.let { it != 0.0 } ?: true)
        }
    if (hasUnmappedActiveSetting) {
        recordSkipped("filter.cameraRaw")
    }
}

private fun bipolarAmountStep(
    tool: CraftRecipeTool,
    raw: Double?,
    decimals: Int,
    minEffectiveAbs: Double,
): CraftRecipeStep? {
    val value = raw?.takeIf { it.isFinite() && it != 0.0 } ?: return null
    val bounds = tool.amountRange ?: return null
    val clamped = value.coerceIn(bounds.start, bounds.endInclusive)
    val rounded = roundToDecimals(clamped, decimals).coerceIn(bounds.start, bounds.endInclusive)
    if (!rounded.isFinite() || rounded == 0.0 || abs(rounded) < minEffectiveAbs || rounded !in bounds) {
        return null
    }
    return CraftRecipeStep(tool, amount = rounded)
}

private fun positiveAmountStep(
    tool: CraftRecipeTool,
    raw: Double?,
    decimals: Int,
): CraftRecipeStep? {
    val value = raw?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    val bounds = tool.amountRange ?: return null
    val clamped = value.coerceIn(bounds.start, bounds.endInclusive)
    val rounded = roundToDecimals(clamped, decimals).coerceIn(bounds.start, bounds.endInclusive)
    if (!rounded.isFinite() || rounded == 0.0 || rounded !in bounds) {
        return null
    }
    return CraftRecipeStep(tool, amount = rounded)
}

private fun optionStep(tool: CraftRecipeTool, option: String): CraftRecipeStep? {
    if (tool.amountRange != null || option !in tool.options) return null
    return CraftRecipeStep(tool, option = option)
}

private fun flagStep(tool: CraftRecipeTool): CraftRecipeStep? {
    if (tool.amountRange != null || tool.options.isNotEmpty()) return null
    return CraftRecipeStep(tool)
}

private fun roundToDecimals(value: Double, decimals: Int): Double {
    val rounded =
        when (decimals) {
            0 -> value.roundToInt().toDouble()
            1 -> (value * 10.0).roundToInt() / 10.0
            2 -> (value * 100.0).roundToInt() / 100.0
            else -> {
                var factor = 1.0
                repeat(decimals) { factor *= 10.0 }
                (value * factor).roundToInt() / factor
            }
        }
    return if (rounded == 0.0) 0.0 else rounded
}

private fun JsonObject.finiteDoubleOrNull(key: String): Double? =
    this[key]?.finiteDoubleOrNull()

private fun JsonObject.finiteDoubleOrDefault(key: String, default: Double): Double? {
    val element = this[key]
    if (element == null || element is JsonNull) return default
    return element.finiteDoubleOrNull()
}

private fun JsonObject.nonBlankStringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.takeIf { it.isNotBlank() }

private fun JsonElement.finiteDoubleOrNull(): Double? =
    (this as? JsonPrimitive)
        ?.takeUnless { it.isString }
        ?.doubleOrNull
        ?.takeIf { it.isFinite() }
