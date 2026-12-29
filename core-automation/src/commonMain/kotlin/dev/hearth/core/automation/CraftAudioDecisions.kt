package dev.hearth.core.automation

import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** Exactly one editable sound clip selected directly or linked to the selected picture. */
@ConsistentCopyVisibility
data class CraftAudioTarget internal constructor(
    val clipId: Long,
    val direct: Boolean,
    val lane: String,
    internal val start: Long,
    internal val end: Long,
    internal val gainDb: Double,
    internal val fadeInRoom: Long,
    internal val fadeOutRoom: Long,
    internal val crossfades: List<CraftAudioCrossfades.Choice> = emptyList(),
)

/** Only FilmCraft's absolute gain and constant-power transition commands leave this adapter. */
object CraftAudioDecisions {
    private const val GAIN = "clip.audioGain"
    private const val FADE = "sequence.applyAudioTransition"
    private const val MIX_TOOL = "audio_mix"
    private const val FADE_TOOL = "audio_fade"
    private const val LIMIT = Long.MAX_VALUE / 4
    private const val SECOND = 254_016_000_000L

    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    private fun JsonObject.span(): LongRange? {
        val start = number("start")?.longOrNull?.takeIf { it in 0 until LIMIT } ?: return null
        val duration = number("duration")?.longOrNull?.takeIf { it in 1..(LIMIT - start) } ?: return null
        return start until (start + duration)
    }

    private data class Item(
        val id: Long, val track: JsonObject, val index: Int, val clip: JsonObject, val link: Long?,
    ) {
        val editable get() = track["locked"] == JsonPrimitive(false) &&
            track["enabled"] == JsonPrimitive(true) && clip["enabled"] == JsonPrimitive(true)
    }

    private fun items(sequence: JsonObject, key: String): List<Item>? {
        val lanes = sequence[key] as? JsonArray ?: return null
        return lanes.flatMapIndexed { index, entry ->
            val lane = entry as? JsonObject ?: return null
            (lane["items"] as? JsonArray ?: return null).map { raw ->
                val item = raw as? JsonObject ?: return null
                val id = item.number("clip")?.longOrNull?.takeIf { it > 0 } ?: return null
                val link = if (item["link"] is JsonNull) null
                    else item.number("link")?.longOrNull?.takeIf { it > 0 } ?: return null
                Item(id, lane, index, item, link)
            }
        }
    }

    internal fun inspect(sequence: JsonObject, root: JsonObject? = null, frame: Long = 0): CraftAudioTarget? {
        val selected = sequence["selection"] as? JsonArray ?: return null
        if (selected.size !in 1..2 || (sequence["transitionSelection"] as? JsonArray)?.isEmpty() != true ||
            sequence["gapSelection"] !is JsonNull) return null
        val ids = selected.map { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.longOrNull ?: return null }
        if (ids.distinct().size != ids.size) return null
        val pictures = items(sequence, "video") ?: return null
        val sounds = items(sequence, "audio") ?: return null
        val all = pictures + sounds
        if (all.distinctBy { it.id }.size != all.size || all.count { it.id in ids } != ids.size) return null
        val direct = sounds.singleOrNull { it.id in ids }
        val picture = pictures.singleOrNull { it.id in ids }
        val target = if (picture != null) {
            val link = picture.link ?: return null
            if (!picture.editable || pictures.count { it.link == link } != 1) return null
            val partner = sounds.singleOrNull { it.link == link } ?: return null
            if ((direct != null && direct != partner) || picture.clip.span() != partner.clip.span()) return null
            partner
        } else direct ?: return null
        if (!target.editable || target.track["muted"] != JsonPrimitive(false) ||
            target.link != null && sounds.count { it.link == target.link } != 1) return null
        if (target.track["solo"] != JsonPrimitive(true) &&
            (sequence["audio"] as JsonArray).any { it.jsonObject["solo"] == JsonPrimitive(true) }) return null
        val gain = target.clip.number("gainDb")?.doubleOrNull?.takeIf { it in -96.0..96.0 } ?: return null
        val span = target.clip.span() ?: return null
        val start = span.first
        val end = span.last + 1
        var incoming = end - start
        var outgoing = end - start
        var previous = 0L
        val lane = sounds.filter { it.index == target.index }
        for (other in lane) {
            val range = other.clip.span() ?: return null
            if (range.first < previous) return null
            previous = range.last + 1
            if (previous == start) incoming = 0
            if (range.first == end) outgoing = 0
        }
        // An adjacent clip would turn a one-sided fade into a crossfade. Existing transitions
        // also reserve their own span, including the opposite end of a short clip.
        val transitions = target.track["transitions"] as? JsonArray ?: return null
        val occupied = transitions.map { (it as? JsonObject)?.span() ?: return null }
        for (busy in occupied) {
            if (busy.last < start || busy.first >= end) continue
            incoming = minOf(incoming, (busy.first - start).coerceAtLeast(0))
            outgoing = minOf(outgoing, (end - busy.last - 1).coerceAtLeast(0))
        }
        val audio = CraftAudioTarget(target.id, picture == null, "A${target.index + 1}", start, end,
            gain, incoming, outgoing)
        if (lane.size < 2) return audio
        val crossfades = CraftAudioCrossfades.choices(root, lane.map { it.clip },
            lane.indexOfFirst { it.id == target.id }, audio, frame, occupied)
        return if (crossfades.isEmpty()) audio else audio.copy(crossfades = crossfades)
    }

