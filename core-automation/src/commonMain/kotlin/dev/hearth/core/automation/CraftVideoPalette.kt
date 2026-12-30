package dev.hearth.core.automation

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.serialization.json.*

/** A bounded menu for local ranking. Only offered alternatives can be previewed. */
enum class VideoEditGroup {
    MOTION, TRANSITIONS, DIRECTIONAL, FADES, SPEED, TRIM, TIMELINE, TITLES, AUDIO, EFFECTS, STACKS, FILTERS, COLOR
}

class VideoEditOption internal constructor(
    val id: String,
    val label: String,
    val description: String,
    internal val toolId: String,
    internal val edits: List<CraftProposedEdit>,
)

/** Local models see a bounded question. Only the exact alternatives in that question resolve to edits. */
class CraftVideoShortlist internal constructor(
    val request: DecisionRequest,
    private val steps: Map<String, CraftAgentStep>,
) {
    fun step(id: String): CraftAgentStep = requireNotNull(steps[id]) { "That edit was not offered." }

    /** Manual choices on an uncertain result still resolve against the original inspected menu. */
    fun alternatives(answer: DecisionResult): List<CraftAgentStep> {
        val result = DecisionProtocol.validate(answer, request)
        if (result.selectedCandidateId != null) return emptyList()
        val ranked = result.ranked.sortedByDescending { it.score }
        if (ranked.first().candidateId == "keep_current") return emptyList()
        return ranked.mapNotNull { steps[it.candidateId] }.take(4)
    }

    /** Resolve only the choice offered for this request. An abstention has no previewable commands. */
    fun review(answer: DecisionResult): CraftAgentPlan {
        val result = DecisionProtocol.validate(answer, request)
        val selected = result.selectedCandidateId?.let(::step)
        return CraftAgentPlan(
            candidate = selected?.let { CraftCandidate(CraftAgentToolbox.PLAN_ID, it.label.take(90), it.edits) },
            steps = listOfNotNull(selected),
            enabledEdits = selected?.edits?.indices?.toSet().orEmpty(),
            passes = 1,
            elapsedMs = result.elapsedMs,
            notes = listOfNotNull(result.abstentionReason),
        )
    }
}

/** Both local runtimes can rank these alternatives, even without a multi-step planner. */
class CraftVideoPalette(val timeline: CraftTimeline, private val toolbox: CraftAgentToolbox) {
    private val selected = timeline.selectedClipId ?: timeline.clips.singleOrNull()?.id
    private val groups = mapOf(
        VideoEditGroup.MOTION to listOf("camera_move"),
        VideoEditGroup.TRANSITIONS to listOf("transition"),
        VideoEditGroup.DIRECTIONAL to listOf("transition"),
        VideoEditGroup.FADES to listOf("fade_in", "fade_out"),
        VideoEditGroup.SPEED to listOf("speed_ramp", "slow_motion", "speed_up", "reverse"),
        VideoEditGroup.TRIM to listOf("trim_start", "trim_end"),
        VideoEditGroup.TIMELINE to CraftTimelineChoices.toolIds,
        VideoEditGroup.TITLES to listOf("title", "styled_title"),
        VideoEditGroup.AUDIO to listOf("audio_mix", "audio_fade", "audio_crossfade", "volume", "mute"),
        VideoEditGroup.EFFECTS to listOf("creative_effect"),
        VideoEditGroup.STACKS to listOf("creative_stack"),
        VideoEditGroup.FILTERS to listOf("outline", "pixelate", "invert", "mirror",
            "upside_down", "blur", "sharpen", "grain"),
        VideoEditGroup.COLOR to listOf("brightness", "contrast", "saturation", "warmth", "vintage", "black_white"),
    )

    private fun bind(source: CraftAgentTool, afterCut: Boolean?): CraftAgentTool? {
        val targets = source.targets
        if (targets.isEmpty()) return source
        if (targets.size == 1 && timeline.clips.size == 1) return targets.single().tool
        val index = timeline.clips.indexOfFirst { it.id == selected }
        if (index < 0) return null
        if (source.id == "transition") {
            if (afterCut != null) {
                val cut = if (afterCut) index + 1 else index
                return targets.firstOrNull { it.id == "cut$cut" }?.tool
            }
            return (targets.firstOrNull { it.id == "cut$index" }
                ?: targets.firstOrNull { it.id == "cut${index + 1}" })?.tool
        }
        return targets.firstOrNull { it.id == "selected" || it.id == "clip${index + 1}" }?.tool
    }

