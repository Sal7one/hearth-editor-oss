package dev.hearth.core.automation

import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** Track facts the placement of a native transition depends on, including disabled neighbors. */
class CraftTransitionTrack internal constructor(
    internal val occupied: List<LongRange>,
    internal val blockedEdges: Set<Long>,
    internal val partners: Map<Long, AudioEdges>,
) {
    internal data class AudioEdges(val id: Long, val incoming: Boolean, val outgoing: Boolean)

    companion object {
        internal val empty = CraftTransitionTrack(emptyList(), emptySet(), emptyMap())
    }
}

/** Offer only explicit clip + edge commands. FilmCraft still checks handles and renders the result. */
object CraftVideoTransitions {
    private const val VIDEO = "sequence.applyVideoTransition"
    private const val AUDIO = "sequence.applyAudioTransition"
    private const val LIMIT = Long.MAX_VALUE / 4
    private const val MAX_TARGETS = 6
    private const val MAX_COMMANDS = 128

    private data class Style(
        val id: String,
        val name: String,
        val color: String? = null,
        val effect: String = if (color == null) id else "dip_to_color",
        val direction: Int? = null,
        val angle: Int? = null,
        val reverse: Boolean = false,
    )

    private val standard = listOf(
        Style("cross_dissolve", "Cross dissolve"),
        Style("film_dissolve", "Film dissolve"),
        Style("dip_to_black", "Dip to black"),
        Style("dip_to_white", "Dip to white"),
        Style("dip_red", "Dip to red", "#D93333"),
        Style("dip_amber", "Dip to amber", "#FFB02E"),
        Style("dip_blue", "Dip to blue", "#3A86FF"),
        Style("dip_purple", "Dip to purple", "#A855F7"),
        Style("linear_wipe", "Linear wipe"),
        Style("soft_wipe", "Soft wipe"),
        Style("clock_wipe", "Clock wipe"),
        Style("radial_wipe", "Radial wipe"),
        Style("iris_round", "Round iris"),
        Style("iris_box", "Box iris"),
        Style("iris_diamond", "Diamond iris"),
        Style("push", "Push"),
        Style("slide", "Slide"),
    )

    // A separate group keeps each frame-ranking request within 19 alternatives plus Keep.
    // D3 and the Workshop menu still resolve every option through a single transition tool.
    private val directional = buildList {
        for (effect in listOf("push", "slide")) {
            val title = if (effect == "push") "Push" else "Slide"
            listOf("top", "right", "bottom", "left").forEachIndexed { index, side ->
                add(Style("${effect}_from_$side", "$title from $side", effect = effect, direction = index))
            }
        }
        for (style in standard.filter { it.id in setOf("linear_wipe", "soft_wipe") }) {
            add(Style("${style.id}_plus45", "${style.name} diagonal +45°", effect = style.id, angle = 45))
            add(Style("${style.id}_minus45", "${style.name} diagonal −45°", effect = style.id, angle = -45))
        }
        for (style in standard.filter { it.id.endsWith("_wipe") || it.id.startsWith("iris_") }) {
            add(Style("reverse_${style.id}", "Reverse ${style.name.lowercase()}", effect = style.id, reverse = true))
        }
    }
    private val styles = standard + directional
    internal fun isDirectional(option: String) = directional.any { it.id == option }

    private fun JsonObject.number(key: String) =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

    private fun JsonObject.span(): LongRange? {
        val start = number("start")?.takeIf { it >= 0L } ?: return null
        val duration = number("duration")?.takeIf { it > 0L && start <= LIMIT - it } ?: return null
        return start until start + duration
    }

    private data class Item(val id: Long, val span: LongRange, val link: Long?, val enabled: Boolean)

    private fun items(track: JsonObject): List<Item>? {
        val rows = track["items"] as? JsonArray ?: return null
        val ids = mutableSetOf<Long>()
        var next = 0L
        return rows.map { raw ->
            val item = raw as? JsonObject ?: return null
            val id = item.number("clip")?.takeIf { it > 0 && ids.add(it) } ?: return null
            val span = item.span()?.takeIf { it.first >= next } ?: return null
            next = span.last + 1
            Item(id, span, item.number("link"), item["enabled"] == JsonPrimitive(true))
        }
    }

    // Include muted and locked siblings in the link count to avoid addressing just one
    // member of a multichannel group. Picture fades may still be offered on their own.
    private fun partners(
        video: List<Item>, audio: List<JsonObject>,
    ): Map<Long, CraftTransitionTrack.AudioEdges> {
        val linked = video.filter { it.link != null }.groupBy { it.link }
        if (linked.isEmpty()) return emptyMap()
        val result = mutableMapOf<Long, CraftTransitionTrack.AudioEdges>()
        val seen = mutableSetOf<Long>()
        for (lane in audio) {
            val rows = items(lane) ?: return emptyMap()
            val usable = lane["locked"] == JsonPrimitive(false) && lane["enabled"] == JsonPrimitive(true) &&
                lane["muted"] == JsonPrimitive(false) && (lane["transitions"] as? JsonArray)?.isEmpty() == true
            for ((i, item) in rows.withIndex()) {
                val link = item.link ?: continue
                val picture = linked[link]?.singleOrNull() ?: continue
                if (!seen.add(link)) {
                    result.remove(picture.id)
                    continue
                }
                if (!usable || !item.enabled || item.span != picture.span) continue
                result[picture.id] = CraftTransitionTrack.AudioEdges(
                    item.id, rows.getOrNull(i - 1)?.span?.last != item.span.first - 1,
                    rows.getOrNull(i + 1)?.span?.first != item.span.last + 1,
                )
            }
        }
        return result
    }

