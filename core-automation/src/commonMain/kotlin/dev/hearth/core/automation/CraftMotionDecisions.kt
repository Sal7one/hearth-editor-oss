package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** Original picture framing. A move must never replace an existing animation. */
class CraftMotionTarget internal constructor(
    internal val clipId: Long,
    internal val start: Long,
    internal val end: Long,
    internal val frame: Long,
    internal val scale: Double,
    internal val x: Double,
    internal val y: Double,
    internal val width: Int,
    internal val height: Int,
    internal val rotation: Double? = null,
) {
    val previewTick: Long get() = start + (end - start) / frame / 2 * frame
}

/** Restrict D3 to named camera moves. FilmCraft owns interpolation, preview, history and export. */
internal object CraftMotionDecisions {
    private const val TOOL = "camera_move"
    private const val SET = "effects.setParam"
    private const val NUMBER = """-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?"""
    private val scalar = Regex("""Float\(($NUMBER)\)""")
    private val point = Regex("""Vec2\(Vec2 \{ x: ($NUMBER), y: ($NUMBER) \}\)""")

    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    private fun JsonObject.staticValue(key: String): String? {
        val parameter = this[key] as? JsonObject ?: return null
        if (parameter.long("keyframes") != 0L) return null
        return (parameter["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    private fun JsonObject.editable() = this["enabled"] == JsonPrimitive(true) &&
        this["locked"] == JsonPrimitive(false) && (this["transitions"] as? JsonArray)?.isEmpty() == true

    private fun JsonObject.items(key: String): List<Pair<JsonObject, JsonObject>>? {
        val tracks = this[key] as? JsonArray ?: return null
        return tracks.flatMap { raw ->
            val track = raw as? JsonObject ?: return null
            val items = track["items"] as? JsonArray ?: return null
            items.map { track to (it as? JsonObject ?: return null) }
        }
    }

    /** Match the selected item's complete movie source, including nested project bins. */
    private fun sourceExists(root: JsonObject, item: Long, end: Long): Boolean {
        val bins = ArrayDeque<JsonObject>()
        bins.add(root)
        var seen = 0
        var found = false
        while (bins.isNotEmpty()) {
            val children = bins.removeLast()["children"] as? JsonArray ?: return false
            seen += children.size
            if (seen > 10_000) return false
            for (child in children) {
                val entry = child as? JsonObject ?: return false
                if ("item" !in entry) bins.add(entry)
                else if (entry.long("item") == item) {
                    if (found || entry["type"] != JsonPrimitive("Movie") ||
                        (entry.long("duration") ?: return false) < end) return false
                    found = true
                }
            }
        }
        return found
    }

    /** Same native source, uniform scale, keyframe, mask and linked-pair gates as manual Motion. */
    fun inspect(root: JsonObject, frame: Long): CraftMotionTarget? {
        val sequence = root["sequence"] as? JsonObject ?: return null
        val settings = sequence["settings"] as? JsonObject ?: return null
        val width = settings.long("width")?.takeIf { it in 16..16384 }?.toInt() ?: return null
        val height = settings.long("height")?.takeIf { it in 16..16384 }?.toInt() ?: return null
        if (frame <= 0 || (sequence["transitionSelection"] as? JsonArray)?.isEmpty() != true ||
            sequence["gapSelection"] != JsonNull) return null
        val selected = (sequence["selection"] as? JsonArray)?.singleOrNull() as? JsonPrimitive ?: return null
        val id = selected.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
        val video = sequence.items("video") ?: return null
        val audio = sequence.items("audio") ?: return null
        val (track, clip) = video.singleOrNull { it.second.long("clip") == id } ?: return null
        if (audio.any { it.second.long("clip") == id } || !track.editable() ||
            clip["enabled"] != JsonPrimitive(true) || clip["frameHold"] != JsonPrimitive(false) ||
            clip["reverse"] != JsonPrimitive(false) ||
            (clip["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull != 1.0) return null
        val duration = clip.long("duration")?.takeIf { it in 1..(1L shl 53) } ?: return null
        val start = clip.long("start")?.takeIf { it in 0..(Long.MAX_VALUE / 4 - duration) } ?: return null
        val source = clip.long("sourceIn")?.takeIf { it in 0..(Long.MAX_VALUE - duration) } ?: return null
        if (duration % frame != 0L || duration / frame < 3 || start % frame != 0L || source % frame != 0L ||
            clip.long("sourceOut") != source + duration) return null
        val item = clip.long("item")?.takeIf { it > 0 } ?: return null
        if (!sourceExists(root["root"] as? JsonObject ?: return null, item, source + duration)) return null
        if (clip["link"] != JsonNull) {
            // The Rust inspector verifies media, timing, lock state, grouping and link membership.
            val link = clip.long("link") ?: return null
            val pair = sequence["hearthTrimPair"] as? JsonObject ?: return null
            val sound = pair.long("audio")?.takeIf { it > 0 && it != id } ?: return null
            if (pair.long("video") != id || video.count { it.second.long("link") == link } != 1) return null
            val (lane, partner) = audio.singleOrNull { it.second.long("link") == link } ?: return null
            if (!lane.editable() || partner.long("clip") != sound || partner["enabled"] != JsonPrimitive(true) ||
                partner.long("start") != start || partner.long("duration") != duration) return null
        }
        val effects = clip["effects"] as? JsonArray ?: return null
        val motion = effects.map { it as? JsonObject ?: return null }
            .singleOrNull { it["effect"] == JsonPrimitive("motion") } ?: return null
        if (motion["enabled"] != JsonPrimitive(true) || motion.long("masks") != 0L) return null
        val params = motion["params"] as? JsonObject ?: return null
        if (params.staticValue("uniform_scale") != "Bool(true)") return null
        val scale = scalar.matchEntire(params.staticValue("scale") ?: return null)
            ?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 51.0..9950.0 } ?: return null
        val position = point.matchEntire(params.staticValue("position") ?: return null)?.groupValues ?: return null
        fun coordinate(index: Int) = position[index].toDoubleOrNull()?.takeIf { it in -999800.0..999800.0 }
        // A missing or animated rotation only rules out moves that would write that channel.
        val rotation = params.staticValue("rotation")?.let { scalar.matchEntire(it) }
            ?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
        return CraftMotionTarget(id, start, start + duration, frame, scale,
            coordinate(1) ?: return null, coordinate(2) ?: return null, width, height, rotation)
    }

    private data class Pose(val zoom: Int, val x: Int = 0, val y: Int = 0, val turn: Int = 0)

    fun tool(available: Set<String>, timeline: CraftTimeline): CraftAgentTool? {
        val target = timeline.motion ?: return null
        if (SET !in available || !timeline.exactFrameGrid || timeline.selectedClipId != target.clipId ||
            target.frame <= 0 || target.frame != timeline.ticksPerFrame) return null
        val clip = timeline.clips.singleOrNull { it.id == target.clipId } ?: return null
        if (!clip.effectStackKnown || "motion" !in clip.effects || clip.start != target.start ||
            clip.duration != target.end - target.start || clip.speed != 1.0 || clip.reverse ||
            clip.duration !in 1..(1L shl 53) || clip.duration % target.frame != 0L ||
            clip.duration / target.frame < 3) return null
        val dx = (target.width / 20).coerceIn(1, 200)
        val dy = (target.height / 20).coerceIn(1, 200)
        val frames = clip.duration / target.frame
        val options = mutableListOf<CraftAgentOption>()
        // Every path uses whole sequence frames. The middle key coincides with the
        // review image, including when the clip has an even number of frames.
        fun move(id: String, title: String, description: String, vararg poses: Pose) {
            if (frames < poses.size) return
            val turns = poses.any { it.turn != 0 }
            val rotation = target.rotation
            if (turns && (rotation == null || poses.any { rotation + it.turn !in -180.0..180.0 })) return
            val label = "$title · clip ${timeline.clips.indexOf(clip) + 1}"
            val times = poses.indices.map { i ->
                if (i == poses.lastIndex) target.end - target.frame
                else target.start + frames * i / poses.lastIndex * target.frame
            }
            fun key(name: String, index: Int, value: JsonElement) = CraftProposedEdit(SET, buildJsonObject {
                put("clip", clip.id)
                put("effect", "motion")
                put("param", name)
                put("time", times[index])
                put("keyframe", true)
                put("value", value)
            }, label)
            val edits = buildList {
                poses.forEachIndexed { i, pose ->
                    add(key("scale", i, JsonPrimitive(target.scale + pose.zoom)))
                }
                if (poses.any { it.x != 0 || it.y != 0 }) poses.forEachIndexed { i, pose ->
                    add(key("position", i, buildJsonArray { add(target.x + pose.x); add(target.y + pose.y) }))
                }
                if (turns && rotation != null) poses.forEachIndexed { i, pose ->
                    add(key("rotation", i, JsonPrimitive(rotation + pose.turn)))
                }
            }
            options += CraftAgentOption(id, description, edits)
        }
        val home = Pose(0)
        move("slow_push", "Slow push", "A subtle, slow zoom in", home, Pose(8))
        move("push_in", "Push in", "A strong camera push in or zoom toward the subject", home, Pose(28))
        move("reveal", "Pull back", "Zoom out, pull back and reveal the wider scene", Pose(28), home)
        move("pulse", "Zoom in and out", "Zoom in to the middle and back out by the end", home, Pose(22), home)
        move("pan_left", "Pan left", "Pan or drift the image left", home, Pose(18, -dx))
        move("pan_right", "Pan right", "Pan or drift the image right", home, Pose(18, dx))
        move("pan_up", "Pan up", "Pan or drift the image upwards", home, Pose(18, y = -dy))
        move("pan_down", "Pan down", "Pan or drift the image downwards", home, Pose(18, y = dy))
        move("arc_left", "Arc left", "Push in and arc up then left", home, Pose(18, -dx / 2, -dy), Pose(24, -dx))
        move("arc_right", "Arc right", "Push in and arc up then right", home, Pose(18, dx / 2, -dy), Pose(24, dx))
        move("sweep", "Left to right sweep", "Sweep across the frame with a closer view in the middle",
            Pose(18, -dx), Pose(28), Pose(18, dx))
        move("rise_return", "Rise and return", "Lift the picture up and back down", home, Pose(18, y = -dy), home)
        move("push_hold", "Push and hold", "Zoom in over the first half then hold the close-up", home, Pose(24), Pose(24))
        move("ease_push", "Eased zoom", "Slow start, faster push, then slow finish", home, Pose(3), Pose(14), Pose(25), Pose(28))
        move("punch_back", "Punch zoom", "Quick dramatic zoom at the midpoint then return", home, home, Pose(44), home, home)
        move("double_beat", "Double zoom", "Pulse twice in one shot", home, Pose(20), Pose(6), Pose(20), home)
        move("tilt_left", "Tilt left", "Push in with a slight counterclockwise turn", home, Pose(12, turn = -2), Pose(24, turn = -4))
        move("tilt_right", "Tilt right", "Push in with a slight clockwise turn", home, Pose(12, turn = 2), Pose(24, turn = 4))
        move("rock", "Camera sway", "Rock left and right while pushing in and out",
            home, Pose(14, turn = -2), Pose(20, turn = 2), Pose(14, turn = -2), home)
        return CraftAgentTool(TOOL, "video",
            "Animate the selected clip with camera keyframes, a pan, push in, zoom, reveal, arc or tilt",
            setOf(SET), CraftAgentParameter.Choice("Which camera move?", options), span = "never")
    }

    /** Motion's native keyframe times refer to the full captured clip. Keep both endpoints valid. */
    fun requireCompatible(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        if (steps.none { it.toolId == TOOL }) return
        val target = requireNotNull(timeline.motion)
        val motion = requireNotNull(steps.singleOrNull { it.toolId == TOOL })
        val options = tool(setOf(SET), timeline)?.parameter as? CraftAgentParameter.Choice
        require(options?.options?.any { it.edits == motion.edits } == true) { "Review the camera move again." }
        fun cutsTarget(tick: Long?) = tick == null || tick in (target.start + 1) until target.end
        for (step in steps) {
            if (step === motion) continue
            for ((command, params) in step.edits) {
                val conflict = when (command) {
                    "hearth.range.effect", "hearth.range.gain" -> cutsTarget(params.long("from")) || cutsTarget(params.long("to"))
                    "timeline.razor" -> params.long("clip") == target.clipId
                    "hearth.range.cut", "timeline.trim", "clip.speedDuration", "edit.rippleDelete",
                    "sequence.extract", "sequence.applyVideoTransition" -> true
                    SET -> params["effect"] == JsonPrimitive("motion") && params.long("clip") == target.clipId
                    else -> false
                }
                require(!conflict) { "Preview camera motion separately from cuts, timing changes or transitions." }
            }
        }
    }
}
