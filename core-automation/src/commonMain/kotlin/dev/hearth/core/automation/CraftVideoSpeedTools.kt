package dev.hearth.core.automation

import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.*

/** Native inspection for one explicitly selected Movie and its optional synchronized soundtrack. */
class CraftSpeedSource internal constructor(
    internal val audio: Long?,
    internal val room: Long,
    internal val sourceIn: Long,
    internal val canRipple: Boolean = false,
    internal val placement: CraftTimelinePlacement? = null,
)

/** Bind speed controls to FilmCraft Speed/Duration and Razor. */
object CraftVideoSpeedTools {
    private const val SPEED = "clip.speedDuration"
    private const val RAZOR = "timeline.razor"
    private const val RAMP = "speed_ramp"
    private const val MAX_TICK = Long.MAX_VALUE / 4
    private val speedTools = setOf(RAMP, "speed_up", "slow_motion", "reverse")

    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }
    private fun JsonObject.id(key: String) = number(key)?.longOrNull
    private fun JsonObject.editable() = this["enabled"] == JsonPrimitive(true) &&
        this["locked"] == JsonPrimitive(false) && (this["transitions"] as? JsonArray)?.isEmpty() == true

    private fun movieDuration(root: JsonObject, itemId: Long): Long? {
        var duration: Long? = null
        fun visit(bin: JsonObject, depth: Int): Boolean {
            if (depth > 32) return false
            for (child in bin["children"] as? JsonArray ?: return false) {
                val entry = child as? JsonObject ?: return false
                if ("item" !in entry) {
                    if (!visit(entry, depth + 1)) return false
                } else if (entry.id("item") == itemId) {
                    if (duration != null || entry["type"] != JsonPrimitive("Movie")) return false
                    duration = entry.id("duration") ?: return false
                }
            }
            return true
        }
        return if (visit(root["root"] as? JsonObject ?: return null, 0)) duration else null
    }

    internal fun inspect(
        root: JsonObject, sequence: JsonObject, track: JsonObject, clip: JsonObject,
    ): CraftSpeedSource? {
        val id = clip.id("clip")?.takeIf { it > 0 } ?: return null
        if ((sequence["selection"] as? JsonArray)?.singleOrNull() != JsonPrimitive(id) ||
            (sequence["transitionSelection"] as? JsonArray)?.isEmpty() != true ||
            sequence["gapSelection"] !is JsonNull || !track.editable() ||
            clip["enabled"] != JsonPrimitive(true) || clip["frameHold"] != JsonPrimitive(false) ||
            clip["reverse"] != JsonPrimitive(false) || clip.number("speed")?.doubleOrNull != 1.0) return null

        val start = clip.id("start")?.takeIf { it in 0 until MAX_TICK } ?: return null
        val duration = clip.id("duration")?.takeIf { it in 1..(MAX_TICK - start) } ?: return null
        val sourceIn = clip.id("sourceIn")?.takeIf { it in 0..(MAX_TICK - duration) } ?: return null
        val item = clip.id("item")?.takeIf { it > 0 } ?: return null
        val movie = movieDuration(root, item) ?: return null
        if (clip.id("sourceOut") != sourceIn + duration || movie < sourceIn + duration) return null
        val effects = clip["effects"] as? JsonArray ?: return null
        val remap = effects.map { it as? JsonObject ?: return null }.singleOrNull { it["effect"] == JsonPrimitive("time_remap") }
            ?: return null
        val speed = (remap["params"] as? JsonObject)?.get("speed") as? JsonObject ?: return null
        if (remap["enabled"] != JsonPrimitive(true) || speed.id("keyframes") != 0L ||
            speed["value"]?.let { it == JsonPrimitive("Float(100.0)") || it == JsonPrimitive("Float(100)") } != true
        ) return null

        // FilmCraft clamps expanding clips against the next item on each track independently.
        // Never request a duration that could truncate one member of a linked pair.
        // Keep the previous boundary too, so a move cannot overwrite either lane.
        var earliestStart = 0L
        fun room(lane: JsonObject, target: Long): Long? {
            val items = lane["items"] as? JsonArray ?: return null
            var last = 0L
            var found = false
            var next = MAX_TICK
            for (row in items) {
                val other = row as? JsonObject ?: return null
                val at = other.id("start")?.takeIf { it in last until MAX_TICK } ?: return null
                if (other.id("clip") == target) earliestStart = maxOf(earliestStart, last)
                last = at + (other.id("duration")?.takeIf { it in 1..(MAX_TICK - at) } ?: return null)
                if (found && next == MAX_TICK) next = at
                if (other.id("clip") == target) {
                    if (found || at != start || last != start + duration) return null
                    found = true
                }
            }
            return if (found) next - start else null
        }
        val pictureRoom = room(track, id) ?: return null
        val laneIndex = (sequence["video"] as? JsonArray)?.indexOfFirst { it === track } ?: -1
        fun placement() = if (laneIndex < 0) null else CraftTimelinePlacement("V${laneIndex + 1}", earliestStart, movie)
        if (clip["link"] is JsonNull) {
            // Speed/Duration ripple affects later material on OTHER lanes, including linked sound.
            // Only use it at the tail of the entire sequence, with no downstream edit to shift.
            val isolatedTail = listOf("video", "audio").all { kind ->
                (sequence[kind] as? JsonArray)?.all { entry ->
                    val lane = entry as? JsonObject ?: return@all false
                    (lane["transitions"] as? JsonArray)?.isEmpty() == true &&
                        (lane["items"] as? JsonArray)?.all { row ->
                            val at = (row as? JsonObject)?.id("start")
                            at != null && at <= start
                        } == true
                } == true
            }
            val animated = effects.any { effect ->
                ((effect as? JsonObject)?.get("params") as? JsonObject)?.values?.any {
                    ((it as? JsonObject)?.id("keyframes") ?: 0L) > 0L
                } == true
            }
            return CraftSpeedSource(null, pictureRoom, sourceIn, isolatedTail && !animated, placement())
        }
        val link = clip.id("link")?.takeIf { it > 0 } ?: return null
        val pair = sequence["hearthTrimPair"] as? JsonObject ?: return null
        val sound = pair.id("audio")?.takeIf { it > 0 && it != id } ?: return null
        if (pair.id("video") != id) return null
        var audioRoom: Long? = null
        for (kind in listOf("video", "audio")) {
            for (raw in sequence[kind] as? JsonArray ?: return null) {
                val lane = raw as? JsonObject ?: return null
                for (row in lane["items"] as? JsonArray ?: return null) {
                    val other = row as? JsonObject ?: return null
                    if (other.id("link") != link || other === clip) continue
                    if (kind != "audio" || audioRoom != null || !lane.editable() || other.id("clip") != sound ||
                        other["enabled"] != JsonPrimitive(true) || other["reverse"] != JsonPrimitive(false) ||
                        other.number("speed")?.doubleOrNull != 1.0 || other.id("item") != item ||
                        other.id("sourceIn") != sourceIn || other.id("sourceOut") != sourceIn + duration
                    ) return null
                    audioRoom = room(lane, sound) ?: return null
                }
            }
        }
        return CraftSpeedSource(sound, minOf(pictureRoom, audioRoom ?: return null), sourceIn, placement = placement())
    }

    internal fun tools(available: Set<String>, timeline: CraftTimeline): List<CraftAgentTool> {
        val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return emptyList()
        val source = clip.speedSource ?: return emptyList()
        val frame = timeline.ticksPerFrame
        if (!timeline.exactFrameGrid || frame <= 0 || clip.start % frame != 0L ||
            clip.duration % frame != 0L || source.sourceIn % frame != 0L ||
            clip.duration / frame < 4 || clip.sound != source.audio
        ) return emptyList()
        return buildList {
            if (RAZOR in available && SPEED in available && source.audio == null &&
                source.canRipple && source.room >= MAX_TICK - clip.start && clip.duration / frame >= 40)
                add(ramp(clip, frame))
            if (SPEED !in available) return@buildList
            val target = if (source.audio == null) "selected clip" else "selected clip + linked audio"
            fun change(percent: Int, reverse: Boolean = false) = CraftProposedEdit(SPEED, buildJsonObject {
                putJsonArray("clips") { add(clip.id); source.audio?.let { add(it) } }
                put("speed", percent)
                put("reverse", reverse)
                put("ripple", false)
            }, if (reverse) "Reverse · $target" else "${percent}% speed · $target")
            fun speed(id: String, description: String, levels: List<Pair<String, Double>>) {
                val allowed = levels.filter { (_, factor) ->
                    (clip.duration / factor).roundToLong() in frame..source.room
                }
                if (allowed.size < 2) return
                val amount = CraftAgentParameter.Amount(
                    "How fast should the selected clip play?",
                    allowed.map { (label, factor) -> CraftAgentLevel(label, factor) },
                ) { factor ->
                    val percent = (factor * 100).roundToInt()
                    if (percent !in 25..400 || (clip.duration / (percent / 100.0)).roundToLong() !in frame..source.room)
                        emptyList() else listOf(change(percent))
                }
                add(CraftAgentTool(id, "video", description, setOf(SPEED), amount, family = "speed", span = "never"))
            }
            speed("slow_motion", "Slow the selected clip down at a constant speed", listOf(
                "slightly slower" to 0.75, "half speed" to 0.5, "a quarter of normal speed" to 0.25,
            ))
            speed("speed_up", "Speed up the selected clip at a constant speed", listOf(
                "slightly faster" to 1.25, "one and a half times as fast" to 1.5,
                "double speed" to 2.0, "four times as fast" to 4.0,
            ))
            add(CraftAgentTool("reverse", "video", "Play the selected clip backwards", setOf(SPEED),
                edits = listOf(change(100, reverse = true)), family = "speed", span = "never"))
        }
    }

    private fun ramp(clip: CraftTimelineClip, frame: Long): CraftAgentTool {
        // This engine serializes time_remap keys without sampling them during export.
        // Cut from the right. Each razor leaves the original ID on the remaining left segment.
        // Ripple moves the already finished segments on this final, unlinked picture lane.
        fun option(id: String, label: String, speeds: List<Int>): CraftAgentOption {
            val frames = clip.duration / frame
            val total = speeds.sum()
            val edits = buildList {
                for (index in speeds.indices.reversed()) {
                    val percent = speeds[index]
                    add(CraftProposedEdit(SPEED, buildJsonObject {
                        putJsonArray("clips") { add(clip.id) }
                        put("speed", percent)
                        put("reverse", false)
                        put("ripple", true)
                    }, "Stepped ramp · $label"))
                    if (index > 0) {
                        val prefix = speeds.take(index).sum()
                        val at = (frames.toDouble() * prefix / total * 100 / percent).roundToLong()
                        add(CraftProposedEdit(RAZOR, buildJsonObject {
                            put("clip", clip.id)
                            put("time", clip.start + frame * at)
                        }, "Stepped ramp · $label"))
                    }
                }
            }
            return CraftAgentOption(id, label, edits)
        }
        val options = listOf(
            option("accelerate", "Accelerate from slow to fast · 50% to 150%", listOf(50, 75, 100, 125, 150)),
            option("decelerate", "Decelerate from fast to slow · 150% to 50%", listOf(150, 125, 100, 75, 50)),
            option("slow_middle", "Slow down in the middle", listOf(150, 75, 50, 75, 150)),
            option("fast_middle", "Speed up in the middle", listOf(50, 125, 150, 125, 50)),
        )
        return CraftAgentTool(RAMP, "video",
            "Speed ramp on the selected clip, changing between slow motion and fast motion in five steps",
            setOf(SPEED, RAZOR), CraftAgentParameter.Choice("Which speed ramp?", options),
            family = "speed", standalone = true, span = "never")
    }

    internal fun validate(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        val timing = steps.filter { it.toolId in speedTools }
        if (timing.isEmpty()) return
        val step = requireNotNull(timing.singleOrNull()) { "Review one speed change at a time." }
        if (step.toolId == RAMP) require(steps.size == 1) { "Review the stepped ramp separately." }
        val current = tools(setOf(SPEED, RAZOR), timeline).singleOrNull { it.id == step.toolId }
        val unchanged = when (val param = current?.parameter) {
            is CraftAgentParameter.Choice -> param.options.any { it.edits == step.edits }
            is CraftAgentParameter.Amount -> {
                val percent = step.edits.singleOrNull()?.parameters?.id("speed")
                percent != null && percent / 100.0 in param.levels.minOf { it.value }..param.levels.maxOf { it.value } &&
                    step.edits == param.edits(percent / 100.0)
            }
            null -> current?.edits == step.edits
        }
        require(unchanged) { "Review the current speed change again." }
        require(steps.filterNot { it.toolId in speedTools }.all { other ->
            other.edits.all { it.commandId in setOf("effects.apply", "effects.setParam", "clip.audioGain") &&
                it.parameters["keyframe"] != JsonPrimitive(true) }
        }) { "Review a speed change separately from cuts, transitions or other timing changes." }
    }

    /** Avoid a blank review if Speed/Duration shortens the selected clip. */
    fun reviewTick(steps: List<CraftAgentStep>, timeline: CraftTimeline): Long? {
        val step = steps.firstOrNull { it.toolId in speedTools } ?: return null
        val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return null
        val frames = clip.duration / timeline.ticksPerFrame
        val percent = step.edits.firstOrNull()?.parameters?.id("speed") ?: 100L
        if (step.toolId == RAMP) return clip.start + frames / 4 * timeline.ticksPerFrame
        val visible = minOf(frames, (frames.toDouble() * 100 / percent).toLong())
        return clip.start + (visible / 2) * timeline.ticksPerFrame
    }
}