    private data class Mix(val id: String, val name: String, val db: Int)
    private val levels = listOf(
        Mix("voice", "Voice boost", 3),
        Mix("original", "Restore original level", 0),
        Mix("music", "Foreground music", -5),
        Mix("bed", "Background music under speech", -14),
        Mix("ambience", "Quiet ambience", -24),
        Mix("silence", "Silence clip", -96),
    )

    internal fun tools(available: Set<String>, timeline: CraftTimeline): List<CraftAgentTool> {
        val target = timeline.audio ?: return emptyList()
        val result = mutableListOf<CraftAgentTool>()
        if (GAIN in available) {
            val options = levels.filterNot { it.db.toDouble() == target.gainDb }.map { level ->
                val label = "${level.name} · ${if (level.db > 0) "+" else ""}${level.db} dB"
                CraftAgentOption(level.id, label, listOf(CraftProposedEdit(GAIN, buildJsonObject {
                    putJsonArray("clips") { add(target.clipId) }
                    put("mode", "set")
                    put("db", level.db)
                }, "${target.lane} · $label")))
            }
            result += CraftAgentTool(MIX_TOOL, "video",
                "Set the selected sound level for speech, background music, ambience, silence or original gain",
                setOf(GAIN), CraftAgentParameter.Choice("Which audio level?", options), span = "never")
        }
        val frame = timeline.ticksPerFrame
        if (FADE !in available || !timeline.exactFrameGrid || frame !in 1..SECOND ||
            target.start % frame != 0L || target.end % frame != 0L || target.gainDb == -96.0) return result
        CraftAudioCrossfades.tool(target.crossfades)?.let { result += it }
        val fades = mutableListOf<CraftAgentOption>()
        fun fade(name: String, size: String, wanted: Int, incoming: Boolean, outgoing: Boolean) {
            val duration = target.end - target.start
            val frames = minOf(wanted.toLong(), 120L, duration / frame / 2).toInt()
            if (frames < 2 || frame * frames > 10L * SECOND) return
            if ((incoming && target.fadeInRoom < frame * frames) ||
                (outgoing && target.fadeOutRoom < frame * frames)) return
            val edge = if (incoming && outgoing) "both" else if (incoming) "in" else "out"
            val label = "$name audio fade ${if (edge == "both") "in and out" else edge} · $frames frames"
            val edits = listOfNotNull("in".takeIf { incoming }, "out".takeIf { outgoing }).map {
                CraftProposedEdit(FADE, buildJsonObject {
                    put("clip", target.clipId)
                    put("edge", it)
                    put("effect", "constant_power")
                    put("frames", frames)
                }, "${target.lane} · $label")
            }
            if (fades.none { option -> option.edits.map { it.parameters } == edits.map { it.parameters } })
                fades += CraftAgentOption("${size}_$edge", label, edits)
        }
        for (style in listOf("quick", "gentle")) {
            val frames = (timeline.framesPerSecond * if (style == "quick") 0.25 else 1.0).roundToInt()
            val label = if (style == "quick") "Quick" else "Gentle"
            fade(label, style, frames, incoming = true, outgoing = false)
            fade(label, style, frames, incoming = false, outgoing = true)
            fade(label, style, frames, incoming = true, outgoing = true)
        }
        // D3 rejects an entire plan request containing even one single-option question.
        if (fades.size == 1) {
            val only = fades.single()
            result += CraftAgentTool(FADE_TOOL, "video", only.description,
                setOf(FADE), edits = only.edits, span = "never")
        } else if (fades.isNotEmpty()) {
            result += CraftAgentTool(FADE_TOOL, "video",
                "Fade the audio alone in, out or at both ends of the selected sound, keeping the picture unchanged",
                setOf(FADE), CraftAgentParameter.Choice("Which audio fade?", fades), span = "never")
        }
        return result
    }

