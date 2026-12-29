package dev.hearth.core.automation

import dev.hearth.core.model.*
import kotlin.math.max
import kotlinx.serialization.json.*

/** Resolve a portable recipe against the live catalog, before taking a normal preview receipt. */
object CraftRecipeCompiler {
    fun photo(recipe: CraftEditRecipe, toolbox: CraftAgentToolbox, title: String): CraftCandidate {
        check(recipe.kind == MediaProjectKind.PHOTO)
        val edits = recipe.steps.flatMap { step -> photoEdits(step, toolbox) }
        check(edits.isNotEmpty()) { "This photo already matches the recipe." }
        return CraftCandidate("photo.workshop.workflow", title.take(90), edits)
    }

    private fun photoEdits(
        step: CraftRecipeStep,
        toolbox: CraftAgentToolbox,
    ): List<CraftProposedEdit> {
        val tool = toolbox.tool(step.tool)
        val edits = resolve(step, tool)
        // Crop and format presets can already match the current canvas.
        if (step.tool != CraftRecipeTool.PHOTO_CROP && step.tool != CraftRecipeTool.PHOTO_FORMAT)
            check(edits.isNotEmpty()) { "Enter a stronger ${step.tool.wireId} change." }
        return edits
    }

    fun timeline(
        recipe: CraftEditRecipe,
        toolbox: CraftAgentToolbox,
        timeline: CraftTimeline,
        selectedClip: Long?,
    ): List<CraftAgentStep> {
        check(recipe.kind == MediaProjectKind.VIDEO)
        val clip =
            if (selectedClip != null) timeline.clips.singleOrNull { it.id == selectedClip }
            else timeline.clips.singleOrNull()
        checkNotNull(clip) { "Select one editable picture clip in Cut first." }
        val steps =
            recipe.steps.map { step ->
                val range = requireNotNull(step.range)
                val end = range.to ?: clip.duration
                check(range.from < end && end <= clip.duration) {
                    "The saved range exceeds this clip. Adjust the seconds."
                }
                if (
                    step.tool == CraftRecipeTool.VIDEO_VOLUME ||
                        step.tool == CraftRecipeTool.VIDEO_MUTE
                )
                    check(clip.sound != null) { "This recipe needs a clip with linked audio." }
                val fromTick = clip.start + range.from
                val toTick = clip.start + end
                val target =
                    toolbox
                        .tool(step.tool)
                        .ranged
                        ?.invoke(CraftAgentSpan(0.0, null, null, false, fromTick to toTick))
                        ?: error("Choose an available effect and a range of at least four frames.")
                val prepared =
                    if (step.tool == CraftRecipeTool.VIDEO_FILM_LOOK) {
                        val look = CraftFilmLook.entries.single { it.wireId == step.option }
                        checkNotNull(CraftVideoTools.filmLookRangeStep(target, look, requireNotNull(step.amount).toInt())) {
                            "This film look is unavailable for this clip."
                        }
                    } else {
                        val edits = resolve(step, target)
                        val edit = edits.singleOrNull() ?: error("This step has no visible change.")
                        CraftAgentStep(target.id, edit.label ?: target.description, 1.0, true, edits)
                    }
                if (prepared.edits.single().commandId == "hearth.range.effect") {
                    check(CraftVideoTools.reviewRange(prepared, timeline)?.clipId == clip.id) {
                        "Keep the effect inside the selected clip."
                    }
                }
                prepared
            }
        check(CraftVideoTools.commands(steps, timeline).isNotEmpty()) {
            "These steps could not be combined on this clip."
        }
        return steps
    }