    // Use the existing levels and frame rounding. For a single selected clip use the same
    // regular trim as Cut, so nothing else on this or another track ripples into the gap.
    private fun trimOption(id: String, edits: List<CraftProposedEdit>): VideoEditOption? {
        val clip = trimTarget(timeline) ?: return null
        val edit = edits.singleOrNull() ?: return null
        val start = id == "trim_start"
        val delta = trimDelta(edit, start, clip, timeline.ticksPerFrame) ?: return null
        val frames = abs(delta)
        val millis = (frames * 1000.0 / timeline.framesPerSecond).roundToLong()
        val seconds = "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}".trimEnd('0').trimEnd('.')
        val edge = if (start) "start" else "end"
        val audio = if (clip.sound == null) "" else " · video + audio"
        val label = "Trim ${seconds}s from $edge · $frames ${if (frames == 1L) "frame" else "frames"}$audio"
        val params = buildJsonObject {
            put("clip", clip.id); put("edge", if (start) "in" else "out")
            put("mode", "regular"); put("deltaFrames", delta); put("linked", clip.sound != null)
        }
        return VideoEditOption("$id.${frames}f", label, label, id, listOf(edit.copy(parameters = params, label = label)))
    }

    private fun choices(
        group: VideoEditGroup, extra: Boolean = false, afterCut: Boolean? = null,
    ): List<VideoEditOption> = buildList {
        val ids = groups.getValue(group)
        for (id in if (extra && group == VideoEditGroup.COLOR) ids + "film_look" else ids) {
            val source = toolbox.tools.firstOrNull { it.id == id } ?: continue
            val tool = bind(source, afterCut) ?: continue
            fun choice(key: String, hint: String, edits: List<CraftProposedEdit>) {
                if (edits.isEmpty()) return
                if (id == "transition" && CraftVideoTransitions.isDirectional(key) != (group == VideoEditGroup.DIRECTIONAL)) return
                if (group == VideoEditGroup.TRIM) {
                    trimOption(id, edits)?.let(::add)
                    return
                }
                val label = edits.firstNotNullOfOrNull { it.label } ?: hint
                val clean = label.replace("“${CraftAgentToolbox.TEXT}”", "").replace(CraftAgentToolbox.TEXT, "").trim()
                val description = listOf(clean, hint).distinct().joinToString(". ").take(125)
                add(VideoEditOption("$id.$key", clean, description, id, edits))
            }
            when (val param = tool.parameter) {
                is CraftAgentParameter.Choice -> param.options.forEach { choice(it.id, it.description, it.edits) }
                is CraftAgentParameter.Amount -> {
                    val levels = if (group == VideoEditGroup.COLOR) {
                        if (param.levels.size == 6) param.levels.subList(1, 5)
                        else param.levels.take(2)
                    } else param.levels
                    levels.forEachIndexed { i, level -> choice(i.toString(), level.description, param.edits(level.value)) }
                    // Preserve the grouped menu IDs and its 19-choice cap. A chat shortlist can also
                    // include extreme color levels and a precise one-frame trim on a verified target.
                    if (extra && group == VideoEditGroup.COLOR) {
                        (param.levels - levels.toSet()).forEach { level ->
                            choice("level_${param.levels.indexOf(level)}", level.description, param.edits(level.value))
                        }
                    }
                    if (extra && group == VideoEditGroup.TRIM && trimTarget(timeline) != null)
                        choice("frame", "One frame", param.edits(1.0 / timeline.framesPerSecond))
                }
                null -> choice("apply", tool.description, tool.edits)
            }
        }
    }.distinctBy { it.edits.map { edit -> edit.commandId to edit.parameters } }

    private val options = VideoEditGroup.entries.associateWith { group -> lazy { choices(group) } }
    fun options(group: VideoEditGroup): List<VideoEditOption> = options.getValue(group).value

    fun request(group: VideoEditGroup, project: String, nonce: String, prompt: String, useFrame: Boolean): DecisionRequest {
        val offered = options(group)
        require(offered.size in 1..19 && prompt.length <= 160 && (prompt.isNotBlank() || useFrame))
        return request(group.name.lowercase(), project, nonce, prompt, offered)
    }

