package dev.hearth.core.automation

import dev.hearth.core.model.CraftRecipeTool
import kotlinx.serialization.json.*

private val photoLayerKinds = setOf("Pixel", "Group", "Type", "Text", "Shape", "SmartObject", "Adjustment", "Fill", "Filter")
internal fun photoDecisionLayerKind(value: String): String = value.takeIf { it in photoLayerKinds } ?: "Other"

/** Derived from PhotoCraft inspection, not from model output or a guessed image. */
data class CraftPhotoAgentContext(
    val width: Int,
    val height: Int,
    val activeLayerId: String,
    val revision: String,
    val contextToken: String,
    val layerCount: Int = 1,
    val activeLayerKind: String = "Pixel",
    val hasSelection: Boolean = false,
    val hasLayerMask: Boolean = false,
    internal val activeFilter: JsonObject? = null,
    internal val activeAdjustment: JsonObject? = null,
    internal val smartFilters: JsonArray? = null,
) {
    internal val adjustmentTarget: String
        get() = when {
            hasSelection -> "the selected area"
            layerCount > 1 -> "the active layer"
            else -> "the photo"
        }
}

sealed interface CraftPhotoAgentInspection {
    data class Ready(val context: CraftPhotoAgentContext) : CraftPhotoAgentInspection
    data class Blocked(val reason: String) : CraftPhotoAgentInspection
}

sealed interface CraftPhotoAgentPlan {
    data class Ready(
        val offer: CraftOffer,
        val candidates: List<CraftCandidate>,
        /** Every command this offer may run; Apply revalidates against exactly this set. */
        val policy: CraftAutomationPolicy = CraftAutomationPolicy(CraftPhotoTools.presetCommands),
    ) : CraftPhotoAgentPlan
    data class Blocked(val reason: String) : CraftPhotoAgentPlan
}

sealed interface CraftPhotoAgentToolbox {
    data class Ready(val toolbox: CraftAgentToolbox, val context: CraftPhotoAgentContext) : CraftPhotoAgentToolbox
    data class Blocked(val reason: String) : CraftPhotoAgentToolbox
}

/**
 * A narrow source-backed PhotoCraft workflow. The caller must re-inspect immediately before preview
 * and Apply and serialize those steps with editor state changes. This planner owns no model or engine.
 */
object CraftPhotoAgent {
    private const val REVIEW_CROP_ID = "photo.review.crop"
    private const val CROP = "image.crop"
    private val cropKeys = setOf("x", "y", "width", "height")
    private val autoToneCommands = setOf("image.autoTone", "image.autoContrast", "image.autoColor")

