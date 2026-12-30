package dev.hearth.core.automation

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.*

private const val TICKS_PER_SECOND = 254_016_000_000L

/** One clip on the main picture track, as the engine reports it. */
class CraftTimelineClip(
    val id: Long,
    val name: String,
    val start: Long,
    val duration: Long,
    val speed: Double,
    val reverse: Boolean,
    val effects: Set<String>,
    /** The clip on a sound track that is linked to this one, when it has sound. */
    val sound: Long?,
    /** How many effects the clip carries; a new one lands at this index. */
    val effectCount: Int = effects.size,
    /** The linked sound clip's gain in dB. */
    val gain: Double = 0.0,
    /** Linked partners are synchronized and the split cannot discard track transitions. */
    internal val reviewCutsSafe: Boolean = true,
    /** Numeric effect selectors are safe only when the complete native stack was inspected. */
    internal val effectStackKnown: Boolean = true,
    val speedSource: CraftSpeedSource? = null,
    /** A linked partner can still participate in retiming while unavailable for gain edits. */
    internal val gainTarget: Long? = sound,
    internal val effectStack: JsonArray? = null,
    internal val sourceType: String? = null,
)

/** What the assistant needs to know about the open timeline. Parsed from the engine's own inspection. */
class CraftTimeline(
    val revision: ULong,
    val playhead: Long,
    val ticksPerFrame: Long,
    val clips: List<CraftTimelineClip>,
    /** The picture size of the sequence. */
    val width: Int = 1920,
    val height: Int = 1080,
    /** How many picture tracks there are; a new one goes on top at this index. */
    val videoTracks: Int = 1,
    /** A fixed tick interval can represent every frame boundary at this native rate. */
    internal val exactFrameGrid: Boolean = true,
    /** FilmCraft can switch the active sequence without changing the document revision. */
    val sequenceId: ULong? = null,
    /** Exactly one selected picture clip on this lane, optionally alongside linked sound. */
    val selectedClipId: Long? = null,
    val motion: CraftMotionTarget? = null,
    val audio: CraftAudioTarget? = null,
    /** Keep an invalid or locked audio selection from falling back to unrelated picture edits. */
    val soundOnlySelection: Boolean = audio?.direct == true,
    internal val transitionTrack: CraftTransitionTrack? = CraftTransitionTrack.empty,
    internal val audioStack: JsonArray? = null,
) {
    val framesPerSecond: Double get() = TICKS_PER_SECOND.toDouble() / ticksPerFrame
    val end: Long get() = clips.last().start + clips.last().duration

    /** A moment inside the picture, for the one frame a review shows. */
    val reviewTick: Long
        get() {
            val target = clips.singleOrNull { it.id == selectedClipId }
            if (target != null && playhead !in target.start until (target.start + target.duration))
                return target.start + (target.duration / ticksPerFrame / 2) * ticksPerFrame
            val end = clips.last().start + clips.last().duration
            if (playhead > clips.first().start && playhead < end - ticksPerFrame) return playhead
            val first = clips.first()
            return first.start + first.duration / 2 / ticksPerFrame * ticksPerFrame
        }

    companion object {
        /** Null when no sequence is open or it has no clip on an unlocked, enabled picture track. */
        fun parse(raw: String, followSelection: Boolean = false): CraftTimeline? = runCatching {
            if (raw.length > 4 * 1024 * 1024) return null
            val root = Json.parseToJsonElement(raw).jsonObject
            fun long(owner: JsonObject, key: String) = (owner[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            fun flag(owner: JsonObject, key: String) = (owner[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            val revision = (root["revision"] as? JsonPrimitive)?.content?.toULongOrNull() ?: return null
            val sequence = root["sequence"] as? JsonObject ?: return null
            val rate = (sequence["settings"] as? JsonObject)?.get("frame_rate") as? JsonObject ?: return null
            val num = long(rate, "num") ?: return null
            val den = long(rate, "den") ?: return null
            if (num <= 0 || den !in 1..(Long.MAX_VALUE / TICKS_PER_SECOND)) return null
            val tickNumerator = TICKS_PER_SECOND * den
            val frame = tickNumerator / num
            if (frame <= 0) return null
            val videoTracks = (sequence["video"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val audioTracks = (sequence["audio"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            fun linkedItems(tracks: List<JsonObject>) = tracks
                .flatMap { owner ->
                    (owner["items"] as? JsonArray)?.mapNotNull { rawItem ->
                        val item = rawItem as? JsonObject ?: return@mapNotNull null
                        val link = long(item, "link") ?: return@mapNotNull null
                        link to (owner to item)
                    }.orEmpty()
                }
                .groupBy({ it.first }, { it.second })
            val linkedVideo = linkedItems(videoTracks)
            val linkedAudio = linkedItems(audioTracks)
            fun noTransitions(track: JsonObject) = (track["transitions"] as? JsonArray)?.isEmpty() == true
            val solo = audioTracks.any { flag(it, "solo") == true }
            val selectedSound = CraftAudioDecisions.inspect(sequence, root["root"] as? JsonObject, frame)
            val types = mutableMapOf<Long, String>()
            fun visit(bin: JsonObject, depth: Int) {
                if (depth > 32) return
                for (entry in (bin["children"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
                    val item = long(entry, "item")
                    if (item == null) visit(entry, depth + 1)
                    else (entry["type"] as? JsonPrimitive)?.takeIf { it.isString }?.let { types[item] = it.content }
                }
            }
            (root["root"] as? JsonObject)?.let { visit(it, 0) }
            val selected = (sequence["selection"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.longOrNull
            }?.toSet().orEmpty()
            // A direct or invalid audio selection must not silently fall back to the busiest picture lane.
            val selectingAudio = audioTracks.any { lane ->
                (lane["items"] as? JsonArray)?.any { it is JsonObject && long(it, "clip") in selected } == true
            }
            val editable = videoTracks.filter { flag(it, "enabled") != false && flag(it, "locked") != true }
            // A manual recipe or D3 plan follows the selected picture, including picture-in-picture.
            // Launch stories still span the main cut. Never silently redirect a locked selection.
            val chosen = if (followSelection && selected.isNotEmpty()) videoTracks.flatMap { lane ->
                (lane["items"] as? JsonArray)?.mapNotNull { row ->
                    val item = row as? JsonObject ?: return@mapNotNull null
                    val id = long(item, "clip") ?: return@mapNotNull null
                    if (id in selected) lane to id else null
                }.orEmpty()
            } else emptyList()
            val track = if (chosen.isEmpty()) {
                editable.maxByOrNull { (it["items"] as? JsonArray)?.size ?: 0 } ?: return null
            } else chosen.singleOrNull()?.first?.takeIf { it in editable } ?: return null
            val clips = (track["items"] as? JsonArray)?.mapNotNull { item ->
                val clip = item as? JsonObject ?: return@mapNotNull null
                if (flag(clip, "enabled") == false) return@mapNotNull null
                val id = long(clip, "clip") ?: return@mapNotNull null
                val start = long(clip, "start") ?: return@mapNotNull null
                val duration = long(clip, "duration")?.takeIf { it > 0 } ?: return@mapNotNull null
                if (id <= 0 || start < 0 || start > Long.MAX_VALUE - duration) return null
                val stack = clip["effects"] as? JsonArray
                val effects = stack?.mapNotNull {
                    ((it as? JsonObject)?.get("effect") as? JsonPrimitive)?.takeIf { e -> e.isString }?.content
                }?.toSet().orEmpty()
                val link = long(clip, "link")
                val partner = link?.let { linkedAudio[it]?.singleOrNull() }
                val sound = partner?.second?.let { long(it, "clip") }
                val gain = (partner?.second?.get("gainDb") as? JsonPrimitive)?.takeUnless { it.isString }
                    ?.doubleOrNull?.takeIf { it in -96.0..96.0 }
                val gainTarget = partner?.let { (lane, item) ->
                    sound?.takeIf {
                        it > 0 && it != id && link > 0 && linkedVideo[link]?.size == 1 &&
                            gain != null && flag(lane, "locked") == false && flag(lane, "enabled") == true &&
                            flag(lane, "muted") == false && (!solo || flag(lane, "solo") == true) &&
                            flag(item, "enabled") == true && long(item, "start") == start &&
                            long(item, "duration") == duration &&
                            (!selectingAudio || selectedSound?.direct == false)
                    }
                }
                // Razor can also split linked partners and invalidate transitions on their tracks.
                // Bounded review supports only synchronized audio partners on clean tracks.
                val reviewCutsSafe = noTransitions(track) && when {
                    clip["link"] == null || clip["link"] is JsonNull -> true
                    link == null -> false
                    else -> linkedVideo[link]?.size == 1 && linkedAudio[link].orEmpty().all { (audioTrack, item) ->
                        flag(audioTrack, "locked") == false && flag(audioTrack, "enabled") == true &&
                            flag(item, "enabled") == true && noTransitions(audioTrack) &&
                            long(item, "start") == start && long(item, "duration") == duration
                    }
                }
                CraftTimelineClip(
                    id,
                    (clip["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty(),
                    start, duration,
                    (clip["speed"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it > 0 } ?: 1.0,
                    flag(clip, "reverse") ?: false,
                    effects,
                    sound,
                    stack?.size ?: 0,
                    gain ?: 0.0,
                    reviewCutsSafe,
                    stack != null && stack.all { entry ->
                        ((entry as? JsonObject)?.get("effect") as? JsonPrimitive)
                            ?.let { it.isString && it.content.isNotBlank() } == true
                    },
                    speedSource = CraftVideoSpeedTools.inspect(root, sequence, track, clip),
                    gainTarget = gainTarget,
                    effectStack = stack,
                    sourceType = long(clip, "item")?.let { types[it] },
                )
            }?.sortedBy { it.start }.orEmpty()
            if (clips.isEmpty()) return null
            val selectedClip = clips.singleOrNull { it.id in selected }
            if (chosen.isNotEmpty() && selectedClip == null) return null
            val settings = sequence["settings"] as? JsonObject
            CraftTimeline(revision, long(sequence, "playhead") ?: 0L, frame, clips,
                settings?.let { long(it, "width") }?.toInt()?.takeIf { it in 16..16384 } ?: 1920,
                settings?.let { long(it, "height") }?.toInt()?.takeIf { it in 16..16384 } ?: 1080,
                (sequence["video"] as? JsonArray)?.size ?: 1,
                exactFrameGrid = den <= Long.MAX_VALUE / TICKS_PER_SECOND && tickNumerator % num == 0L,
                sequenceId = (sequence["id"] as? JsonPrimitive)?.content?.toULongOrNull(),
                selectedClipId = selectedClip?.id,
                motion = CraftMotionDecisions.inspect(root, frame),
                audio = selectedSound,
                soundOnlySelection = followSelection && selectingAudio && chosen.isEmpty(),
                transitionTrack = CraftVideoTransitions.inspect(track, audioTracks),
                audioStack = selectedSound?.let { target ->
                    audioTracks.flatMap { (it["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }
                        .singleOrNull { long(it, "clip") == target.clipId }?.get("effects") as? JsonArray
                },
            )
        }.getOrNull()
    }
}

/**
 * The timeline edits a decision model may plan, built from the live FilmCraft catalog and the
 * open timeline. Every tool stands for engine commands; nothing here changes a frame or a
 * sample. A tool is offered only while its commands are in the engine's registry and allowed
 * by the bridge.
 */
object CraftVideoTools {
    private const val GROUP = "video"
    // Steps on a stretch of time are kept as these markers and turned into engine commands in
    // [commands], where every stretch of the plan is known and the cuts can be ordered.
    private const val RANGE_EFFECT = "hearth.range.effect"
    private const val FILM_LOOK = "film_look"
    private const val RANGE_GAIN = "hearth.range.gain"
    private const val RANGE_CUT = "hearth.range.cut"
    private const val RAZOR_MARGIN_FRAMES = 2
    private const val MAX_DRAFT_COMMANDS = 128
    private const val MAX_FILM_CLIPS = MAX_DRAFT_COMMANDS / 3
    private const val WHICH = "Which clip does the request name?"
    private val ordinals = listOf("first", "second", "third", "fourth", "fifth", "sixth")
    private val rangeReviewPeers = setOf(
        RANGE_EFFECT, RANGE_GAIN, "effects.apply", "effects.setParam", "clip.audioGain", "graphics.newText",
    )

    /** The small state the model reads beside the request. */
    fun state(timeline: CraftTimeline): JsonObject = buildJsonObject {
        put("editor", "video")
        putJsonArray("clips") {
            timeline.clips.take(ordinals.size).forEachIndexed { index, clip ->
                add("clip ${index + 1}${name(clip)?.let { " $it" }.orEmpty()}, ${seconds(clip.duration)}")
            }
        }
        put("length", seconds(timeline.clips.sumOf { it.duration }))
    }

    /** One atomic review step. The final index depends on the other steps left enabled. */
    fun filmLookStep(
        toolbox: CraftAgentToolbox,
        timeline: CraftTimeline,
        clipId: Long,
        look: CraftFilmLook,
        intensity: Int = 100,
    ): CraftAgentStep? {
        val offered = toolbox.tools.singleOrNull { it.id == FILM_LOOK } ?: return null
        val clip = timeline.clips.singleOrNull { it.id == clipId } ?: return null
        if (intensity !in 1..200 || !clip.effectStackKnown || clip.effectCount !in 0..255) return null
        val label = "${look.label} $intensity% · ${where(timeline, listOf(clip))}"
        val marker = filmMarker(look, intensity, clip.start, clip.start + clip.duration, label, offered.ranged != null)
        return CraftAgentStep(FILM_LOOK, label, 1.0, true, listOf(marker))
    }

    /** Resolve a Workshop choice against the same time-bound alternatives the planner sees. */
    internal fun filmLookRangeStep(
        tool: CraftAgentTool,
        look: CraftFilmLook,
        intensity: Int = 100,
    ): CraftAgentStep? {
        if (tool.id != FILM_LOOK || intensity !in 1..200) return null
        val choice = tool.parameter as? CraftAgentParameter.Choice ?: return null
        val source = choice.options.singleOrNull { it.id == look.wireId }?.edits?.singleOrNull() ?: return null
        if (source.commandId != RANGE_EFFECT || source.parameters["look"] != JsonPrimitive(look.wireId)) return null
        val label = source.label?.replaceFirst(look.label, "${look.label} $intensity%") ?: return null
        val marker = source.copy(label = label,
            parameters = JsonObject(source.parameters + ("intensity" to JsonPrimitive(intensity))))
        return CraftAgentStep(FILM_LOOK, label, 1.0, true, listOf(marker))
    }

    fun reviewedFilmLook(step: CraftAgentStep): CraftFilmLookChoice? {
        if (step.toolId != FILM_LOOK) return null
        val source = step.edits.singleOrNull()?.takeIf { it.commandId == RANGE_EFFECT } ?: return null
        if (source.parameters["effect"] != JsonPrimitive("lumetri")) return null
        val look = CraftFilmLook.entries.singleOrNull { source.parameters["look"] == JsonPrimitive(it.wireId) }
            ?: return null
        val strength = (source.parameters["intensity"] as? JsonPrimitive)
            ?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 1..200 } ?: return null
        return CraftFilmLookChoice(look, strength)
    }

    /** Keep the reviewed target, time boundaries, confidence and cut restrictions. */
    fun changeFilmLook(
        step: CraftAgentStep, expected: CraftFilmLookChoice, replacement: CraftFilmLookChoice,
    ): CraftAgentStep {
        check(reviewedFilmLook(step) == expected) { "Preview the current film look first." }
        val marker = step.edits.single()
        val location = step.label.substringAfter(" · ", "")
        val label = "${replacement.look.label} ${replacement.strength}%" +
            if (location.isEmpty()) "" else " · $location"
        val revised = marker.copy(
            label = label,
            parameters = JsonObject(marker.parameters + mapOf(
                "look" to JsonPrimitive(replacement.look.wireId),
                "intensity" to JsonPrimitive(replacement.strength),
            )),
        )
        return CraftAgentStep(step.toolId, label, step.probability, step.confident, listOf(revised))
    }

    private fun filmMarker(
        look: CraftFilmLook, intensity: Int, from: Long, to: Long, label: String, adjustable: Boolean,
    ) = CraftProposedEdit(RANGE_EFFECT, buildJsonObject {
        put("from", from); put("to", to); put("effect", "lumetri")
        put("look", look.wireId); put("intensity", intensity)
        if (!adjustable) put("fixed", true)
    }, label)

    private fun filmTool(timeline: CraftTimeline, stretches: Boolean): CraftAgentTool {
        val commands = buildSet {
            add("effects.apply"); add("effects.setParam")
            if (stretches) { add("timeline.razor"); add("effects.remove") }
        }
        fun choices(from: Long, to: Long, target: String) = CraftAgentParameter.Choice(
            "Which film look best matches the request?",
            CraftFilmLook.entries.map { look ->
                val marker = filmMarker(look, 100, from, to, "${look.label} · $target", stretches)
                CraftAgentOption(look.wireId, "${look.label}. ${look.description}", listOf(marker))
            },
        ) to emptyList<CraftProposedEdit>()
        return placed(
            timeline, FILM_LOOK,
            "Apply a cinematic color grade or film preset such as " +
                CraftFilmLook.entries.joinToString(", ") { it.label },
            commands, everyClip = timeline.clips.size <= MAX_FILM_CLIPS,
            ranged = if (!stretches) null else { from, to ->
                choices(from, to, "${clock(timeline, from)} to ${clock(timeline, to)}")
            },
        ) { chosen -> choices(chosen.first().start, chosen.last().let { it.start + it.duration }, where(timeline, chosen)) }
    }

    /** Null when the engine offers none of the commands the tools stand for. */
    fun toolbox(available: Set<String>, timeline: CraftTimeline, rawVideoEffects: String? = null): CraftAgentToolbox? {
        val clips = timeline.clips
        val fps = timeline.framesPerSecond
        val tools = mutableListOf<CraftAgentTool>()
        fun has(vararg commands: String) = commands.all { it in available }

        val transitions = CraftVideoTransitions.tools(available, timeline)
        val registry = CraftVideoRegistryChoices.build(available, timeline, rawVideoEffects,
            transitions.singleOrNull { it.id == "transition" })
        val decisionTools = registry.groupBy { it.group }.flatMap { (group, choices) ->
            choices.decisionTools(GROUP, group, when (group) {
                "clip_controls" -> "Set frame interpolation, deinterlace, fit, label or detect scene cuts"
                "graphics" -> "Roll a title or crawl text across the screen"
                "masks" -> "Create or track a mask on the selected clip"
                "sound" -> "Assign an audio type or auto-match loudness"
                "sequence" -> "Add tracks, set the sequence color space or normalize the mix"
                "markers" -> "Add timeline markers at the playhead"
                else -> "Edit ${group.replace('_', ' ')}"
            })
        }
        val audioTools = CraftAudioDecisions.tools(available, timeline) + if (timeline.soundOnlySelection ||
            timeline.audio?.direct == true) decisionTools else emptyList()
        if (timeline.soundOnlySelection || timeline.audio?.direct == true) {
            return if (audioTools.isEmpty()) null else CraftAgentToolbox(
                listOf(CraftAgentGroup(GROUP, "Edit the selected sound clip")), audioTools, registry)
        }
        if (has("edit.rippleDelete") && clips.size >= 2) tools += placed(
            timeline, "remove", "Remove a clip from the video and close the gap", setOf("edit.rippleDelete"), everyClip = false,
            span = "never",
        ) { chosen ->
            fixed(chosen.map { clip ->
                CraftProposedEdit("edit.rippleDelete", buildJsonObject { put("clips", ids(listOf(clip))) }, "Remove ${where(timeline, listOf(clip))}")
            })
        }
        if (has("timeline.trim")) {
            listOf(
                Triple("trim_start", "Cut time off the beginning of a clip", "in"),
                Triple("trim_end", "Cut time off the end of a clip", "out"),
            ).forEach { (id, description, edge) ->
                tools += placed(timeline, id, description, setOf("timeline.trim"), span = "never") { chosen ->
                    amount(
                        if (edge == "in") "How much should be cut off the beginning?" else "How much should be cut off the end?",
                        listOf("about a quarter of a second" to 0.25, "about half a second" to 0.5, "about one second" to 1.0,
                            "about two seconds" to 2.0, "about three seconds" to 3.0),
                        unit = "seconds",
                    ) { wanted ->
                        chosen.mapNotNull { clip ->
                            // Leave at least half of a short clip standing.
                            val frames = min((wanted * fps).roundToLong(), clip.duration / timeline.ticksPerFrame / 2)
                            if (frames < 1) return@mapNotNull null
                            CraftProposedEdit("timeline.trim", buildJsonObject {
                                put("clip", clip.id); put("edge", edge); put("mode", "ripple")
                                put("deltaFrames", if (edge == "in") frames else -frames); put("linked", true)
                            }, "Trim ${decimal(frames / fps)} s off the ${if (edge == "in") "start" else "end"} · ${where(timeline, chosen)}")
                        }
                    }
                }
            }
        }
        tools += audioTools
        tools += CraftVideoSpeedTools.tools(available, timeline)
        tools += CraftTimelineChoices.tools(available, timeline)
        CraftMotionDecisions.tool(available, timeline)?.let { tools += it }
        tools += CraftCreativeEffects.tools(available, timeline, rawVideoEffects)
        if (has("effects.apply")) {
            val stretches = has("timeline.razor", "effects.remove")
            fun look(id: String, description: String, effect: String, label: String) =
                placed(timeline, id, description, setOf("effects.apply"), ranged = if (!stretches) null else { from, to ->
                    fixed(listOf(CraftProposedEdit(RANGE_EFFECT, buildJsonObject {
                        put("from", from); put("to", to); put("effect", effect)
                    }, "$label · ${clock(timeline, from)} to ${clock(timeline, to)}")))
                }) { chosen ->
                    val missing = chosen.filter { effect !in it.effects }
                    fixed(if (missing.isEmpty()) emptyList() else listOf(CraftProposedEdit("effects.apply", buildJsonObject {
                        put("clips", ids(missing)); put("effect", effect)
                    }, "$label · ${where(timeline, chosen)}")))
                }
            fun tuned(
                id: String, description: String, effect: String, parameter: String, label: String,
                question: String, levels: List<Pair<String, Double>>, signed: Boolean = false,
                /** The engine's value for "no change", when the scale is centred on something other than 0. */
                neutral: Double = 0.0,
            ) = placed(timeline, id, description, setOf("effects.apply", "effects.setParam"), ranged = if (!stretches) null else { from, to ->
                amount(question, levels) { change ->
                    val shown = if (signed && change > 0) "+${change.roundToInt()}" else "${change.roundToInt()}"
                    listOf(CraftProposedEdit(RANGE_EFFECT, buildJsonObject {
                        put("from", from); put("to", to); put("effect", effect); put("param", parameter)
                        put("value", ((neutral + change) * 10).roundToInt() / 10.0)
                    }, "$label $shown · ${clock(timeline, from)} to ${clock(timeline, to)}"))
                }
            }) { chosen ->
                amount(question, levels) { change ->
                    val value = neutral + change
                    val shown = if (signed && change > 0) "+${change.roundToInt()}" else "${change.roundToInt()}"
                    buildList {
                        val missing = chosen.filter { effect !in it.effects }
                        if (missing.isNotEmpty()) add(CraftProposedEdit("effects.apply", buildJsonObject {
                            put("clips", ids(missing)); put("effect", effect)
                        }, shared = true))
                        chosen.forEach { clip ->
                            add(CraftProposedEdit("effects.setParam", buildJsonObject {
                                put("clip", clip.id); put("effect", effect); put("param", parameter); put("value", (value * 10).roundToInt() / 10.0)
                            }, "$label $shown · ${where(timeline, chosen)}"))
                        }
                    }
                }
            }
            val set = has("effects.setParam")
            tools += look("black_white", "Make the picture black and white", "black_white", "Black and white")
            if (set) {
                if (clips.isNotEmpty() && clips.all { it.effectStackKnown && it.effectCount in 0..255 } &&
                    clips.zipWithNext().all { (left, right) -> left.start + left.duration <= right.start }) {
                    tools += filmTool(timeline, stretches && timeline.exactFrameGrid)
                }
                tools += tuned("brightness", "Make the picture brighter or darker", "brightness_contrast", "brightness", "Brightness",
                    "How should the brightness change?",
                    listOf("much darker" to -60.0, "darker" to -35.0, "slightly darker" to -15.0,
                        "slightly brighter" to 15.0, "brighter" to 35.0, "much brighter" to 60.0), signed = true)
                tools += tuned("contrast", "Give the picture more or less contrast", "brightness_contrast", "contrast", "Contrast",
                    "How should the contrast change?",
                    listOf("much less contrast" to -60.0, "less contrast" to -35.0, "slightly less contrast" to -15.0,
                        "slightly more contrast" to 15.0, "more contrast" to 35.0, "much more contrast" to 60.0), signed = true)
                tools += tuned("saturation", "Make the colours more vivid or more muted", "lumetri", "saturation", "Saturation",
                    "How should the colour strength change?",
                    listOf("much less saturated" to -60.0, "less saturated" to -35.0, "slightly less saturated" to -15.0,
                        "slightly more saturated" to 15.0, "more saturated" to 35.0, "much more saturated" to 60.0),
                    signed = true, neutral = 100.0)
                tools += tuned("warmth", "Make the picture warmer (more orange) or cooler (more blue)", "lumetri", "temperature", "Warmth",
                    "How should the colour temperature change?",
                    listOf("much cooler" to -60.0, "cooler" to -35.0, "slightly cooler" to -15.0,
                        "slightly warmer" to 15.0, "warmer" to 35.0, "much warmer" to 60.0), signed = true)
                tools += tuned("vintage", "Give the picture a washed-out vintage film look", "lumetri", "faded_film", "Vintage fade",
                    "How strong should the washed-out look be?", listOf("slight" to 25.0, "clear" to 50.0, "strong" to 80.0))
                tools += tuned("blur", "Blur the picture", "gaussian_blur", "blurriness", "Blur",
                    "How strong should the blur be?",
                    listOf("a very soft blur" to 6.0, "a light blur" to 14.0, "a clear blur" to 30.0, "a heavy blur" to 60.0))
                tools += tuned("sharpen", "Sharpen the picture", "sharpen", "amount", "Sharpen",
                    "How much sharper should it be?", listOf("slightly sharper" to 20.0, "sharper" to 45.0, "much sharper" to 80.0))
                tools += tuned("grain", "Add film grain to the picture", "noise", "amount", "Grain",
                    "How much grain should be added?", listOf("a little grain" to 10.0, "clear grain" to 25.0, "heavy grain" to 45.0))
            }
            tools += look("invert", "Invert the colours, like a film negative", "invert", "Invert colours")
            tools += look("mirror", "Mirror the picture left to right", "horizontal_flip", "Mirror")
            tools += look("upside_down", "Turn the picture upside down", "vertical_flip", "Upside down")
            tools += look("pixelate", "Pixelate the picture into large blocks", "mosaic", "Pixelate")
            tools += look("outline", "Turn the picture into an outline drawing of its edges", "find_edges", "Outline drawing")
        }
        if (has("clip.audioGain") && timeline.audio?.direct != true && clips.any { it.gainTarget != null }) {
            val cuts = has("timeline.razor")
            val loudness = listOf("much quieter" to -12.0, "quieter" to -6.0, "slightly quieter" to -3.0,
                "slightly louder" to 3.0, "louder" to 6.0, "much louder" to 12.0)
            tools += placed(timeline, "volume", "Make the sound louder or quieter", setOf("clip.audioGain"), ranged = if (!cuts) null else { from, to ->
                amount("How should the volume change?", loudness) { db ->
                    val rounded = (db * 2).roundToInt() / 2.0
                    if (rounded == 0.0) emptyList() else listOf(CraftProposedEdit(RANGE_GAIN, buildJsonObject {
                        put("sounds", gainIds(audibleIn(clips, from, to)))
                        put("from", from); put("to", to); put("mode", "adjust"); put("db", rounded)
                    }, "Volume ${if (rounded > 0) "+" else ""}${decimal(rounded)} dB · ${clock(timeline, from)} to ${clock(timeline, to)}"))
                }
            }) { chosen ->
                val audible = chosen.filter { it.gainTarget != null }
                amount("How should the volume change?", loudness) { db ->
                    val rounded = (db * 2).roundToInt() / 2.0
                    if (rounded == 0.0 || audible.isEmpty()) emptyList() else listOf(CraftProposedEdit("clip.audioGain", buildJsonObject {
                        put("clips", gainIds(audible)); put("mode", "adjust"); put("db", rounded)
                    }, "Volume ${if (rounded > 0) "+" else ""}${decimal(rounded)} dB · ${where(timeline, audible)}"))
                }
            }
            tools += placed(timeline, "mute", "Silence the sound completely", setOf("clip.audioGain"), ranged = if (!cuts) null else { from, to ->
                fixed(listOf(CraftProposedEdit(RANGE_GAIN, buildJsonObject {
                    put("sounds", gainIds(audibleIn(clips, from, to)))
                    put("from", from); put("to", to); put("mode", "set"); put("db", -96.0)
                }, "Mute · ${clock(timeline, from)} to ${clock(timeline, to)}")))
            }) { chosen ->
                val audible = chosen.filter { it.gainTarget != null }
                fixed(if (audible.isEmpty()) emptyList() else listOf(CraftProposedEdit("clip.audioGain", buildJsonObject {
                    put("clips", gainIds(audible)); put("mode", "set"); put("db", -96.0)
                }, "Mute · ${where(timeline, audible)}")))
            }
        }
        tools += transitions
        CraftStyledTitles.tool(available, timeline) { window(timeline, it) }?.let { tools += it }
        if (has("graphics.newText")) {
            // A title: the words come from the request, in quotes; the model only picks where.
            fun title(from: Long, seconds: Double): CraftAgentTool {
                val w = timeline.width
                val h = timeline.height
                val size = (h / 13).coerceIn(16, 256)
                fun at(id: String, description: String, y: Double, label: String) = CraftAgentOption(id, description, listOf(
                    CraftProposedEdit("graphics.newText", buildJsonObject {
                        put("text", CraftAgentToolbox.TEXT); put("newClip", true); put("time", from)
                        put("seconds", (seconds * 100).roundToLong() / 100.0); put("track", timeline.videoTracks)
                        put("size", size); put("font", "Inter"); put("fontStyle", "Bold")
                        put("position", buildJsonArray { add((w * .08).roundToInt()); add((h * y).roundToInt()) })
                        put("box", buildJsonArray { add((w * .84).roundToInt()); add((size * 2.6).roundToInt()) })
                    }, "Title “${CraftAgentToolbox.TEXT}” · $label")))
                return CraftAgentTool("title", GROUP, "Add a title: words written over the video", setOf("graphics.newText"),
                    CraftAgentParameter.Choice("Where should the title appear?", listOf(
                        at("bottom", "at the bottom, like a caption", .74, "bottom"),
                        at("middle", "in the middle of the picture", .42, "middle"),
                        at("top", "at the top", .08, "top"),
                    )), text = true)
            }
            val selected = clips.singleOrNull { it.id == timeline.selectedClipId }
            val opening = selected?.start ?: clips.first().start
            val defaultSeconds = minOf(3.0, (selected?.duration ?: (timeline.end - opening)).toDouble() / TICKS_PER_SECOND)
            val plain = title(opening, defaultSeconds)
            tools += CraftAgentTool(plain.id, GROUP, plain.description, plain.commandIds, plain.parameter, text = true, span = "also",
                ranged = { span -> window(timeline, span)?.let { (from, to) -> title(from, (to - from).toDouble() / TICKS_PER_SECOND) } })
        }
        if (has("markers.markIn", "markers.markOut", "sequence.extract")) tools += CraftAgentTool(
            "cut_part", GROUP, "Cut this part out of the video and close the gap",
            setOf("markers.markIn", "markers.markOut", "sequence.extract"), span = "only",
            ranged = { span ->
                window(timeline, span)?.let { (from, to) ->
                    CraftAgentTool("cut_part", GROUP, "Cut this part out of the video", emptySet(), edits = listOf(
                        CraftProposedEdit(RANGE_CUT, buildJsonObject { put("from", from); put("to", to) },
                            "Cut out ${clock(timeline, from)} to ${clock(timeline, to)}")))
                }
            },
        )
        // "The rest in colour" asks for nothing. Without a way to say so the model reaches for
        // the nearest tool; this one has no commands, so choosing it leaves the part alone.
        if (tools.any { it.span == "also" }) tools += CraftAgentTool(
            "as_is", GROUP, "Leave this part as it is, in its original colour", emptySet(), span = "only",
            ranged = { CraftAgentTool("as_is", GROUP, "Leave this part as it is", emptySet()) },
        )
        tools += decisionTools
        if (tools.isEmpty()) return null
        return CraftAgentToolbox(listOf(CraftAgentGroup(GROUP, "Edit the video")), tools, registry)
    }

    /** Returns the effective FilmCraft range for a picture effect that can be adjusted in review. */
    fun reviewRange(
        step: CraftAgentStep,
        timeline: CraftTimeline,
        selectedSteps: List<CraftAgentStep> = listOf(step),
    ): CraftTimelineReviewRange? {
        val range = readReviewRange(step, timeline) ?: return null
        return range.takeIf { selectedSteps.count { it === step } == 1 && reviewConflict(selectedSteps, timeline) == null }
    }

    /** Changes only the boundaries of the captured effect. The app renders this new plan before applying it. */
    fun editReviewRange(
        step: CraftAgentStep,
        timeline: CraftTimeline,
        expected: CraftTimelineReviewRange,
        fromTicks: Long,
        toExclusiveTicks: Long,
        selectedSteps: List<CraftAgentStep> = listOf(step),
    ): CraftTimelineReviewRangeEdit {
        fun blocked(reason: CraftTimelineReviewRangeBlock) = CraftTimelineReviewRangeEdit.Blocked(reason)
        if (readReviewRange(step, timeline) != expected || selectedSteps.count { it === step } != 1) {
            return blocked(CraftTimelineReviewRangeBlock.STALE)
        }
        val bounds = expected.clipStartTicks..expected.clipEndExclusiveTicks
        if (fromTicks !in bounds || toExclusiveTicks !in bounds) return blocked(CraftTimelineReviewRangeBlock.OUTSIDE_CLIP)
        val frame = expected.ticksPerFrame
        if (fromTicks % frame != 0L || toExclusiveTicks % frame != 0L) {
            return blocked(CraftTimelineReviewRangeBlock.FRAME_ALIGNMENT)
        }
        if (toExclusiveTicks - fromTicks < expected.minimumFrames * frame) return blocked(CraftTimelineReviewRangeBlock.TOO_SHORT)
        val from = settleRangeBoundary(fromTicks, timeline)
        val to = settleRangeBoundary(toExclusiveTicks, timeline)
        val label = "${step.label.substringBefore(" · ")} · frames ${from / frame + 1}–${to / frame}"
        val revisedMarker = expected.source.copy(
            parameters = JsonObject(expected.source.parameters + mapOf("from" to JsonPrimitive(from), "to" to JsonPrimitive(to))),
            label = label,
        )
        val revised = CraftAgentStep(step.toolId, label, step.probability, step.confident, listOf(revisedMarker))
        val range = readReviewRange(revised, timeline)?.takeIf { it.clipId == expected.clipId }
            ?: return blocked(CraftTimelineReviewRangeBlock.OUTSIDE_CLIP)
        reviewConflict(selectedSteps.map { if (it === step) revised else it }, timeline)?.let { return blocked(it) }
        return CraftTimelineReviewRangeEdit.Ready(revised, range)
    }

    private fun readReviewRange(step: CraftAgentStep, timeline: CraftTimeline): CraftTimelineReviewRange? {
        val frame = timeline.ticksPerFrame
        if (!timeline.exactFrameGrid || frame !in 1L..Long.MAX_VALUE / RAZOR_MARGIN_FRAMES) return null
        val marker = step.edits.singleOrNull()?.takeIf { it.commandId == RANGE_EFFECT } ?: return null
        if (marker.parameters["fixed"] == JsonPrimitive(true)) return null
        val effect = marker.parameters["effect"] as? JsonPrimitive ?: return null
        if (!effect.isString || effect.content.isBlank()) return null
        val (from, to) = settledRange(marker, timeline) ?: return null
        if (from < 0 || from % frame != 0L || to % frame != 0L || to - from < RAZOR_MARGIN_FRAMES * frame) return null
        val clip = timeline.clips.singleOrNull {
            it.reviewCutsSafe && it.start >= 0 && it.duration > 0 && it.start <= Long.MAX_VALUE - it.duration &&
                from >= it.start && to <= it.start + it.duration
        } ?: return null
        if (clip.start % frame != 0L || clip.duration % frame != 0L) return null
        return CraftTimelineReviewRange(
            timeline.revision,
            clip.id,
            name(clip) ?: "Clip ${timeline.clips.indexOf(clip) + 1}",
            clip.start,
            clip.start + clip.duration,
            frame,
            from,
            to,
            RAZOR_MARGIN_FRAMES,
            timeline.sequenceId,
            marker,
        )
    }

    private fun reviewConflict(
        steps: List<CraftAgentStep>,
        timeline: CraftTimeline,
    ): CraftTimelineReviewRangeBlock? {
        if (steps.any { step -> step.edits.any { it.commandId !in rangeReviewPeers } }) {
            return CraftTimelineReviewRangeBlock.CONFLICTING_STEPS
        }
        val edits = try {
            expandedCommands(steps, timeline)
        } catch (_: IllegalArgumentException) {
            return CraftTimelineReviewRangeBlock.COMMAND_LIMIT
        }
        if (edits.size > MAX_DRAFT_COMMANDS) return CraftTimelineReviewRangeBlock.COMMAND_LIMIT
        val clips = timeline.clips.associateBy { it.id }
        val rightEdges = mutableMapOf<Long, Long>()
        val frame = timeline.ticksPerFrame
        val margin = RAZOR_MARGIN_FRAMES * frame
        // Expansion cuts from right to left, so the previous cut is the current right edge.
        for (edit in edits.filter { it.commandId == "timeline.razor" }) {
            val clipId = edit.longParameter("clip") ?: return CraftTimelineReviewRangeBlock.CUT_MARGIN
            val clip = clips[clipId] ?: return CraftTimelineReviewRangeBlock.CUT_MARGIN
            val time = edit.longParameter("time") ?: return CraftTimelineReviewRangeBlock.CUT_MARGIN
            val right = rightEdges[clip.id] ?: (clip.start + clip.duration)
            if (!clip.reviewCutsSafe || clip.start < 0 || time !in clip.start..right || time % frame != 0L ||
                time - clip.start < margin || right - time < margin) {
                return CraftTimelineReviewRangeBlock.CUT_MARGIN
            }
            rightEdges[clip.id] = time
        }
        return null
    }

    /**
     * The engine commands for the steps a person left switched on. Steps are composed apart, so
     * this is where they meet: an effect two steps need is added once, a clip an earlier step
     * removes is left out of later ones, a speed change keeps a reversal and the other way round,
     * and steps on a stretch of time are turned into cuts and commands on the pieces.
     */
    fun commands(steps: List<CraftAgentStep>, timeline: CraftTimeline): List<CraftProposedEdit> =
        expandedCommands(steps, timeline).also {
            if (steps.any { step -> step.toolId == FILM_LOOK }) {
                require(it.size <= MAX_DRAFT_COMMANDS) { CraftTimelineReviewRangeBlock.COMMAND_LIMIT.message }
            }
        }

    private fun expandedCommands(steps: List<CraftAgentStep>, timeline: CraftTimeline): List<CraftProposedEdit> {
        CraftCreativeEffects.validate(steps, timeline)
        CraftStyledTitles.validate(steps)
        CraftAudioDecisions.validate(steps, timeline)
        validateGainTargets(steps, timeline)
        CraftMotionDecisions.requireCompatible(steps, timeline)
        CraftVideoSpeedTools.validate(steps, timeline)
        CraftTimelineChoices.validate(steps, timeline)
        val all = steps.flatMap { it.edits }
        val ranges = all.filter { it.commandId.startsWith("hearth.range.") }
        val plain = all - ranges.toSet()
        if (ranges.isEmpty()) return joined(plain, timeline)
        // Looks, sound and transitions first, while every clip is still whole; then the stretches;
        // edits that move clips in time last, so the stretches are measured on the video as it is.
        val timing = setOf("edit.rippleDelete", "timeline.trim", "clip.speedDuration")
        val before = joined(plain.filter { it.commandId !in timing }, timeline)
        return before + stretched(ranges, timeline, before) + joined(plain.filter { it.commandId in timing }, timeline)
    }

    /** Keep range edits bound to the same sound clips even when the picture IDs still match. */
    private fun validateGainTargets(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        val controls = steps.filter { it.toolId == "volume" || it.toolId == "mute" }
        if (controls.isEmpty()) return
        val eligible = timeline.clips.mapNotNull { it.gainTarget }.toSet()
        require(controls.all { step ->
            val edit = step.edits.singleOrNull() ?: return@all false
            when (edit.commandId) {
                "clip.audioGain" -> {
                    val ids = edit.parameters["clips"] as? JsonArray ?: return@all false
                    ids.isNotEmpty() && ids.all { (it as? JsonPrimitive)?.longOrNull in eligible }
                }
                RANGE_GAIN -> {
                    val from = edit.longParameter("from") ?: return@all false
                    val to = edit.longParameter("to") ?: return@all false
                    val current = audibleIn(timeline.clips, from, to)
                    current.isNotEmpty() && gainIds(current) == edit.parameters["sounds"] &&
                        canSplitGain(timeline, from, to)
                }
                else -> false
            }
        }) { "Review the current sound selection again." }
    }

    private fun joined(edits: List<CraftProposedEdit>, timeline: CraftTimeline): List<CraftProposedEdit> {
        val removed = HashSet<Long>()
        val ensured = HashSet<Pair<String, Long>>()
        // A warmth/saturation step next to a film preset must not edit an older grade by name.
        val priorGrades = timeline.clips.filter { "lumetri" in it.effects }
            .associate { it.id to it.effectCount }.toMutableMap()
        val freshGrades = mutableMapOf<Long, Int>()
        val speed = timeline.clips.associate { it.id to (it.speed * 100).roundToInt() }.toMutableMap()
        val reverse = timeline.clips.associate { it.id to it.reverse }.toMutableMap()
        val out = mutableListOf<CraftProposedEdit>()
        for (edit in edits) {
            var parameters = edit.parameters
            fun id(value: JsonElement?) = (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val single = id(parameters["clip"])
            if (single != null && single in removed) continue
            var listed = (parameters["clips"] as? JsonArray)?.mapNotNull(::id)?.filterNot { it in removed }
            if (listed != null && listed.isEmpty()) continue
            when (edit.commandId) {
                "edit.rippleDelete" -> removed += listed.orEmpty()
                "effects.apply" -> {
                    if (edit.shared) {
                        val effect = (parameters["effect"] as? JsonPrimitive)?.content.orEmpty()
                        listed = listed.orEmpty().filter { ensured.add(effect to it) }
                        if (listed.isEmpty()) continue
                    }
                    listed.orEmpty().forEach { clip -> priorGrades[clip]?.let { priorGrades[clip] = it + 1 } }
                }
                "effects.setParam" -> if (single != null && single in priorGrades &&
                    parameters["effect"] == JsonPrimitive("lumetri")) {
                    val index = freshGrades.getOrPut(single) {
                        val next = priorGrades.getValue(single)
                        require(next in 0..255) { "This clip cannot accept another grade." }
                        out += CraftProposedEdit("effects.apply", buildJsonObject {
                            put("clips", buildJsonArray { add(single) }); put("effect", "lumetri")
                        }, shared = true)
                        next
                    }
                    parameters = JsonObject(parameters + ("effect" to JsonPrimitive(index)))
                }
                "clip.speedDuration" -> listed?.singleOrNull()?.let { clip ->
                    id(parameters["speed"])?.let { speed[clip] = it.toInt() }
                    (parameters["reverse"] as? JsonPrimitive)?.booleanOrNull?.let { reverse[clip] = it }
                    parameters = JsonObject(parameters + mapOf(
                        "speed" to JsonPrimitive(speed[clip] ?: 100), "reverse" to JsonPrimitive(reverse[clip] ?: false),
                    ))
                }
            }
            if (listed != null) parameters = JsonObject(parameters + ("clips" to JsonArray(listed.map { JsonPrimitive(it) })))
            out += edit.copy(parameters = parameters)
        }
        return out
    }

    private fun CraftProposedEdit.longParameter(key: String): Long? =
        (parameters[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

    private fun clipInside(timeline: CraftTimeline, tick: Long): CraftTimelineClip? =
        timeline.clips.firstOrNull { tick > it.start && tick < it.start + it.duration }

    // A boundary inside the native Razor margin is treated as the clip edge.
    private fun settleRangeBoundary(tick: Long, timeline: CraftTimeline): Long {
        val clip = clipInside(timeline, tick) ?: return tick
        val end = clip.start + clip.duration
        val margin = RAZOR_MARGIN_FRAMES * timeline.ticksPerFrame
        return when {
            tick - clip.start < margin -> clip.start
            end - tick < margin -> end
            else -> tick
        }
    }

    private fun settledRange(edit: CraftProposedEdit, timeline: CraftTimeline): Pair<Long, Long>? {
        val from = settleRangeBoundary(edit.longParameter("from") ?: return null, timeline)
        val to = settleRangeBoundary(edit.longParameter("to") ?: return null, timeline)
        return if (to > from) from to to else null
    }

    /**
     * Commands for the steps that act on a stretch of time. The engine addresses clips, not times,
     * and when it cuts a clip the left piece keeps the clip's id while the right piece is a copy
     * with a new one. So each clip is worked from its last cut to its first: give the clip what the
     * piece to the right of the cut should have, cut, then take it off the left piece again.
     */
    private fun stretched(
        ranges: List<CraftProposedEdit>,
        timeline: CraftTimeline,
        before: List<CraftProposedEdit>,
    ): List<CraftProposedEdit> {
        class Stretch(val from: Long, val to: Long, val edit: CraftProposedEdit)
        val clips = timeline.clips
        val frame = timeline.ticksPerFrame
        val stretches = ranges.mapNotNull { edit ->
            settledRange(edit, timeline)?.let { (from, to) -> Stretch(from, to, edit) }
        }
        val looks = stretches.filter { it.edit.commandId != RANGE_CUT }
        // What each clip carries by now: its own effects and gain, plus what the whole-clip steps added.
        val stack = clips.associate { it.id to it.effectCount }.toMutableMap()
        val gain = clips.mapNotNull { clip -> clip.gainTarget?.let { it to clip.gain } }.toMap().toMutableMap()
        for (edit in before) {
            val listed = (edit.parameters["clips"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }.orEmpty()
            when (edit.commandId) {
                "effects.apply" -> listed.forEach { id -> stack[id]?.let { stack[id] = it + 1 } }
                "clip.audioGain" -> {
                    val db = (edit.parameters["db"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                    val set = (edit.parameters["mode"] as? JsonPrimitive)?.content == "set"
                    listed.forEach { id -> gain[id]?.let { gain[id] = if (set) db else it + db } }
                }
            }
        }
        val out = mutableListOf<CraftProposedEdit>()
        fun one(clip: CraftTimelineClip) = buildJsonArray { add(clip.id) }
        /** Gives [clip] what the stretch asks for and returns the commands that take it off again. */
        fun give(stretch: Stretch, clip: CraftTimelineClip): List<CraftProposedEdit> {
            val wanted = stretch.edit.parameters
            if (stretch.edit.commandId == RANGE_EFFECT) {
                val index = stack.getValue(clip.id)
                if ("look" in wanted) {
                    require(clip.effectStackKnown && index in 0..255) { "This clip cannot accept another film look." }
                    val look = CraftFilmLook.entries.single { it.wireId == wanted.getValue("look").jsonPrimitive.content }
                    val intensity = wanted.getValue("intensity").jsonPrimitive.int
                    out += look.edits(clip.id, index, intensity)
                } else {
                    out += CraftProposedEdit("effects.apply", buildJsonObject { put("clips", one(clip)); put("effect", wanted.getValue("effect")) })
                    // Address the new instance by index. The clip may carry the same effect already.
                    wanted["param"]?.let { parameter ->
                        out += CraftProposedEdit("effects.setParam", buildJsonObject {
                            put("clip", clip.id); put("effect", index); put("param", parameter); put("value", wanted.getValue("value"))
                        })
                    }
                }
                stack[clip.id] = index + 1
                return listOf(CraftProposedEdit("effects.remove", buildJsonObject { put("clip", clip.id); put("index", index) }))
            }
            val sound = clip.gainTarget ?: return emptyList()
            val target = buildJsonArray { add(sound) }
            val db = (wanted.getValue("db") as JsonPrimitive).double
            val set = (wanted.getValue("mode") as JsonPrimitive).content == "set"
            val was = gain.getValue(sound)
            out += CraftProposedEdit("clip.audioGain", buildJsonObject { put("clips", target); put("mode", if (set) "set" else "adjust"); put("db", db) })
            gain[sound] = if (set) db else was + db
            return listOf(CraftProposedEdit("clip.audioGain", buildJsonObject { put("clips", target); put("mode", "set"); put("db", was) }))
        }
        val cuts = looks.flatMap { listOf(it.from, it.to) }.distinct()
            .mapNotNull { point -> clipInside(timeline, point)?.let { point to it } }.sortedByDescending { it.first }
        for ((point, clip) in cuts) {
            val pieceEnd = cuts.filter { it.second === clip && it.first > point }.minOfOrNull { it.first } ?: (clip.start + clip.duration)
            val undo = looks.filter { it.from <= point && it.to >= pieceEnd }.flatMap { give(it, clip) }
            out += CraftProposedEdit("timeline.razor", buildJsonObject { put("time", point); put("clip", clip.id) })
            undo.asReversed().forEach { taken ->
                out += taken
                if (taken.commandId == "effects.remove") stack[clip.id] = stack.getValue(clip.id) - 1
                else gain[requireNotNull(clip.gainTarget)] = (taken.parameters.getValue("db") as JsonPrimitive).double
            }
        }
        // What is left under each clip's id is its first piece.
        for (clip in clips) {
            val pieceEnd = cuts.filter { it.second === clip }.minOfOrNull { it.first } ?: (clip.start + clip.duration)
            looks.filter { it.from <= clip.start && it.to >= pieceEnd }.forEach { give(it, clip) }
        }
        // Cutting a part out moves everything after it, so the latest part goes first.
        stretches.filter { it.edit.commandId == RANGE_CUT }.sortedByDescending { it.from }.forEach { part ->
            out += CraftProposedEdit("markers.markIn", buildJsonObject { put("time", part.from); put("target", "program") })
            // The Out point is the last frame kept in the range.
            out += CraftProposedEdit("markers.markOut", buildJsonObject { put("time", part.to - frame); put("target", "program") })
            out += CraftProposedEdit("sequence.extract", buildJsonObject { })
        }
        return out
    }

    /** A tool that asks which clip the request names; with one clip there is nothing to ask. */
    private fun placed(
        timeline: CraftTimeline,
        id: String,
        description: String,
        commands: Set<String>,
        family: String = id,
        everyClip: Boolean = true,
        span: String? = null,
        /** The same tool on a stretch of time, from and to in ticks. */
        ranged: ((Long, Long) -> Pair<CraftAgentParameter?, List<CraftProposedEdit>>)? = null,
        build: (List<CraftTimelineClip>) -> Pair<CraftAgentParameter?, List<CraftProposedEdit>>,
    ): CraftAgentTool {
        val clips = timeline.clips
        fun bound(chosen: List<CraftTimelineClip>): CraftAgentTool {
            val (parameter, edits) = build(chosen)
            return CraftAgentTool(id, GROUP, description, commands, parameter, edits, family)
        }
        val targets = buildList {
            if (everyClip || clips.size == 1)
                add(CraftAgentTarget("all", "every clip on the current picture track", bound(clips)))
            if (clips.size >= 2) clips.take(ordinals.size).forEachIndexed { index, clip ->
                if ((id == "volume" || id == "mute") && clip.gainTarget == null) return@forEachIndexed
                val last = index == clips.lastIndex
                val middle = clips.size == 3 && index == 1
                add(CraftAgentTarget(
                    "clip${index + 1}",
                    "the ${ordinals[index]}${if (last) " and last" else ""} clip${if (middle) ", in the middle" else ""}" +
                        (if (clip.id == timeline.selectedClipId) ", currently selected" else "") +
                        name(clip)?.let { " ($it)" }.orEmpty(),
                    bound(listOf(clip)),
                ))
            }
            clips.drop(ordinals.size).firstOrNull { it.id == timeline.selectedClipId }?.let {
                add(CraftAgentTarget("selected", "the currently selected picture clip", bound(listOf(it))))
            }
        }
        val shape = targets.first().tool
        return CraftAgentTool(id, GROUP, description, commands, shape.parameter, shape.edits, family,
            targetQuestion = WHICH, targets = targets,
            span = if (ranged != null) "also" else span,
            ranged = ranged?.let { build -> { stretch ->
                window(timeline, stretch)?.let { (from, to) ->
                    if (id == "volume" || id == "mute") {
                        if (audibleIn(clips, from, to).isEmpty() || !canSplitGain(timeline, from, to)) return@let null
                    }
                    if (id == FILM_LOOK) {
                        val count = clips.count { it.start < to && it.start + it.duration > from }
                        if (count !in 1..MAX_FILM_CLIPS ||
                            listOf(from, to).any { clipInside(timeline, it)?.reviewCutsSafe == false }) return@let null
                    }
                    val (parameter, edits) = build(from, to)
                    CraftAgentTool(id, GROUP, description, commands, parameter, edits, family)
                }
            } })
    }

    /** A stretch in ticks on whole frames; null when it is empty or shorter than four frames. */
    private fun window(timeline: CraftTimeline, span: CraftAgentSpan): Pair<Long, Long>? {
        val start = timeline.clips.first().start
        val length = timeline.end - start
        fun ticks(seconds: Double) = (seconds * TICKS_PER_SECOND).roundToLong()
        val (from, to) = span.absoluteTicks?.let { (a, b) ->
            if (a < start || b <= a || b > timeline.end) return null
            a - start to b - start
        } ?: when {
            span.fraction -> (length * span.start).roundToLong() to (length * (span.end ?: 1.0)).roundToLong()
            span.last != null -> length - ticks(span.last) to length
            else -> ticks(span.start) to (span.end?.let(::ticks) ?: length)
        }
        val frame = timeline.ticksPerFrame
        if (frame !in 1..(Long.MAX_VALUE / 4)) return null
        fun snapped(value: Long): Long {
            val clamped = value.coerceIn(0, length)
            val floor = clamped - clamped % frame
            return if (clamped - floor >= frame - frame / 2 && floor <= length - frame) floor + frame else floor
        }
        val a = start + snapped(from)
        val b = start + minOf(snapped(to), length)
        return if (b - a >= 4 * frame) a to b else null
    }

    private fun clock(timeline: CraftTimeline, tick: Long): String {
        val tenths = ((tick - timeline.clips.first().start) * 10.0 / TICKS_PER_SECOND).roundToLong()
        val seconds = tenths / 10
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" + if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    }

    private fun fixed(edits: List<CraftProposedEdit>): Pair<CraftAgentParameter?, List<CraftProposedEdit>> = null to edits

    private fun amount(
        question: String,
        levels: List<Pair<String, Double>>,
        unit: String? = null,
        edits: (Double) -> List<CraftProposedEdit>,
    ): Pair<CraftAgentParameter?, List<CraftProposedEdit>> =
        CraftAgentParameter.Amount(question, levels.map { CraftAgentLevel(it.first, it.second) }, unit, edits) to emptyList()

    private fun audibleIn(clips: List<CraftTimelineClip>, from: Long, to: Long) =
        clips.filter { it.start < to && it.start + it.duration > from && it.gainTarget != null }

    private fun canSplitGain(timeline: CraftTimeline, from: Long, to: Long) = listOf(from, to).all { tick ->
        val inside = clipInside(timeline, tick)
        inside == null || (inside.reviewCutsSafe && inside.gainTarget != null)
    }

    private fun gainIds(clips: List<CraftTimelineClip>) = buildJsonArray { clips.forEach { add(requireNotNull(it.gainTarget)) } }

    private fun ids(clips: List<CraftTimelineClip>) = buildJsonArray { clips.forEach { add(it.id) } }

    private fun where(timeline: CraftTimeline, chosen: List<CraftTimelineClip>): String = when {
        timeline.clips.size == 1 -> "the clip"
        chosen.size == timeline.clips.size -> "every clip"
        else -> chosen.joinToString(", ") { "clip ${timeline.clips.indexOf(it) + 1}" }
    }

    /**
     * A clip's name, when a person would recognise it. Imported media is stored under a generated
     * name; measured on the S22, showing those to the model made it pick the wrong clip in 8 of 32
     * requests, against 1 without any name.
     */
    private fun name(clip: CraftTimelineClip): String? {
        val plain = clip.name.map { if (it.isLetterOrDigit() || it in " ._-") it else ' ' }.joinToString("").trim().take(24)
        val stem = plain.substringBeforeLast('.')
        val generated = stem.length >= 16 && stem.all { it in "0123456789abcdefABCDEF-" }
        return plain.takeUnless { it.isBlank() || generated }
    }

    private fun seconds(ticks: Long): String {
        val value = ticks.toDouble() / TICKS_PER_SECOND
        return if (value >= 10) "${value.roundToInt()} seconds" else "${decimal(value)} seconds"
    }

    private fun decimal(value: Double): String {
        val tenths = kotlin.math.abs((value * 10).roundToLong())
        val sign = if (value < 0 && tenths != 0L) "-" else ""
        return if (tenths % 10 == 0L) "$sign${tenths / 10}" else "$sign${tenths / 10}.${tenths % 10}"
    }
}