    private fun request(
        category: String, project: String, nonce: String, prompt: String, offered: List<VideoEditOption>,
    ) = DecisionRequest(
        requestId = nonce, projectId = project, baseRevision = timeline.revision.toString(),
        instruction = prompt.trim().ifEmpty { "Choose a suitable $category edit for this frame." },
        context = buildJsonObject {
            put("editor", "FilmCraft")
            put("category", category)
            put("clips", timeline.clips.size)
            put("width", timeline.width)
            put("height", timeline.height)
            put("playheadTicks", timeline.playhead)
            put("ticksPerFrame", timeline.ticksPerFrame)
            fun selection(kind: String, start: Long, end: Long) {
                put("clipDurationTicks", end - start)
                put("selectionStartTicks", start)
                put("selectionEndExclusiveTicks", end)
                putJsonObject("ui") { put("editor", "VIDEO"); put("selection", kind) }
            }
            val audio = timeline.audio
            if (audio?.direct == true) {
                selection("ONE_AUDIO_CLIP", audio.start, audio.end)
            } else timeline.clips.singleOrNull { it.id == selected }?.let {
                if (timeline.selectedClipId == null) put("clipDurationTicks", it.duration)
                else {
                    put("target", "selected video clip")
                    selection("ONE_VIDEO_CLIP", it.start, it.start + it.duration)
                }
            }
        },
        candidates = offered.map { DecisionCandidate(it.id, it.description) } +
            DecisionCandidate("keep_current", "Keep the edit unchanged if no option matches"),
    ).validate()

    fun step(group: VideoEditGroup, id: String, title: String): CraftAgentStep =
        step(options(group).single { it.id == id }, title)

    private fun step(option: VideoEditOption, title: String): CraftAgentStep {
        val edits = if (option.toolId in groups.getValue(VideoEditGroup.TITLES)) {
            require(title.isNotBlank() && title.length <= 100 && title.none { it.isISOControl() })
            requireNotNull(toolbox.withText(option.edits, buildJsonObject { put("text", title.trim()) }))
        } else option.edits
        val label = edits.firstNotNullOfOrNull { it.label } ?: option.label
        val step = CraftAgentStep(option.toolId, label, 1.0, true, edits)
        require(CraftVideoTools.commands(listOf(step), timeline).size in 1..128)
        return step
    }