    /**
     * Offer reuse only when every enabled operation can make the same native command on this
     * canvas.
     */
    fun capturePhoto(
        edits: List<CraftProposedEdit>,
        capture: CraftPhotoAgentToolbox.Ready,
        requested: CraftEditRecipe? = null,
    ): CraftEditRecipe? =
        runCatching {
                val toolbox = capture.toolbox
                if (requested != null) {
                    val rebuilt =
                        runCatching {
                                requested.steps
                                    .map { step -> step to photoEdits(step, toolbox) }
                                    .filter { (_, commands) -> commands.isNotEmpty() }
                            }
                            .getOrNull()
                    if (
                        !rebuilt.isNullOrEmpty() &&
                            rebuilt.flatMap { (_, commands) ->
                                commands.map { it.commandId to it.parameters }
                            } == edits.map { it.commandId to it.parameters }
                    )
                        return CraftEditRecipe(rebuilt.map { (step, _) -> step })
                }
                val entries = CraftRecipeTool.entries.filter { it.kind == MediaProjectKind.PHOTO }
                val steps = edits.map { edit ->
                    entries.firstNotNullOfOrNull { key ->
                        val tool =
                            toolbox.tools.firstOrNull {
                                it.id == key.wireId && edit.commandId in it.commandIds
                            } ?: return@firstNotNullOfOrNull null
                        val candidates =
                            when (tool.parameter) {
                                is CraftAgentParameter.Choice ->
                                    key.options.map { CraftRecipeStep(key, option = it) }
                                is CraftAgentParameter.Amount -> {
                                    val field = when (key) {
                                        CraftRecipeTool.PHOTO_BLUR -> "radius"
                                        CraftRecipeTool.PHOTO_SHADOWS -> "shadowAmount"
                                        CraftRecipeTool.PHOTO_HIGHLIGHTS -> "highlightAmount"
                                        CraftRecipeTool.PHOTO_VIGNETTE -> "vignetteAmount"
                                        CraftRecipeTool.PHOTO_SHARPEN, CraftRecipeTool.PHOTO_GRAIN -> "amount"
                                        CraftRecipeTool.PHOTO_DENOISE -> "strength"
                                        CraftRecipeTool.PHOTO_WARMTH -> "density"
                                        else -> key.wireId
                                    }
                                    val recorded =
                                        edit.parameters.number(field)
                                            ?: return@firstNotNullOfOrNull null
                                    val amount = when (key) {
                                        CraftRecipeTool.PHOTO_BLUR ->
                                            recorded * 1000.0 /
                                                max(capture.context.width, capture.context.height)
                                        CraftRecipeTool.PHOTO_WARMTH ->
                                            if (edit.parameters["filter"]?.jsonPrimitive?.contentOrNull == "cooling80") -recorded
                                            else recorded
                                        else -> recorded
                                    }
                                    listOfNotNull(
                                        runCatching {
                                                CraftRecipeStep(
                                                    key,
                                                    amount =
                                                        amount.coerceIn(
                                                            requireNotNull(key.amountRange)
                                                        ),
                                                )
                                            }
                                            .getOrNull()
                                    )
                                }
                                null ->
                                    if (key.options.isEmpty() && key.amountRange == null)
                                        listOf(CraftRecipeStep(key))
                                    else emptyList()
                            }
                        candidates.firstOrNull { input ->
                            val resolved = resolve(input, tool).singleOrNull()
                            resolved?.commandId == edit.commandId &&
                                resolved.parameters == edit.parameters
                        }
                    } ?: return null
                }
                CraftEditRecipe(steps)
            }
            .getOrNull()

    /** Convert reviewed time ranges to clip-relative ticks. Other video plans remain in history. */
    fun captureTimeline(steps: List<CraftAgentStep>, timeline: CraftTimeline): CraftEditRecipe? =
        runCatching {
                val recipe = steps.map { step ->
                    val range = CraftVideoTools.reviewRange(step, timeline, steps) ?: return null
                    val tool =
                        CraftRecipeTool.entries.firstOrNull {
                            it.kind == MediaProjectKind.VIDEO && it.wireId == step.toolId
                        } ?: return null
                    val film = tool == CraftRecipeTool.VIDEO_FILM_LOOK
                    val rawValue = range.source.parameters.number(if (film) "intensity" else "value")
                    val amount = when {
                        tool.amountRange == null -> null
                        tool == CraftRecipeTool.VIDEO_SATURATION && rawValue != null -> rawValue - 100.0
                        else -> rawValue
                    }
                    CraftRecipeStep(
                        tool,
                        amount,
                        option = if (film) range.source.parameters["look"]?.jsonPrimitive?.contentOrNull else null,
                        range =
                            CraftRecipeRange(
                                range.fromTicks - range.clipStartTicks,
                                (range.toExclusiveTicks - range.clipStartTicks).takeUnless {
                                    range.toExclusiveTicks == range.clipEndExclusiveTicks
                                },
                            ),
                    )
                }
                if (
                    steps
                        .map { CraftVideoTools.reviewRange(it, timeline, steps)?.clipId }
                        .distinct()
                        .size != 1
                )
                    return null
                CraftEditRecipe(recipe)
            }
            .getOrNull()

    private fun resolve(step: CraftRecipeStep, tool: CraftAgentTool): List<CraftProposedEdit> {
        val edits =
            when (val parameter = tool.parameter) {
                is CraftAgentParameter.Choice ->
                    parameter.options.singleOrNull { it.id == step.option }?.edits
                        ?: error("This option is unavailable for the current project.")
                is CraftAgentParameter.Amount -> parameter.edits(requireNotNull(step.amount))
                null -> {
                    check(step.option == null && step.amount == null) {
                        "This option is unavailable for the current project."
                    }
                    tool.edits
                }
            }
        val title = step.text ?: return edits
        val hasArabic = title.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }
        return edits.map { edit ->
            check(edit.parameters["text"] == JsonPrimitive(CraftAgentToolbox.TEXT))
            val extra = buildMap<String, JsonElement> {
                put("text", JsonPrimitive(title))
                if (edit.commandId == "type.create" && hasArabic) put("direction", JsonPrimitive("rtl"))
            }
            edit.copy(
                parameters = JsonObject(edit.parameters + extra),
                label = edit.label?.replace(CraftAgentToolbox.TEXT, title),
            )
        }
    }

    private fun CraftAgentToolbox.tool(tool: CraftRecipeTool) =
        tools.singleOrNull { it.id == tool.wireId }
            ?: error("The ${tool.wireId} tool is unavailable for this project.")

    private fun JsonObject.number(key: String) =
        (get(key) as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.doubleOrNull
            ?.takeIf { it.isFinite() }
}