    internal fun validate(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        val audio = steps.filter { it.toolId == MIX_TOOL || it.toolId == FADE_TOOL || it.toolId == CraftAudioCrossfades.TOOL }
        if (audio.any { it.toolId == CraftAudioCrossfades.TOOL }) {
            require(steps.size == 1) { "Review an audio crossfade on its own." }
        }
        if (audio.isEmpty()) return
        val offered = tools(setOf(GAIN, FADE), timeline)
        require(audio.distinctBy { it.toolId }.size == audio.size && audio.all { step ->
            val tool = offered.singleOrNull { it.id == step.toolId }
            val parameter = tool?.parameter as? CraftAgentParameter.Choice
            parameter?.options?.any { it.edits == step.edits } ?: (tool?.edits == step.edits)
        }) { "Review the new audio selection first." }
        val fading = audio.any { it.toolId == FADE_TOOL }
        if (fading) require(audio.none { it.edits.any { edit -> edit.parameters["db"] == JsonPrimitive(-96) } }) {
            "A silent clip cannot be faded."
        }
        val target = requireNotNull(timeline.audio)
        fun splitsSound(edit: CraftProposedEdit): Boolean =
            edit.commandId == "hearth.range.effect" && listOf("from", "to").any { field ->
                val tick = edit.parameters.number(field)?.longOrNull
                tick == null || tick in (target.start + 1) until target.end
            }
        for (step in steps - audio.toSet()) {
            require(step.edits.none { edit ->
                edit.commandId in setOf(GAIN, "hearth.range.gain", "timeline.razor", "hearth.range.cut",
                    "timeline.trim", "edit.rippleDelete", "sequence.extract") ||
                    fading && (edit.commandId in setOf(FADE, "clip.speedDuration") || splitsSound(edit))
            }) { "Review sound separately from conflicting audio edits, cuts or timing changes." }
        }
    }

    fun previewTick(timeline: CraftTimeline, steps: List<CraftAgentStep>): Long? {
        val target = timeline.audio ?: return null
        val crossfade = steps.firstOrNull { it.toolId == CraftAudioCrossfades.TOOL }?.edits?.singleOrNull()
        if (crossfade != null) {
            return if (crossfade.parameters["edge"] == JsonPrimitive("in")) target.start
                else target.end - timeline.ticksPerFrame
        }
        val fade = steps.firstOrNull { it.toolId == FADE_TOOL }?.edits?.firstOrNull()
        val frame = timeline.ticksPerFrame
        if (fade != null) {
            val frames = fade.parameters.number("frames")?.longOrNull ?: return null
            val start = if (fade.parameters["edge"] == JsonPrimitive("in")) target.start else target.end - frames * frame
            return start + (frames - 1) / 2 * frame
        }
        if (steps.none { it.toolId == MIX_TOOL }) return null
        return target.start + (target.end - target.start) / frame / 2 * frame
    }
}