    /**
     * Replace one reviewed visual adjustment with its nearest stronger or gentler setting.
     * Rebuild the input against the current selection first. A model can ask for a direction,
     * never supply an effect, target, time range or numeric value.
     */
    fun refinement(step: CraftAgentStep, stronger: Boolean): CraftAgentStep? {
        if (timeline.soundOnlySelection || timeline.audio?.direct == true) return null
        val clip = timeline.clips.singleOrNull { it.id == selected } ?: return null
        if (!clip.effectStackKnown || clip.effectCount !in 0..255) return null
        val source = toolbox.tools.singleOrNull { it.id == step.toolId } ?: return null
        val tool = bind(source, afterCut = null) ?: return null
        // Display labels can differ for the same preset or an interpolated D3 amount.
        fun matches(expected: List<CraftProposedEdit>) = expected.size == step.edits.size &&
            expected.indices.all { i -> expected[i].copy(label = step.edits[i].label) == step.edits[i] }

        val film = CraftVideoTools.reviewedFilmLook(step)
        if (film != null) {
            val current = CraftVideoTools.filmLookRangeStep(tool, film.look, film.strength)
                ?: return null
            if (!matches(current.edits)) return null
            val stops = 25..200 step 25
            val next = (if (stronger) stops.firstOrNull { it > film.strength }
                else stops.lastOrNull { it < film.strength }) ?: return null
            val revised = CraftVideoTools.filmLookRangeStep(tool, film.look, next)
                ?: return null
            // A film marker is time-bound. Its expansion must affect exactly this picture,
            // with no cuts, even if the timeline has gaps or neighboring clips.
            if (CraftVideoTools.commands(listOf(revised), timeline) != film.look.edits(clip.id, clip.effectCount, next))
                return null
            return CraftAgentStep(step.toolId, revised.label, step.probability, step.confident, revised.edits)
        }

        if (step.toolId !in groups.getValue(VideoEditGroup.COLOR) &&
            step.toolId !in groups.getValue(VideoEditGroup.FILTERS)) return null
        val amount = tool.parameter as? CraftAgentParameter.Amount ?: return null
        fun value(edits: List<CraftProposedEdit>): Double? {
            val setter = edits.singleOrNull { it.commandId == "effects.setParam" } ?: return null
            if (setter.parameters["clip"] != JsonPrimitive(clip.id)) return null
            return (setter.parameters["value"] as? JsonPrimitive)?.takeUnless { it.isString }
                ?.doubleOrNull?.takeIf { it.isFinite() }
        }
        // Infer the engine's neutral point from its own level factory (e.g. saturation is
        // centered at 100). Keep negative changes negative, including interpolated amounts.
        val levels = amount.levels.map { it.value }
        val first = levels.firstOrNull() ?: return null
        val neutral = (value(amount.edits(first)) ?: return null) - first
        val change = (value(step.edits) ?: return null) - neutral
        if (change == 0.0 || change !in levels.min()..levels.max() || !matches(amount.edits(change))) return null
        val next = levels.filter { it * change > 0.0 }
            .filter { if (stronger) abs(it) > abs(change) else abs(it) < abs(change) }
            .minByOrNull { abs(it - change) } ?: return null
        val edits = amount.edits(next)
        // Only the setter's value may differ. Keep the exact setup commands and clip.
        val original = step.edits.last()
        val setter = edits.lastOrNull() ?: return null
        if (original.commandId != "effects.setParam" || edits.dropLast(1) != step.edits.dropLast(1) ||
            setter.copy(label = original.label) != original.copy(
                parameters = JsonObject(original.parameters + ("value" to JsonPrimitive(neutral + next)))
            )) return null
        return CraftAgentStep(step.toolId, setter.label ?: return null, step.probability, step.confident, edits)
    }

    /**
     * A single local chat decision. Start from the same selection-bound choices as the editor.
     * Narrow explicit requests before ranking so an unavailable sound, cut or title cannot turn
     * into a color edit. For a general visual request, spread the budget across distinct tools.
     */
    fun shortlist(project: String, nonce: String, prompt: String, useFrame: Boolean): CraftVideoShortlist? {
        require(prompt.length <= 4096 && (prompt.isNotBlank() || useFrame))
        if (selected == null && timeline.audio?.direct != true) return null
        val quotes = quoted.findAll(prompt).toList()
        val query = quoted.replace(prompt, " ").lowercase()
        val words = terms(query)
        fun has(vararg values: String) = values.any { it in words }
        // A single-clip ranker must not silently retarget a request for another clip.
        val ordinal = timeline.clips.indexOfFirst { it.id == selected } + 1
        if (clipNumber.findAll(query).any { it.groupValues[1].toIntOrNull() != ordinal } ||
            (timeline.clips.size > 1 && allClips.containsMatchIn(query))) return null
        val rolling = has("roll", "crawl") && quotes.isEmpty()
        val title = !rolling && (has("title", "text", "subtitle", "headline", "credits", "caption", "write") ||
            ("lower" in words && "third" in words))
        val text = if (title) {
            val literal = quotes.singleOrNull()?.value?.drop(1)?.dropLast(1)?.trim() ?: return null
            if (literal.isBlank() || literal.length > 100 || literal.any { it.isISOControl() }) return null
            literal
        } else ""
        val requestedGroups = when {
            title || has("export", "delete", "remove", "reorder", "undo", "redo") -> emptySet()
            rolling -> setOf("graphics")
            has("interpolation", "optical", "flicker", "deinterlace", "scene", "scenes", "label", "fit", "fill") ->
                setOf("clip_controls")
            has("marker", "markers", "chapter") -> setOf("markers")
            has("mask", "masks") -> setOf("masks")
            has("loudness", "dialogue", "sfx", "ambience", "exponential") ||
                (has("constant") && has("gain")) -> setOf("sound")
            has("track", "tracks", "rec709", "rec2100", "normalize") -> setOf("sequence")
            has("transition", "dissolve", "wipe", "iris", "morph", "slide") -> when {
                has("before", "incoming") -> setOf("transitions_before")
                has("after", "outgoing") -> setOf("transitions_after")
                else -> setOf("transitions_before", "transitions_after")
            }
            else -> emptySet()
        }
        val live = toolbox.registry.filter { it.group in requestedGroups && !it.requiresSettings }
            .map { VideoEditOption(it.id, it.label, it.label, it.id, listOf(it.edit)) }
        val pool = if (live.isEmpty() || requestedGroups.any { it.startsWith("transitions_") })
            matchingOptions(words, title) + live else live
        // Exact words lift matching options (including late menu entries). Ties rotate through
        // tools, so one large family cannot consume all 19 slots before the model sees the rest.
        val scored = pool.map { option ->
            val label = terms(option.label.substringBefore(" · "))
            val details = terms(option.description)
            option to (2 * label.count { it in words } + details.count { it in words })
        }
        val ordered = scored.sortedByDescending { it.second }.groupBy { it.first.toolId }.values
            .flatMap { family -> family.mapIndexed { index, (option, score) -> Triple(option, score, index) } }
            .sortedWith(compareByDescending<Triple<VideoEditOption, Int, Int>> { it.second }.thenBy { it.third })
        val offered = ordered.take(19).map { it.first }
        if (offered.isEmpty()) return null
        val steps = offered.associate { it.id to step(it, text) }
        val instruction = if (title) quoted.replace(prompt, "the quoted words") else prompt
        return CraftVideoShortlist(request("video", project, nonce, instruction, offered), steps)
    }

