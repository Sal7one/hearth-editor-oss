package dev.hearth.core.automation

/** The same declared edit tools used by D3 also back the typed Workshop forms. */
object WorkshopNativeRecipes {
    fun photo(toolbox: CraftAgentToolbox, action: WorkshopAction.Photo): CraftCandidate {
        val edits = buildList {
            if (action.monochrome) addAll(toolbox.tool("black_white").edits)
            if (action.crop != WorkshopCrop.KEEP) {
                val crop = toolbox.tool("crop").parameter as? CraftAgentParameter.Choice
                val option =
                    crop?.options?.singleOrNull { it.id == action.crop.wireId }
                        ?: error("This crop shape is unavailable for the current photo.")
                addAll(option.edits)
            }
        }
        check(edits.isNotEmpty()) { "Choose a change for this photo." }
        return CraftCandidate(
            "photo.workshop.recipe",
            edits.joinToString(", then ") { it.label ?: "Photo edit" },
            edits,
        )
    }

    fun timeline(
        toolbox: CraftAgentToolbox,
        timeline: CraftTimeline,
        action: WorkshopAction.Timeline,
    ): CraftAgentStep {
        val first = timeline.clips.first().start.toDouble() / TICKS_PER_SECOND
        val end = timeline.end.toDouble() / TICKS_PER_SECOND
        check(
            WorkshopCards.validRange(action.from, action.to) &&
                action.from >= first &&
                action.to <= end
        ) {
            "Choose a range within the current sequence."
        }
        check(action.look.acceptsIntensity(action.intensity)) { "Choose a valid look intensity." }
        val range = CraftAgentSpan(action.from - first, action.to - first, null, false)
        val film = action.look.film
        val toolId = if (film == null) action.look.wireId else "film_look"
        val tool = toolbox.tool(toolId).ranged?.invoke(range)
            ?: error("Choose an editable range with at least four frames.")
        val step = if (film != null) {
            CraftVideoTools.filmLookRangeStep(tool, film, action.intensity)
                ?: error("This film look is unavailable for the current range.")
        } else {
            val edit = tool.edits.singleOrNull()
                ?: error("This look is unavailable for the current range.")
            CraftAgentStep(tool.id, edit.label ?: tool.description, 1.0, true, listOf(edit))
        }
        check(CraftVideoTools.reviewRange(step, timeline) != null) {
            "Keep this range inside one editable picture clip."
        }
        return step
    }

    private fun CraftAgentToolbox.tool(id: String): CraftAgentTool =
        tools.singleOrNull { it.id == id }
            ?: error("This edit is unavailable for the current project.")

    private const val TICKS_PER_SECOND = 254_016_000_000L
}