    internal fun inspect(track: JsonObject, audio: List<JsonObject>): CraftTransitionTrack? {
        if (track["locked"] != JsonPrimitive(false) || track["enabled"] != JsonPrimitive(true)) return null
        val video = items(track) ?: return null
        val transitions = track["transitions"] as? JsonArray ?: return null
        val occupied = transitions.map { (it as? JsonObject)?.span() ?: return null }
        val disabled = video.filterNot { it.enabled }.flatMap { listOf(it.span.first, it.span.last + 1) }.toSet()
        return CraftTransitionTrack(occupied, disabled, partners(video, audio))
    }

    internal fun tools(available: Set<String>, timeline: CraftTimeline): List<CraftAgentTool> {
        if (VIDEO !in available || !timeline.exactFrameGrid || timeline.framesPerSecond !in 1.0..240.0) return emptyList()
        val track = timeline.transitionTrack ?: return emptyList()
        val frame = timeline.ticksPerFrame
        val clips = timeline.clips
        if (clips.isEmpty() || clips.any {
                it.id <= 0 || it.start < 0 || it.duration <= 0 || it.start > LIMIT - it.duration ||
                    it.start % frame != 0L || it.duration % frame != 0L
            } || clips.map { it.id }.distinct().size != clips.size ||
            clips.zipWithNext().any { (left, right) -> left.start + left.duration > right.start }
        ) return emptyList()
        return listOfNotNull(
            cuts(timeline, track),
            fade(timeline, track, incoming = true, sound = AUDIO in available),
            fade(timeline, track, incoming = false, sound = AUDIO in available),
        )
    }

    private data class Cut(val index: Int, val right: Long, val frames: Int, val description: String)

    private fun cuts(timeline: CraftTimeline, track: CraftTransitionTrack): CraftAgentTool? {
        val frame = timeline.ticksPerFrame
        val clips = timeline.clips
        val selected = clips.indexOfFirst { it.id == timeline.selectedClipId }
        val edges = (1 until clips.size).filter { i -> clips[i - 1].start + clips[i - 1].duration == clips[i].start }
        val valid = edges.mapNotNull { i ->
            val left = clips[i - 1]
            val right = clips[i]
            val cut = right.start
            if (cut in track.blockedEdges) return@mapNotNull null
            // Reserve half of each clip for its opposite edge. Centered odd lengths snap down.
            val frames = minOf((timeline.framesPerSecond * 0.75).roundToInt().coerceIn(2, 120).toLong(),
                left.duration / frame / 2 * 2, right.duration / frame / 2 * 2 + 1).toInt()
            if (frames < 2) return@mapNotNull null
            val start = cut - (frames + 1) / 2 * frame
            if (track.occupied.any { it.first < start + frames * frame && it.last >= start }) return@mapNotNull null
            val hint = when (i) {
                selected -> ", before the selected clip"
                selected + 1 -> ", after the selected clip"
                else -> ""
            }
            Cut(i, right.id, frames, "between clips $i and ${i + 1}$hint")
        }
        if (valid.isEmpty()) return null
        val description = "Join clips at a cut with a dissolve, dip to color, wipe, iris, push or slide. Choose the incoming side, diagonal or reverse when requested."
        fun bind(chosen: List<Cut>): CraftAgentTool {
            val location = if (chosen.size == 1) chosen.single().description else "all ${chosen.size} cuts"
            val length = chosen.map { it.frames }.distinct().singleOrNull()?.let { "$it frames" } ?: "length fitted to each cut"
            val options = styles.map { style ->
                CraftAgentOption(style.id, style.name, chosen.map { cut ->
                    CraftProposedEdit(VIDEO, buildJsonObject {
                        put("clip", cut.right)
                        put("edge", "in")
                        put("frames", cut.frames)
                        put("effect", style.effect)
                        if (style.reverse) put("reverse", true)
                        style.color?.let { hex -> putJsonObject("params") { put("color", hex) } }
                        style.direction?.let { side -> putJsonObject("params") { put("direction", side) } }
                        style.angle?.let { angle ->
                            putJsonObject("params") {
                                put("angle", angle)
                                put("feather", if (style.effect == "soft_wipe") 300 else 0)
                            }
                        }
                    }, "${style.name} · $location · $length")
                })
            }
            return CraftAgentTool("transition", "video", description, setOf(VIDEO),
                CraftAgentParameter.Choice("Which transition?", options))
        }
        val nearest = valid.sortedBy { when (it.index) { selected -> 0; selected + 1 -> 1; else -> 2 } }
        val targets = buildList {
            for (cut in nearest.take(MAX_TARGETS)) {
                add(CraftAgentTarget("cut${cut.index}", cut.description, bind(listOf(cut))))
            }
            if (valid.size in 2..MAX_COMMANDS && valid.size == edges.size)
                add(CraftAgentTarget("all", "every cut between adjacent clips", bind(valid)))
        }
        return CraftAgentTool("transition", "video", description, setOf(VIDEO), targets.first().tool.parameter,
            targetQuestion = "Which cut between clips does the request name?", targets = targets)
    }