    private fun matchingOptions(words: Set<String>, title: Boolean): List<VideoEditOption> {
        fun has(vararg values: String) = values.any { it in words }
        return when {
            title -> options(VideoEditGroup.TITLES)
            has("export", "delete", "remove", "reorder", "undo", "redo") -> emptyList()
            has("trim", "shorten") -> choices(VideoEditGroup.TRIM, extra = true).filter {
                when {
                    has("start", "beginning", "head") -> it.toolId == "trim_start"
                    has("end", "tail") -> it.toolId == "trim_end"
                    else -> true
                }
            }
            has("slip", "split", "razor", "move") && !has("camera", "rgb") -> {
                val tool = when {
                    has("slip") -> "slip_source"
                    has("split", "razor") -> "split_clip"
                    else -> "move_clip"
                }
                options(VideoEditGroup.TIMELINE).filter {
                    it.toolId == tool && when {
                        tool == "split_clip" && has("playhead", "here") ->
                            it.edits.single().parameters["time"] == JsonPrimitive(timeline.playhead)
                        has("earlier") -> it.label.contains("earlier")
                        has("later") -> it.label.contains("later")
                        else -> true
                    }
                }
            }
            has("audio", "sound", "music", "speech", "voice", "gain", "volume", "quieter", "louder",
                "mute", "silence", "ambience", "crossfade") -> options(VideoEditGroup.AUDIO).filter {
                when {
                    has("crossfade") -> it.toolId == "audio_crossfade"
                    has("fade", "fades") -> it.toolId == "audio_fade"
                    has("mute", "silence") -> it.id == "audio_mix.silence" ||
                        (timeline.audio == null && it.toolId == "mute")
                    else -> true
                }
            }
            has("transition", "dissolve", "wipe", "iris", "slide", "dip") -> {
                val after = when {
                    has("after") -> true
                    has("before") -> false
                    else -> null
                }
                choices(VideoEditGroup.TRANSITIONS, afterCut = after) +
                    choices(VideoEditGroup.DIRECTIONAL, afterCut = after)
            }
            has("fade", "fades") && has("in", "out") -> options(VideoEditGroup.FADES).filter {
                (it.toolId == "fade_in" && "in" in words) || (it.toolId == "fade_out" && "out" in words)
            }
            has("camera", "zoom", "pan", "tilt", "push", "sway", "pull") -> {
                val moves = options(VideoEditGroup.MOTION)
                val exact = when {
                    has("pan") && has("left", "right", "up", "down") ->
                        listOf("left", "right", "up", "down").singleOrNull { it in words }?.let { "pan_$it" }
                    has("pan") || has("tilt", "pulse", "twice", "hold", "return", "ease", "eased") -> null
                    has("zoom") && has("in") && has("out") -> "pulse"
                    has("zoom", "pull") && has("out", "back") -> "reveal"
                    has("push", "zoom") && has("slow", "slowly", "gentle", "gently", "subtle") -> "slow_push"
                    else -> null
                }
                if (exact == null) moves else moves.filter { it.id == "camera_move.$exact" }
            }
            has("speed", "ramp", "accelerate", "decelerate", "slower", "faster", "reverse", "backwards") ||
                ("slow" in words && has("motion", "down")) ->
                options(VideoEditGroup.SPEED).filter {
                    when {
                        has("ramp") -> it.toolId == "speed_ramp" && !has("continuous", "smooth")
                        has("reverse", "backwards") -> it.toolId == "reverse"
                        has("slower", "slow", "half") -> it.toolId == "slow_motion"
                        has("faster", "double") -> it.toolId == "speed_up"
                        else -> true
                    }
                }
            has("stack", "stacks") -> options(VideoEditGroup.STACKS)
            (has("preset", "cinematic") || ("film" in words && "look" in words)) &&
                !has("effect", "effects", "filter", "filters") ->
                choices(VideoEditGroup.COLOR, extra = true).filter { it.toolId == "film_look" }
            else -> choices(VideoEditGroup.COLOR, extra = true) + options(VideoEditGroup.EFFECTS) +
                options(VideoEditGroup.STACKS) + options(VideoEditGroup.FILTERS)
        }
    }

