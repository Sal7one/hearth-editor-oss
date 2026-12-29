package dev.hearth.core.automation

import kotlin.math.roundToLong
import kotlinx.serialization.json.*

/** Intersected lane and source bounds from the same inspection used by Speed/Duration. */
internal class CraftTimelinePlacement(val lane: String, val earliestStart: Long, val movieDuration: Long)

/** Explicit, standalone choices shared by D3 planning, local ranking and the Workshop tool adapter. */
object CraftTimelineChoices {
    private const val SPLIT = "split_clip"
    private const val SLIP = "slip_source"
    private const val MOVE = "move_clip"
    private const val RAZOR = "timeline.razor"
    private const val SOURCE = "timeline.slip"
    private const val POSITION = "timeline.move"
    internal val toolIds = listOf(SPLIT, SLIP, MOVE)

    internal fun tools(available: Set<String>, timeline: CraftTimeline): List<CraftAgentTool> {
        val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return emptyList()
        val source = clip.speedSource ?: return emptyList()
        val place = source.placement ?: return emptyList()
        val frame = timeline.ticksPerFrame
        if (timeline.soundOnlySelection || timeline.audio?.direct == true || !timeline.exactFrameGrid ||
            frame <= 0 || timeline.framesPerSecond !in 1.0..240.0 || clip.start % frame != 0L ||
            clip.duration % frame != 0L || source.sourceIn % frame != 0L || clip.speed != 1.0 ||
            clip.reverse || !clip.reviewCutsSafe || clip.sound != source.audio
        ) return emptyList()
        val length = clip.duration / frame
        val head = timeline.playhead
        val inClip = head in clip.start until clip.start + clip.duration
        val linked = if (source.audio == null) "" else " · with linked audio"
        val result = mutableListOf<CraftAgentTool>()

        fun addTool(id: String, command: String, description: String, question: String, options: List<CraftAgentOption>) {
            if (options.isEmpty()) return
            // D3 requires at least two choices per question. A single safe alternative is a fixed edit.
            val only = options.singleOrNull()
            result += CraftAgentTool(id, "video", only?.description ?: description, setOf(command),
                parameter = if (only == null) CraftAgentParameter.Choice(question, options) else null,
                edits = only?.edits.orEmpty(), family = "timeline", standalone = true, span = "never")
        }

        fun option(id: String, label: String, command: String, params: JsonObject): CraftAgentOption {
            val title = label + linked
            return CraftAgentOption(id, title, listOf(CraftProposedEdit(command, params, title)))
        }

        if (RAZOR in available && length >= 4) {
            val cuts = mutableMapOf<Long, CraftAgentOption>()
            fun cut(id: String, label: String, offset: Long) {
                if (offset !in 2L..(length - 2) || offset in cuts) return
                cuts[offset] = option(id, "Split $label · $offset frames from start", RAZOR, buildJsonObject {
                    put("clip", clip.id)
                    put("time", clip.start + offset * frame)
                })
            }
            if (inClip && head % frame == 0L) cut("playhead", "at playhead", (head - clip.start) / frame)
            cut("middle", "in half", length / 2)
            cut("third", "at one third", (length + 1) / 3)
            cut("two_thirds", "at two thirds", (length * 2 + 1) / 3)
            addTool(SPLIT, RAZOR, "Split the selected movie into two clips without removing footage",
                "Where should the clip be split?", cuts.values.toList())
        }
        if (!inClip) return result

        // The largest menu has four cuts, six slips and eight moves, plus Keep current.
        val second = timeline.framesPerSecond.roundToLong()
        fun offsets(before: Long, after: Long, snap: Boolean, build: (String, String, Long) -> CraftAgentOption) =
            buildList {
                for ((direction, space) in listOf("earlier" to before, "later" to after)) {
                    val limit = space / frame
                    val steps = mutableSetOf(1L, 5L, second)
                    if (snap && space % frame == 0L && limit in 1L..300L) steps.add(limit)
                    for (count in steps) {
                        if (count !in 1L..limit) continue
                        val shift = if (direction == "earlier") -count else count
                        val duration = if (count == 1L) "1 frame" else "$count frames"
                        val seconds = if (count * frame == 254_016_000_000L) " (1 second)" else ""
                        val snapLabel = if (snap && count * frame == space) " · close gap" else ""
                        add(build("${direction}_${count}f", "$duration$seconds $direction$snapLabel", shift))
                    }
                }
            }

        if (SOURCE in available) {
            val remaining = place.movieDuration - source.sourceIn - clip.duration
            val slips = offsets(source.sourceIn, remaining, false) { id, label, shift ->
                option(id, "Slip source $label", SOURCE, buildJsonObject {
                    put("clip", clip.id)
                    put("deltaFrames", shift)
                })
            }
            addTool(SLIP, SOURCE, "Slip the source footage in place, keeping clip position and duration",
                "Which earlier or later source frames should be used?", slips)
        }
        if (POSITION in available) {
            val moves = offsets(clip.start - place.earliestStart, source.room - clip.duration, true) { id, label, shift ->
                option(id, "Move clip $label", POSITION, buildJsonObject {
                    putJsonArray("moves") {
                        addJsonObject {
                            put("clip", clip.id)
                            put("track", place.lane)
                            put("time", clip.start + shift * frame)
                        }
                    }
                    put("insert", false)
                    put("linked", source.audio != null)
                    put("copy", false)
                })
            }
            addTool(MOVE, POSITION, "Move the selected clip earlier or later into free timeline space",
                "How far should the clip move?", moves)
        }
        return result
    }

    /** Rebuild the exact allowed command. No timeline arguments are ever supplied by a model. */
    internal fun validate(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        if (steps.none { it.toolId in toolIds }) return
        val step = requireNotNull(steps.singleOrNull()) { "Review timeline positions and cuts separately." }
        val tool = tools(setOf(RAZOR, SOURCE, POSITION), timeline).singleOrNull { it.id == step.toolId }
        val options = (tool?.parameter as? CraftAgentParameter.Choice)?.options
        require(step.edits.size == 1 && (tool?.edits == step.edits || options?.any { it.edits == step.edits } == true)) {
            "The available timeline edits changed. Select the clip again."
        }
    }

    /** Show the cut frame, slipped source at the playhead or the same relative frame at its new position. */
    fun reviewTick(steps: List<CraftAgentStep>, timeline: CraftTimeline): Long? {
        val step = steps.singleOrNull()?.takeIf { it.toolId in toolIds } ?: return null
        val params = step.edits.singleOrNull()?.parameters ?: return null
        return when (step.toolId) {
            SPLIT -> (params["time"] as? JsonPrimitive)?.longOrNull
            SLIP -> timeline.playhead
            MOVE -> {
                val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return null
                val move = (params["moves"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
                val at = (move["time"] as? JsonPrimitive)?.longOrNull ?: return null
                at + (timeline.playhead - clip.start)
            }
            else -> null
        }
    }
}