    private fun fade(
        timeline: CraftTimeline, track: CraftTransitionTrack, incoming: Boolean, sound: Boolean,
    ): CraftAgentTool? {
        val clips = timeline.clips
        val frame = timeline.ticksPerFrame
        val edge = if (incoming) "in" else "out"
        val id = "fade_$edge"
        val title = "Fade $edge"
        val description = if (incoming) "Fade in the picture at an exposed start" else "Fade out the picture at an exposed end"
        fun bind(i: Int): CraftAgentTarget? {
            val clip = clips[i]
            val at = if (incoming) clip.start else clip.start + clip.duration
            if (at in track.blockedEdges) return null
            if (incoming && i > 0 && clips[i - 1].start + clips[i - 1].duration == at) return null
            if (!incoming && clips.getOrNull(i + 1)?.start == at) return null
            val gap = track.occupied.minOfOrNull { span ->
                when {
                    incoming && span.last >= at -> span.first - at
                    !incoming && span.first < at -> at - (span.last + 1)
                    else -> Long.MAX_VALUE
                }
            } ?: Long.MAX_VALUE
            val max = minOf(120L, clip.duration / frame / 2, gap / frame).toInt()
            if (max < 2) return null
            val partner = track.partners[clip.id]?.takeIf {
                sound && clip.sound == it.id && if (incoming) it.incoming else it.outgoing
            }
            val commands = if (partner == null) setOf(VIDEO) else setOf(VIDEO, AUDIO)
            val location = when {
                incoming && i == 0 -> "opening"
                !incoming && i == clips.lastIndex -> "ending"
                else -> "clip ${i + 1}"
            }
            val parameter = CraftAgentParameter.Amount(
                "How long should the fade last?",
                listOf(CraftAgentLevel("quick, a quarter second", 0.25), CraftAgentLevel("half a second", 0.5),
                    CraftAgentLevel("one second", 1.0), CraftAgentLevel("slow, two seconds", 2.0)),
                unit = "seconds",
            ) { seconds ->
                if (!seconds.isFinite() || seconds <= 0) return@Amount emptyList()
                val frames = (seconds * timeline.framesPerSecond).roundToInt().coerceIn(2, max)
                val label = "$title · $location · $frames frames" + if (partner != null) " · linked audio" else " · picture"
                fun edit(command: String, clipId: Long, effect: String) = CraftProposedEdit(command, buildJsonObject {
                    put("clip", clipId); put("edge", edge); put("effect", effect); put("frames", frames)
                }, label)
                buildList {
                    add(edit(VIDEO, clip.id, "cross_dissolve"))
                    if (partner != null) add(edit(AUDIO, partner.id, "constant_power"))
                }
            }
            val hint = if (clip.id == timeline.selectedClipId) ", selected clip" else ""
            return CraftAgentTarget("clip${i + 1}", location + hint, CraftAgentTool(id, "video", description, commands, parameter))
        }
        val order = if (incoming) clips.indices else clips.indices.reversed()
        val targets = order.asSequence().mapNotNull(::bind).take(MAX_TARGETS).toList()
        if (targets.isEmpty()) return null
        return CraftAgentTool(id, "video", description, targets.flatMap { it.tool.commandIds }.toSet(),
            targets.first().tool.parameter, targetQuestion = "Which exposed picture edge?", targets = targets)
    }

    /** Keep the actual preview inside the transition even when the playhead is on another shot. */
    fun previewTick(timeline: CraftTimeline, steps: List<CraftAgentStep>): Long? {
        val step = steps.firstOrNull {
            it.toolId in setOf("transition", "fade_in", "fade_out") ||
                it.toolId.startsWith("live.transition_") || it.toolId.startsWith("live_transitions_")
        }
            ?: return null
        val edit = step.edits.firstOrNull { it.commandId == VIDEO } ?: return null
        val clip = timeline.clips.singleOrNull { it.id == edit.parameters.number("clip") } ?: return null
        val frames = edit.parameters.number("frames")?.takeIf { it in 2..120 } ?: return null
        val frame = timeline.ticksPerFrame
        val start = when (step.toolId) {
            "fade_in" -> clip.start
            "fade_out" -> clip.start + clip.duration - frames * frame
            else -> clip.start - (frames + 1) / 2 * frame
        }
        return start + ((frames - 1) / 2) * frame
    }
}