    companion object {
        // “Move clip 2 frames later” names a distance, not clip number 2.
        private val clipNumber = Regex("""\bclip\s+#?(\d+)\b(?![.%]|\s*(?:frames?|seconds?|secs?|ms|db)\b)""")
        private val allClips = Regex("""\b(?:every clip|(?:all|both) (?:the )?clips)\b""")
        private val quoted = Regex("""“[^“”]*”|"[^"]*"|'[^']*'""")
        private val separators = Regex("""[^\p{L}\p{N}]+""")
        private val commonWords = setOf("the", "this", "with", "clip", "selected", "video", "and", "to", "from")
        private fun terms(text: String) = text.lowercase().split(separators).filterTo(mutableSetOf()) {
            it.length > 1 && it !in commonWords
        }

        // Speed inspection proves the selected 1× movie source, exposed lane, and (when
        // linked) the exact FilmCraft pair, source bounds and synchronized partner.
        private fun trimTarget(timeline: CraftTimeline): CraftTimelineClip? {
            if (timeline.soundOnlySelection || !timeline.exactFrameGrid || timeline.framesPerSecond !in 1.0..240.0) return null
            val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return null
            val source = clip.speedSource ?: return null
            val frame = timeline.ticksPerFrame
            return clip.takeIf { clip.reviewCutsSafe && clip.sound == source.audio &&
                clip.speed == 1.0 && !clip.reverse && clip.start % frame == 0L &&
                clip.duration % frame == 0L && source.sourceIn % frame == 0L }
        }

        private fun trimDelta(edit: CraftProposedEdit, start: Boolean, clip: CraftTimelineClip, frame: Long): Long? {
            val params = edit.parameters
            if (edit.commandId != "timeline.trim" || params["clip"] != JsonPrimitive(clip.id) ||
                params["edge"] != JsonPrimitive(if (start) "in" else "out")) return null
            val delta = (params["deltaFrames"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
            return delta.takeIf { it in (if (start) 1L..300L else -300L..-1L) && abs(it) < clip.duration / frame }
        }

        /** Committed and draft edge frames for a standalone, non-rippling trim. */
        fun trimTicks(steps: List<CraftAgentStep>, timeline: CraftTimeline): Pair<Long, Long>? {
            val step = steps.singleOrNull() ?: return null
            val start = when (step.toolId) {
                "trim_start" -> true
                "trim_end" -> false
                else -> return null
            }
            val edit = step.edits.singleOrNull() ?: return null
            val clip = trimTarget(timeline) ?: return null
            val params = edit.parameters
            if (params["mode"] != JsonPrimitive("regular") || params["linked"] != JsonPrimitive(clip.sound != null)) return null
            val frame = timeline.ticksPerFrame
            val delta = trimDelta(edit, start, clip, frame) ?: return null
            val before = if (start) clip.start else clip.start + clip.duration - frame
            return before to before + delta * frame
        }
    }
}
