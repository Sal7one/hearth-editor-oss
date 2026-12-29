package dev.hearth.core.automation

import kotlin.math.roundToLong
import kotlinx.serialization.json.*

/** The FilmCraft draft adapter creates and styles the returned graphic in one native undo group. */
object CraftStyledTitles {
    private const val TOOL = "styled_title"
    private const val COMMAND = "hearth.video.styledTitle"
    private const val SECOND = 254_016_000_000L
    private const val TICK_LIMIT = Long.MAX_VALUE / 4

    private enum class Placement { TOP, MIDDLE, BOTTOM }
    private data class Style(
        val id: String,
        val name: String,
        val description: String,
        val placement: Placement,
        val weight: String,
        val fill: String,
        val background: Boolean,
        val sizeDivisor: Int,
        val heightDivisor: Int,
    )

    private val styles = listOf(
        Style("lower_third", "Lower third", "A white speaker name or lower third with a background at the bottom",
            Placement.BOTTOM, "SemiBold", "#FFFFFF", true, 14, 5),
        Style("subtitle", "Subtitle", "Small white subtitle or caption on a background at the bottom",
            Placement.BOTTOM, "Medium", "#FFFFFF", true, 19, 6),
        Style("label", "Amber label", "A compact gold label or location tag at the top",
            Placement.TOP, "Bold", "#FFC44D", true, 16, 6),
        Style("quote", "Blue quote", "An italic blue quotation in the middle",
            Placement.MIDDLE, "Italic", "#55A9FF", false, 15, 3),
        Style("headline", "Gold headline", "A large bold golden headline in the middle",
            Placement.MIDDLE, "Bold", "#FFC44D", false, 9, 3),
        Style("alert", "Red alert", "A bold red warning or announcement with a background at the top",
            Placement.TOP, "Bold", "#FF5050", true, 11, 4),
        Style("credit", "Black credit", "Subtle black end credits over a bright picture near the bottom",
            Placement.BOTTOM, "Regular", "#000000", false, 16, 5),
        Style("chapter", "Chapter title", "A large white chapter title on a background in the middle",
            Placement.MIDDLE, "Bold", "#FFFFFF", true, 10, 3),
    )

    internal fun tool(
        available: Set<String>,
        timeline: CraftTimeline,
        window: (CraftAgentSpan) -> Pair<Long, Long>?,
    ): CraftAgentTool? {
        // Same capability gate as the manual title inspector. The synthetic draft is never public execute.
        if ("graphics.newText" !in available || timeline.videoTracks !in 1..100 ||
            timeline.width !in 64..32768 || timeline.height !in 64..32768 ||
            !timeline.exactFrameGrid || timeline.ticksPerFrame !in 1..SECOND) return null
        val target = if (timeline.selectedClipId == null) timeline.clips.firstOrNull()
            else timeline.clips.singleOrNull { it.id == timeline.selectedClipId }
        if (target == null || target.start !in 0 until TICK_LIMIT || target.duration !in 1..(TICK_LIMIT - target.start))
            return null
        val frame = timeline.ticksPerFrame
        val count = minOf(target.duration / frame, (3.0 * SECOND / frame).roundToLong(), 300L)
        if (count < 1) return null

        fun bound(start: Long, end: Long, ranged: ((CraftAgentSpan) -> CraftAgentTool?)? = null): CraftAgentTool? {
            if (start !in 0 until TICK_LIMIT || end !in (start + 1)..TICK_LIMIT ||
                start % frame != 0L || end % frame != 0L || (end - start) / frame !in 1..300) return null
            if (timeline.clips.none { it.start <= start && start - it.start < it.duration } || end > timeline.end) return null
            val seconds = (end - start).toDouble() / SECOND
            if (seconds !in 0.01..300.0) return null
            val options = styles.map { style ->
                val height = timeline.height / style.heightDivisor
                val width = if (style.id == "label") timeline.width * 3 / 5 else timeline.width * 7 / 8
                val y = when (style.placement) {
                    Placement.TOP -> timeline.height / 12
                    Placement.MIDDLE -> (timeline.height - height) / 2
                    Placement.BOTTOM -> timeline.height - height - timeline.height / 12
                }
                val params = buildJsonObject {
                    putJsonObject("create") {
                        put("text", CraftAgentToolbox.TEXT)
                        put("newClip", true)
                        put("time", start)
                        put("seconds", seconds)
                        put("track", timeline.videoTracks)
                        put("size", (minOf(timeline.width, timeline.height) / style.sizeDivisor).coerceIn(8, 256))
                        put("font", "Inter")
                        put("fontStyle", style.weight)
                        putJsonArray("position") { add(timeline.width / 16); add(y) }
                        putJsonArray("box") { add(width); add(height) }
                    }
                    put("fill", style.fill)
                    put("background", style.background)
                }
                val label = "${style.name} “${CraftAgentToolbox.TEXT}”"
                CraftAgentOption(style.id, style.description, listOf(CraftProposedEdit(COMMAND, params, label)))
            }
            return CraftAgentTool(
                TOOL, "video",
                "Add styled title text, a lower third, subtitle, caption, label, quote, headline or credits",
                setOf(COMMAND), CraftAgentParameter.Choice("Which title style?", options),
                family = "title", standalone = true, span = "also", ranged = ranged, text = true,
            )
        }
        return bound(target.start, target.start + count * frame) { span ->
            window(span)?.let { (from, to) -> bound(from, to) }
        }
    }

    internal fun validate(steps: List<CraftAgentStep>) {
        if (steps.none { step -> step.toolId == TOOL || step.edits.any { it.commandId == COMMAND } }) return
        val step = steps.singleOrNull()
        require(step?.toolId == TOOL && step.edits.singleOrNull()?.commandId == COMMAND) {
            "Preview styled titles separately from other edits."
        }
    }

    /** A title can lie far from the current playhead. Sample a frame inside the graphic. */
    fun previewTick(steps: List<CraftAgentStep>, timeline: CraftTimeline): Long? {
        val edit = steps.singleOrNull()?.edits?.singleOrNull() ?: return null
        val create = when (edit.commandId) {
            COMMAND -> edit.parameters["create"] as? JsonObject ?: return null
            "graphics.newText" -> edit.parameters
            else -> return null
        }
        val frame = timeline.ticksPerFrame.takeIf { it > 0 } ?: return null
        val start = (create["time"] as? JsonPrimitive)?.longOrNull?.takeIf { it in 0 until TICK_LIMIT } ?: return null
        val seconds = (create["seconds"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.01..300.0 } ?: return null
        val frames = (seconds * SECOND / frame).roundToLong().takeIf { it > 0 } ?: return null
        return (start + (frames - 1) / 2 * frame).takeIf { it < timeline.end }
    }
}