    /** Accept any valid open RGB document with at least one visible active layer (including multi-layer, text, shape, masked, or styled documents). */
    fun inspect(raw: String): CraftPhotoAgentInspection {
        if (raw.encodeToByteArray().size > 2 * 1024 * 1024)
            return CraftPhotoAgentInspection.Blocked("Photo inspection is too large")
        return runCatching {
            val root = Json.parseToJsonElement(raw).jsonObject
            fun number(key: String): Int {
                val item = root[key] as? JsonPrimitive ?: error("Missing $key")
                require(!item.isString)
                return requireNotNull(item.intOrNull)
            }
            fun bool(obj: JsonObject, key: String): Boolean {
                val item = obj[key] as? JsonPrimitive ?: error("Missing $key")
                require(!item.isString)
                return requireNotNull(item.booleanOrNull)
            }
            fun id(value: JsonElement?): String {
                val item = value as? JsonPrimitive ?: error("Missing layer ID")
                require(!item.isString && item.content.matches(Regex("[0-9]{1,20}")))
                return item.content
            }
            val width = number("width")
            val height = number("height")
            require(width in 1..300_000 && height in 1..300_000)
            require(width.toLong() * height <= 64L * 1024 * 1024)
            val revisionValue = root["revision"] as? JsonPrimitive ?: error("Missing revision")
            require(!revisionValue.isString && revisionValue.content.toULongOrNull() != null)
            val revision = revisionValue.content
            require(root["mode"]?.jsonPrimitive?.content in setOf("Rgb", "RGB"))
            // Match PhotoCraft's selection panel: a channel or mask view is a different edit target.
            val channels = root["channels"] as? JsonObject ?: error("Missing channel state")
            if (bool(root, "quickMask") || root["layerMaskView"] !is JsonNull ||
                !bool(channels, "compositeVisible") ||
                channels["target"] != buildJsonObject { put("kind", "composite") }
            ) return CraftPhotoAgentInspection.Blocked("Switch to the RGB composite and exit mask editing to preview photo edits.")
            val active = id(root["activeLayer"])
            val layers = root["layers"] as? JsonArray ?: error("Missing layers")
            require(layers.isNotEmpty())
            val seen = mutableSetOf<String>()
            var target: JsonObject? = null
            fun visit(items: JsonArray, parentVisible: Boolean) {
                for (el in items) {
                    val obj = el as? JsonObject ?: error("Invalid layer")
                    val layerId = id(obj["id"])
                    require(seen.add(layerId))
                    val visible = parentVisible && bool(obj, "visible")
                    if (layerId == active) {
                        require(visible) { "The active layer or its group is hidden." }
                        target = obj
                    }
                    (obj["children"] as? JsonArray)?.let { visit(it, visible) }
                }
            }
            visit(layers, true)
            val layer = target ?: error("Active layer not found")
            val kind = layer["kind"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Pixel" } ?: "Pixel"
            val hasSelection = bool(root, "hasSelection")
            val token = "photocraft:v1:$width:$height:$active"
            CraftPhotoAgentInspection.Ready(
                CraftPhotoAgentContext(
                    width = width,
                    height = height,
                    activeLayerId = active,
                    revision = revision,
                    contextToken = token,
                    layerCount = seen.size,
                    activeLayerKind = kind,
                    hasSelection = hasSelection,
                    hasLayerMask = layer["hasMask"] == JsonPrimitive(true),
                    activeFilter = layer["filterLayer"] as? JsonObject,
                    activeAdjustment = layer["adjustment"] as? JsonObject,
                    smartFilters = layer["smartFilters"] as? JsonArray,
                )
            )
        }.getOrElse {
            CraftPhotoAgentInspection.Blocked(
                "Open an RGB photo and select a visible layer in a visible group to run AI edits."
            )
        }
    }

    /** The tools a decision model may combine for this photo, built from the live catalog. */
    fun toolbox(
        catalog: CraftCatalog,
        nativeInspectJson: String,
        workshopFormats: Boolean = false,
        localInstruction: String? = null,
    ): CraftPhotoAgentToolbox {
        val inspected = inspect(nativeInspectJson)
        if (inspected !is CraftPhotoAgentInspection.Ready)
            return CraftPhotoAgentToolbox.Blocked((inspected as CraftPhotoAgentInspection.Blocked).reason)
        val context = inspected.context
        if (catalog.backend != CraftBackend.PHOTO || catalog.revision != context.revision ||
            catalog.contextToken != context.contextToken)
            return CraftPhotoAgentToolbox.Blocked("The photo or active target changed; request a new suggestion.")
        return runCatching<CraftPhotoAgentToolbox> {
            CraftPhotoAgentToolbox.Ready(CraftPhotoTools.build(catalog, context, workshopFormats, localInstruction), context)
        }.getOrElse { CraftPhotoAgentToolbox.Blocked("No supported photo tools are available for this selection.") }
    }

    /** Bounded facts about the photo for the planner's state. The request text is added natively. */
    fun planState(context: CraftPhotoAgentContext): JsonObject = buildJsonObject {
        put("editor", "photo")
        put("width", context.width)
        put("height", context.height)
        put("layers", context.layerCount)
        put("activeLayerKind", photoDecisionLayerKind(context.activeLayerKind))
        put("hasSelection", context.hasSelection)
        put("hasLayerMask", context.hasLayerMask)
    }

    private fun decisionContext(context: CraftPhotoAgentContext, ui: JsonObject?) = buildJsonObject {
        planState(context).forEach { (key, value) -> put(key, value) }
        craftDecisionUiContext(ui)?.let { put("ui", it) }
    }

    private val adjustable = setOf(
        CraftRecipeTool.PHOTO_BRIGHTNESS, CraftRecipeTool.PHOTO_CONTRAST, CraftRecipeTool.PHOTO_EXPOSURE,
        CraftRecipeTool.PHOTO_SHADOWS, CraftRecipeTool.PHOTO_HIGHLIGHTS, CraftRecipeTool.PHOTO_CLARITY,
        CraftRecipeTool.PHOTO_DEHAZE, CraftRecipeTool.PHOTO_VIGNETTE, CraftRecipeTool.PHOTO_SATURATION,
        CraftRecipeTool.PHOTO_VIBRANCE, CraftRecipeTool.PHOTO_WARMTH, CraftRecipeTool.PHOTO_BLUR,
    )

    /**
     * Rebuild one canonical adjustment at a different strength, always in the same direction.
     * The caller must create a fresh offer and render it against the unmodified document.
     */
    fun refinement(
        candidate: CraftCandidate,
        stronger: Boolean,
        ready: CraftPhotoAgentToolbox.Ready,
    ): CraftCandidate? {
        val source = candidate.edits.singleOrNull()?.takeUnless { it.shared } ?: return null
        // Capture checks the entire native parameter map, including fixed fields, and
        // converts a blur radius back to the resolution-independent tool amount.
        val step = CraftRecipeCompiler.capturePhoto(candidate.edits, ready)?.steps?.singleOrNull() ?: return null
        if (step.tool !in adjustable) return null
        val value = step.amount ?: return null
        val bounds = step.tool.amountRange ?: return null
        val tool = ready.toolbox.tools.singleOrNull { it.id == step.tool.wireId } ?: return null
        val control = tool.parameter as? CraftAgentParameter.Amount ?: return null
        val lower = maxOf(bounds.start, control.levels.minOf { it.value })
        val upper = minOf(bounds.endInclusive, control.levels.maxOf { it.value })
        if (value !in lower..upper) return null
        val factor = if (stronger) 1.25 else 0.75
        val adjusted = (value * factor).coerceIn(lower, upper)
        if (adjusted == value) return null
        val next = control.edits(adjusted).singleOrNull() ?: return null
        if (next.commandId != source.commandId || next.parameters.keys != source.parameters.keys ||
            next.parameters.keys.count { next.parameters[it] != source.parameters[it] } != 1) return null
        val id = if (stronger) "photo.refine.stronger" else "photo.refine.softer"
        return CraftCandidate(id, next.label ?: return null, listOf(next))
    }

    /** Projection for review controls. An explicit user edit still needs a current native capture. */
    fun canReviewCrop(catalog: CraftCatalog, candidate: CraftCandidate?): Boolean =
        catalog.backend == CraftBackend.PHOTO &&
            catalog.capabilities.any { it.id == CROP && it.enabled && it.journal && it.previewable } &&
            cropPlacement(candidate) != null

    fun reviewCropFrame(candidate: CraftCandidate): CraftPhotoReviewCropFrame? =
        candidate.edits.singleOrNull { it.commandId == CROP }?.let(::readCropFrame)

    /**
     * Builds the edited candidate after a person adjusts or adds the crop in review. The caller
     * holds the native session gate and has already checked that its fresh capture matches the
     * reviewed session. Candidate validation and a new preview receipt still gate Apply.
     */
    fun reviewCrop(
        requestId: String,
        offer: CraftOffer,
        current: CraftCatalog,
        nativeInspectJson: String,
        candidate: CraftCandidate?,
        frame: CraftPhotoReviewCropFrame,
    ): CraftPhotoAgentPlan = runCatching {
        val inspected = inspect(nativeInspectJson)
        val context = when (inspected) {
            is CraftPhotoAgentInspection.Ready -> inspected.context
            is CraftPhotoAgentInspection.Blocked -> error(inspected.reason)
        }
        require(current.revision == context.revision && current.contextToken == context.contextToken) {
            "The photo or active target changed; review again"
        }
        require(canReviewCrop(current, candidate)) { "Crop is unavailable for this review" }
        require(
            frame.x >= 0 && frame.y >= 0 && frame.width > 0 && frame.height > 0 &&
                frame.x.toLong() + frame.width <= context.width && frame.y.toLong() + frame.height <= context.height
        ) {
            "The crop must be inside the current canvas"
        }
        require(frame.width != context.width || frame.height != context.height) {
            "Choose a crop smaller than the current canvas"
        }
        val label = "Crop · ${frame.width} × ${frame.height}"
        val crop = CraftProposedEdit(CROP, buildJsonObject {
            put("x", frame.x)
            put("y", frame.y)
            put("width", frame.width)
            put("height", frame.height)
        }, label)
        val edits = candidate?.edits.orEmpty().toMutableList()
        val at = requireNotNull(cropPlacement(candidate))
        if (edits.getOrNull(at)?.commandId == CROP) edits[at] = crop
        else edits.add(at, crop)
        val caption = edits.joinToString(", then ") {
            it.label ?: current.capabilities.firstOrNull { capability -> capability.id == it.commandId }?.label ?: it.commandId
        }
        val description = caption.takeIf { it.isNotBlank() && it.encodeToByteArray().size <= 384 } ?: label
        val revised = offer.reviseCandidate(
            requestId, current, candidate, CraftCandidate(candidate?.id ?: REVIEW_CROP_ID, description, edits),
        )
        CraftPhotoAgentPlan.Ready(revised.offer, revised.candidates, revised.policy)
    }.getOrElse { CraftPhotoAgentPlan.Blocked(it.message ?: "Could not review the crop") }

    private fun cropPlacement(candidate: CraftCandidate?): Int? {
        val edits = candidate?.edits.orEmpty()
        val existing = edits.withIndex().filter { it.value.commandId == CROP }
        if (existing.size > 1 || existing.singleOrNull()?.let { readCropFrame(it.value) == null } == true) return null
        val orientation = edits.indexOfFirst { it.commandId.startsWith("image.imageRotation.") }
        val at = existing.singleOrNull()?.index ?: orientation.takeIf { it >= 0 } ?: edits.size
        // The rectangle refers to the untransformed canvas. Tone and filter edits preserve its bounds.
        return at.takeIf {
            edits.take(at).all { edit ->
                edit.commandId.startsWith("image.adjustments.") || edit.commandId.startsWith("filter.") ||
                    edit.commandId in autoToneCommands
            }
        }
    }

    private fun readCropFrame(edit: CraftProposedEdit): CraftPhotoReviewCropFrame? {
        if (edit.shared || edit.parameters.keys != cropKeys) return null
        fun integer(key: String) = (edit.parameters[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        val x = integer("x")?.takeIf { it >= 0 } ?: return null
        val y = integer("y")?.takeIf { it >= 0 } ?: return null
        val width = integer("width")?.takeIf { it > 0 } ?: return null
        val height = integer("height")?.takeIf { it > 0 } ?: return null
        return CraftPhotoReviewCropFrame(x, y, width, height)
    }

    /**
     * Offers the model's plan first and keeps the one-step presets for manual choice. The plan's
     * edits were looked up in [ready]'s toolbox; none of them came from model text.
     */
    fun offerPlan(
        requestId: String,
        instruction: String,
        catalog: CraftCatalog,
        ready: CraftPhotoAgentToolbox.Ready,
        plan: CraftCandidate,
        presets: List<CraftCandidate>,
        uiContext: JsonObject? = null,
    ): CraftPhotoAgentPlan {
        val context = ready.context
        if (catalog.backend != CraftBackend.PHOTO || catalog.revision != context.revision ||
            catalog.contextToken != context.contextToken)
            return CraftPhotoAgentPlan.Blocked("The photo or active target changed; request a new suggestion.")
        val policy = CraftAutomationPolicy(ready.toolbox.policy.allowedCommandIds + CraftPhotoTools.presetCommands)
        val candidates = listOf(plan) + presets.filter { it.edits.size == 1 && it.id != plan.id }.take(18)
        return runCatching<CraftPhotoAgentPlan> {
            val offer = CraftOffer.prepare(
                requestId, instruction,
                decisionContext(context, uiContext),
                catalog, policy, candidates,
            )
            CraftPhotoAgentPlan.Ready(offer, candidates, policy)
        }.getOrElse { CraftPhotoAgentPlan.Blocked(it.message ?: "Could not prepare the plan") }
    }

    /** Build only real, currently enabled commands; candidates never contain model-supplied parameters. */
    fun prepare(
        requestId: String,
        instruction: String,
        catalog: CraftCatalog,
        nativeInspectJson: String,
        uiContext: JsonObject? = null,
    ): CraftPhotoAgentPlan {
        val inspected = inspect(nativeInspectJson)
        if (inspected !is CraftPhotoAgentInspection.Ready)
            return CraftPhotoAgentPlan.Blocked((inspected as CraftPhotoAgentInspection.Blocked).reason)
        val context = inspected.context
        if (catalog.backend != CraftBackend.PHOTO || catalog.revision != context.revision ||
            catalog.contextToken != context.contextToken)
            return CraftPhotoAgentPlan.Blocked("The photo or active target changed; request a new suggestion.")
        val permitted = CraftPhotoTools.presetCommands
        val available = catalog.capabilities.filter {
            it.id in permitted && it.enabled && it.journal && it.previewable
        }.map { it.id }.toSet()
        val candidates = mutableListOf<CraftCandidate>()
        val target = context.adjustmentTarget
        val mono = CraftProposedEdit("image.adjustments.desaturate", buildJsonObject {})
        if (mono.commandId in available)
            candidates += CraftCandidate("photo.mono", "Make $target black and white", listOf(mono))
        if (CROP in available) {
            val halves = listOf(
                "left" to listOf(0, 0, context.width / 2, context.height),
                "right" to listOf(context.width / 2, 0, context.width - context.width / 2, context.height),
                "top" to listOf(0, 0, context.width, context.height / 2),
                "bottom" to listOf(0, context.height / 2, context.width, context.height - context.height / 2),
            )
            for ((side, rect) in halves) {
                if (rect[2] <= 0 || rect[3] <= 0 || (rect[2] == context.width && rect[3] == context.height)) continue
                val crop = CraftProposedEdit(CROP, buildJsonObject {
                    put("x", rect[0]); put("y", rect[1]); put("width", rect[2]); put("height", rect[3])
                })
                candidates += CraftCandidate("photo.half.$side", "Crop the photo and keep its $side half", listOf(crop))
                if (mono.commandId in available)
                    candidates += CraftCandidate("photo.mono.half.$side", "Make $target black and white, then crop the photo and keep its $side half", listOf(mono, crop))
            }
        }
        // PhotoCraft's fixed turns remap the entire canvas; 90° swaps the dimensions.
        // The combined variant desaturates the current edit target before rotating.
        for ((side, command, dimensions) in listOf(
            Triple("right", "image.imageRotation.90cw", context.height to context.width),
            Triple("left", "image.imageRotation.90ccw", context.height to context.width),
            Triple("180", "image.imageRotation.180", context.width to context.height),
        )) {
            if (command !in available) continue
            val description = when (side) {
                "right" -> "Rotate the photo 90° clockwise"
                "left" -> "Rotate the photo 90° counterclockwise"
                else -> "Rotate the photo 180°"
            }
            val outputSize = "${dimensions.first} × ${dimensions.second} px"
            val rotate = CraftProposedEdit(command, buildJsonObject {})
            candidates += CraftCandidate("photo.rotate.$side", "$description · $outputSize", listOf(rotate))
            if (mono.commandId in available) candidates += CraftCandidate(
                "photo.mono.rotate.$side", "Make $target black and white, then ${description.replaceFirstChar { it.lowercase() }} · $outputSize",
                listOf(mono, rotate),
            )
        }
        // These bounded, explicit alternatives are suggestions, not inferred parameter values.
        // Keeping all four visible lets the person choose direction and review the real preview.
        if ("image.adjustments.brightnessContrast" in available) {
            for ((id, description, brightness, contrast) in listOf(
                GradeChoice("brighter", "Increase brightness by 15", 15, 0),
                GradeChoice("darker", "Decrease brightness by 15", -15, 0),
                GradeChoice("more_contrast", "Increase contrast by 15", 0, 15),
                GradeChoice("less_contrast", "Decrease contrast by 15", 0, -15),
            )) {
                val edit = CraftProposedEdit("image.adjustments.brightnessContrast", buildJsonObject {
                    put("brightness", brightness); put("contrast", contrast); put("legacy", false)
                })
                candidates += CraftCandidate("photo.adjust.$id", description, listOf(edit))
            }
        }
        // The model must get a chance to see a requested look or combination even when
        // every crop, rotation and adjustment is available. Reserve one slot for keep_current.
        val offered = CraftPhotoTools.shortlist(catalog, context, instruction, candidates)
        if (offered.isEmpty()) return CraftPhotoAgentPlan.Blocked("No supported photo candidates are available for this selection.")
        return runCatching {
            val policy = CraftAutomationPolicy(permitted + offered.flatMap { it.edits }.map { it.commandId })
            val offer = CraftOffer.prepare(
                requestId, instruction,
                decisionContext(context, uiContext),
                catalog, policy, offered,
            )
            CraftPhotoAgentPlan.Ready(offer, offered, policy)
        }.getOrElse { CraftPhotoAgentPlan.Blocked(it.message ?: "Could not prepare the suggestion") }
    }
}

private data class GradeChoice(val id: String, val description: String, val brightness: Int, val contrast: Int)
