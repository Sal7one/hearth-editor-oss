package dev.hearth.core.automation

import kotlinx.serialization.json.*

private const val VIDEO_TICKS_PER_SECOND = 254_016_000_000L
// FilmCraft's Tick::MAX, used by set_speed_group's room and no-neighbour bounds.
private const val VIDEO_TICK_MAX = Long.MAX_VALUE / 4

/** Immutable, app-inspected timeline facts. No source paths or model-produced parameters. */
data class CraftVideoAgentContext(
    val sequenceId: String,
    val trackId: String,
    val clipId: String,
    val itemId: String,
    val start: Long,
    val duration: Long,
    val playhead: Long,
    val ticksPerFrame: Long,
    val allowHalfSpeed: Boolean,
    val allowDoubleSpeed: Boolean,
    val revision: String,
    val contextToken: String,
    /** False when native effect inspection is missing, malformed, or already has the effect. */
    val allowBlackWhite: Boolean = false,
    val allowInvert: Boolean = false,
    val linked: Boolean = false,
    val reviewFrame: Long = playhead,
    /** An appended effect can be addressed by this index when the entire native stack was inspected. */
    val newEffectIndex: Int? = null,
)

/** Proposed timeline geometry for review; it does not assert a native render or commit. */
data class CraftVideoAgentSpan(val start: Long, val duration: Long)
data class CraftVideoAgentReview(
    val candidateId: String,
    val before: CraftVideoAgentSpan,
    val proposed: List<CraftVideoAgentSpan>,
)

sealed interface CraftVideoAgentInspection {
    data class Ready(val context: CraftVideoAgentContext) : CraftVideoAgentInspection
    data class Blocked(val reason: String) : CraftVideoAgentInspection
}

sealed interface CraftVideoAgentPlan {
    class Ready internal constructor(
        val context: CraftVideoAgentContext,
        val offer: CraftOffer,
        val candidates: List<CraftCandidate>,
        internal val projectId: String,
        internal val sessionId: String,
        internal val engineBuild: String,
    ) : CraftVideoAgentPlan
    data class Blocked(val reason: String) : CraftVideoAgentPlan
}

/**
 * App-owned proposals for the inspected native timeline. This contains no model, editor engine,
 * storage or execution. The adapter must re-inspect and serialize preview/Apply with native edits.
 */
object CraftVideoAgent {
    /** Used both to prepare the ranking request and to validate the exact commands at Apply. */
    val policy: CraftAutomationPolicy
        get() = CraftAutomationPolicy(setOf(
            "timeline.razor", "timeline.trim", "clip.speedDuration", "effects.apply", "effects.setParam",
        ))

    /** Select one picture target. Its linked audio may also be selected for picture-only effects. */
    fun inspect(raw: String): CraftVideoAgentInspection {
        if (raw.length > 1024 * 1024 || raw.encodeToByteArray().size > 1024 * 1024)
            return CraftVideoAgentInspection.Blocked("Video inspection is too large")
        return runCatching {
            val root = Json.parseToJsonElement(raw).jsonObject
            fun number(obj: JsonObject, name: String): Long {
                val value = obj[name] as? JsonPrimitive ?: error("Missing $name")
                require(!value.isString)
                return requireNotNull(value.longOrNull)
            }
            fun flag(obj: JsonObject, name: String): Boolean {
                val value = obj[name] as? JsonPrimitive ?: error("Missing $name")
                require(!value.isString)
                return requireNotNull(value.booleanOrNull)
            }
            fun id(value: JsonElement?): String {
                val item = value as? JsonPrimitive ?: error("Missing ID")
                require(!item.isString)
                val n = requireNotNull(item.longOrNull)
                require(n > 0)
                return n.toString()
            }
            fun absentOrId(value: JsonElement?): String? =
                if (value is JsonNull) null else id(value)

            val revisionValue = root["revision"] as? JsonPrimitive ?: error("Missing revision")
            require(!revisionValue.isString && revisionValue.content.toULongOrNull() != null)
            val revision = revisionValue.content
            val sequence = root["sequence"] as? JsonObject ?: error("Missing sequence")
            val sequenceId = id(sequence["id"])
            require(id(root["activeSequence"]) == sequenceId)
            val selection = sequence["selection"] as? JsonArray ?: error("Missing selection")
            require(selection.size in 1..128)
            val selectedIds = selection.map(::id).toSet()
            require(selectedIds.size == selection.size)
            val transitionSelection = sequence["transitionSelection"] as? JsonArray ?: error("Missing transition selection")
            require(transitionSelection.isEmpty() && sequence["gapSelection"] is JsonNull)
            val settings = sequence["settings"] as? JsonObject ?: error("Missing settings")
            val rate = settings["frame_rate"] as? JsonObject ?: error("Missing frame rate")
            val num = number(rate, "num")
            val den = number(rate, "den")
            require(num in 1L..2_400_000L && den in 1L..10_000L && num >= den && num <= 240 * den)
            val numerator = VIDEO_TICKS_PER_SECOND * den
            require(numerator % num == 0L)
            val frame = numerator / num
            require(frame > 0 && frame <= Long.MAX_VALUE / 2)
            val playhead = number(sequence, "playhead")
            val sequenceDuration = number(sequence, "duration")
            require(playhead >= 0 && sequenceDuration > 0 && playhead <= sequenceDuration && playhead % frame == 0L)

            val video = sequence["video"] as? JsonArray ?: error("Missing video tracks")
            val audio = sequence["audio"] as? JsonArray ?: error("Missing audio tracks")
            require(video.size + audio.size in 1..128)
            var selected: CraftVideoAgentContext? = null
            val audioLinks = mutableMapOf<String, JsonElement?>()
            var pictureLink: JsonElement? = null
            var totalItems = 0
            (video.map { true to it } + audio.map { false to it }).forEach { (isVideo, entry) ->
                val track = entry as? JsonObject ?: error("Invalid track")
                val trackId = id(track["id"])
                val items = track["items"] as? JsonArray ?: error("Missing track items")
                totalItems += items.size
                require(totalItems <= 4096)
                var previousEnd = 0L
                items.forEachIndexed { index, element ->
                    val clip = element as? JsonObject ?: error("Invalid clip")
                    val clipId = id(clip["clip"])
                    val start = number(clip, "start")
                    val duration = number(clip, "duration")
                    require(start >= 0 && duration > 0 && start <= Long.MAX_VALUE - duration)
                    val end = start + duration
                    require(end <= sequenceDuration && start >= previousEnd)
                    previousEnd = end
                    if (clipId in selectedIds && !isVideo) {
                        require(!audioLinks.containsKey(clipId))
                        audioLinks[clipId] = clip["link"]
                    }
                    if (clipId in selectedIds && isVideo) {
                        require(selected == null && flag(track, "enabled") && !flag(track, "locked"))
                        require(flag(clip, "enabled") && clip.containsKey("link"))
                        val link = clip.getValue("link")
                        pictureLink = link
                        val linked = link !is JsonNull
                        if (linked) id(link)
                        // Preserve one complete sequence frame on both sides of any edit.
                        require(start % frame == 0L && duration % frame == 0L)
                        val reviewFrame = playhead.coerceIn(start, end - frame)
                        val transitions = track["transitions"] as? JsonArray ?: error("Missing transitions")
                        transitions.forEach { t ->
                            val transition = t as? JsonObject ?: error("Invalid transition")
                            require(transition.containsKey("from") && transition.containsKey("to"))
                            require(absentOrId(transition["from"]) != clipId && absentOrId(transition["to"]) != clipId)
                            val transitionStart = number(transition, "start")
                            val transitionDuration = number(transition, "duration")
                            require(transitionStart >= 0 && transitionDuration > 0 &&
                                transitionStart <= Long.MAX_VALUE - transitionDuration)
                            require(transitionStart >= end || transitionStart + transitionDuration <= start)
                        }
                        val itemId = id(clip["item"])
                        // FilmCraft derives the new duration from source span using f64 and clamps
                        // against the following clip. Offer fixed speed edits only when that exact
                        // result is provable, no clip effects/fades or transitions are altered,
                        // and the current review frame stays inside the faster clip.
                        val speed = (clip["speed"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
                        val reverse = (clip["reverse"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                        val effects = clip["effects"] as? JsonArray
                        val effectIds = effects?.takeIf { it.size < 256 }?.let { values ->
                            values.mapNotNull { element ->
                                val effect = element as? JsonObject ?: return@mapNotNull null
                                (effect["effect"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                                    ?.takeIf { it.isNotBlank() && it.length <= 256 }
                            }.takeIf { it.size == values.size }
                        }
                        // Add a fresh standard effect; never address an existing or animated
                        // instance with FilmCraft's first-matching string selector.
                        // Effects target the image explicitly. Timing changes remain unlinked;
                        // the current trim/projection contract doesn't cover the linked group.
                        val newEffectIndex = effectIds?.size
                        val canBlackWhite = effectIds != null && "black_white" !in effectIds
                        val canInvert = effectIds != null && "invert" !in effectIds
                        require(playhead in start until end || newEffectIndex != null)
                        val sourceIn = (clip["sourceIn"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                        val sourceOut = (clip["sourceOut"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                        val nextStart = items.getOrNull(index + 1)?.let {
                            number(it as? JsonObject ?: error("Invalid following clip"), "start")
                        } ?: VIDEO_TICK_MAX
                        val speedSafe = !linked && playhead in start until end &&
                            speed == 1.0 && reverse == false && effects?.isEmpty() == true &&
                            transitions.isEmpty() && sourceIn != null && sourceIn >= 0 &&
                            sourceIn <= Long.MAX_VALUE - duration && sourceOut == sourceIn + duration &&
                            duration <= 9_007_199_254_740_992L && start <= VIDEO_TICK_MAX
                        val canHalf = speedSafe && duration <= (VIDEO_TICK_MAX - start) / 2 &&
                            start + duration * 2 <= nextStart
                        val canDouble = speedSafe && duration / frame % 2L == 0L &&
                            duration >= frame * 2 && duration / 2 <= VIDEO_TICK_MAX - start &&
                            playhead < start + duration / 2
                        val token = "filmcraft:v3:$sequenceId:$trackId:$clipId:$itemId:$start:$duration:$playhead:$frame:" +
                            "$sourceIn:$sourceOut:$speed:$reverse:$newEffectIndex:${transitions.size}:$nextStart:$canHalf:$canDouble:$canBlackWhite:$canInvert:$link"
                        selected = CraftVideoAgentContext(sequenceId, trackId, clipId, itemId, start, duration, playhead,
                            frame, canHalf, canDouble, revision, token, canBlackWhite, canInvert, linked, reviewFrame,
                            newEffectIndex)
                    }
                }
            }
            val context = requireNotNull(selected)
            require(audioLinks.keys + context.clipId == selectedIds)
            require(audioLinks.isEmpty() || (context.linked && audioLinks.values.all { it == pictureLink }))
            require(!context.linked || context.newEffectIndex != null)
            val rootBin = root["root"] as? JsonObject ?: error("Missing project bin")
            var binEntries = 0
            val itemTypes = mutableListOf<String>()
            fun visit(bin: JsonObject, depth: Int) {
                require(depth <= 32)
                val children = bin["children"] as? JsonArray ?: error("Missing bin children")
                children.forEach { entry ->
                    require(++binEntries <= 4096)
                    val obj = entry as? JsonObject ?: error("Invalid bin entry")
                    if (obj.containsKey("item")) {
                        if (id(obj["item"]) == context.itemId) {
                            val type = obj["type"] as? JsonPrimitive ?: error("Missing media type")
                            require(type.isString)
                            itemTypes += type.content
                        }
                    } else {
                        val child = (obj["bin"] as? JsonObject)
                            ?: obj.takeIf { it["children"] is JsonArray }
                            ?: error("Invalid bin")
                        visit(child, depth + 1)
                    }
                }
            }
            visit(rootBin, 0)
            require(itemTypes == listOf("Movie"))
            CraftVideoAgentInspection.Ready(context)
        }.getOrElse {
            CraftVideoAgentInspection.Blocked(
                "Select one enabled video clip on an unlocked track with frame-aligned boundaries and no attached transition."
            )
        }
    }

    /** Offer only fixed app-generated actions supported by the current registry. */
    fun prepare(
        requestId: String,
        instruction: String,
        catalog: CraftCatalog,
        nativeInspectJson: String,
        uiContext: JsonObject? = null,
    ): CraftVideoAgentPlan {
        val inspected = inspect(nativeInspectJson)
        if (inspected !is CraftVideoAgentInspection.Ready)
            return CraftVideoAgentPlan.Blocked((inspected as CraftVideoAgentInspection.Blocked).reason)
        val context = inspected.context
        if (catalog.backend != CraftBackend.VIDEO || catalog.revision != context.revision ||
            catalog.contextToken != context.contextToken)
            return CraftVideoAgentPlan.Blocked("The timeline or selected clip changed; request a new suggestion.")
        val permitted = policy
        val available = catalog.capabilities.filter {
            it.id in permitted.allowedCommandIds && it.enabled && it.journal && it.previewable
        }.map { it.id }.toSet()
        val clip = context.clipId.toLong()
        val frame = context.ticksPerFrame
        val candidates = mutableListOf<CraftCandidate>()
        val end = context.start + context.duration
        // The Android adapter requires two full frames on each side of a cut.
        val canSplit = !context.linked && context.duration >= 4 * frame &&
            context.playhead >= context.start + 2 * frame && context.playhead <= end - 2 * frame
        if (canSplit && "timeline.razor" in available) {
            candidates += CraftCandidate(
                "video.split.playhead", "Split the selected video clip at the current playhead",
                listOf(CraftProposedEdit("timeline.razor", buildJsonObject {
                    put("clip", clip); put("time", context.playhead)
                })),
            )
        }
        if (!context.linked && "timeline.trim" in available && context.playhead in context.start until end &&
            context.duration >= 2 * frame) {
            listOf("start" to ("in" to 1), "end" to ("out" to -1)).forEach { (label, change) ->
                candidates += CraftCandidate(
                    "video.trim.$label.one_frame", "Trim one frame from the $label of the selected video clip",
                    listOf(CraftProposedEdit("timeline.trim", buildJsonObject {
                        put("clip", clip); put("edge", change.first); put("mode", "regular")
                        put("deltaFrames", change.second); put("linked", false)
                    })),
                )
            }
        }
        if ("clip.speedDuration" in available) {
            listOf(
                Triple(context.allowHalfSpeed, 50, "video.speed.half"),
                Triple(context.allowDoubleSpeed, 200, "video.speed.double"),
            ).forEach { (allowed, speed, candidateId) ->
                if (allowed) candidates += CraftCandidate(
                    candidateId,
                    if (speed == 50) "Slow the selected clip to 0.5× without moving other clips"
                    else "Speed the selected clip to 2× without moving other clips",
                    listOf(CraftProposedEdit("clip.speedDuration", buildJsonObject {
                        put("clips", buildJsonArray { add(clip) })
                        put("speed", speed); put("reverse", false); put("ripple", false)
                    })),
                )
            }
        }
        if ("effects.apply" in available) {
            val index = context.newEffectIndex
            if (index != null && "effects.setParam" in available) {
                // One candidate per look. Models rank the intent, never individual native setters.
                for (look in CraftFilmLook.entries) {
                    candidates += CraftCandidate(
                        "video.look.${look.wireId}", "${look.label} — ${look.description}", look.edits(clip, index),
                    )
                }
            }
            listOf(
                Triple(context.allowBlackWhite, "black_white", "video.effect.black_white"),
                Triple(context.allowInvert, "invert", "video.effect.invert"),
            ).forEach { (allowed, effect, candidateId) ->
                if (allowed) candidates += CraftCandidate(
                    candidateId,
                    if (effect == "black_white") "Add black and white to the entire selected video clip"
                    else "Add full RGB color inversion to the entire selected video clip",
                    listOf(CraftProposedEdit("effects.apply", buildJsonObject {
                        put("clips", buildJsonArray { add(clip) }); put("effect", effect)
                    })),
                )
            }
        }
        // FilmCraft's razor clones the pre-cut TrackItem. Apply the app-owned effect first,
        // then split that same unlinked clip, so both resulting pieces inherit the effect.
        if (canSplit && "effects.apply" in available && "timeline.razor" in available) {
            listOf(
                Triple(context.allowBlackWhite, "black_white", "video.effect_split.black_white"),
                Triple(context.allowInvert, "invert", "video.effect_split.invert"),
            ).forEach { (allowed, effect, candidateId) ->
                if (allowed) candidates += CraftCandidate(
                    candidateId,
                    if (effect == "black_white") "Make the selected clip black and white, then split at the playhead; both pieces keep the effect"
                    else "Invert the selected clip's colors, then split at the playhead; both pieces keep the effect",
                    listOf(
                        CraftProposedEdit("effects.apply", buildJsonObject {
                            put("clips", buildJsonArray { add(clip) }); put("effect", effect)
                        }),
                        CraftProposedEdit("timeline.razor", buildJsonObject {
                            put("clip", clip); put("time", context.playhead)
                        }),
                    ),
                )
            }
        }
        if (candidates.isEmpty()) return CraftVideoAgentPlan.Blocked("No supported video candidates are available for this selection.")
        return runCatching {
            val offer = CraftOffer.prepare(
                requestId, instruction,
                buildJsonObject {
                    put("clipDurationTicks", context.duration)
                    put("playheadTicks", context.playhead)
                    put("ticksPerFrame", context.ticksPerFrame)
                    craftDecisionUiContext(uiContext)?.let { put("ui", it) }
                },
                catalog, permitted, candidates,
            )
            CraftVideoAgentPlan.Ready(
                context, offer, candidates.toList(), catalog.projectId, catalog.sessionId, catalog.engineBuild
            )
        }.getOrElse { CraftVideoAgentPlan.Blocked(it.message ?: "Could not prepare the video suggestion") }
    }

    /** Re-inspect immediately before rendering and again before reviewed Apply. */
    fun contextIsCurrent(plan: CraftVideoAgentPlan.Ready, raw: String, catalog: CraftCatalog): Boolean {
        val inspected = inspect(raw) as? CraftVideoAgentInspection.Ready ?: return false
        if (runCatching { catalog.validate() }.isFailure) return false
        val expected = plan.context
        return catalog.backend == CraftBackend.VIDEO && catalog.projectId == plan.projectId &&
            catalog.sessionId == plan.sessionId && catalog.engineBuild == plan.engineBuild &&
            catalog.revision == expected.revision && catalog.contextToken == expected.contextToken &&
            inspected.context == expected
    }

    /** Show the proposed boundaries as well as rendering; a cut may not change the current frame. */
    fun review(
        plan: CraftVideoAgentPlan.Ready,
        candidateId: String,
        enabledSteps: Set<Int>? = null,
    ): CraftVideoAgentReview? {
        val candidate = plan.candidates.firstOrNull { it.id == candidateId } ?: return null
        val steps = enabledSteps ?: candidate.edits.indices.toSet()
        require(steps.isNotEmpty() && steps.all { it in candidate.edits.indices })
        val c = plan.context
        val before = CraftVideoAgentSpan(c.start, c.duration)
        val after = if (CraftFilmLook.candidate(candidateId) != null) {
            // A standalone setter could address the wrong instance. Only review a whole preset.
            if (steps.size != candidate.edits.size) return null
            listOf(before)
        } else if (steps.all { candidate.edits[it].commandId == "effects.apply" }) listOf(before)
        else when (candidateId) {
            "video.split.playhead", "video.effect_split.black_white", "video.effect_split.invert" -> listOf(
                CraftVideoAgentSpan(c.start, c.playhead - c.start),
                CraftVideoAgentSpan(c.playhead, c.start + c.duration - c.playhead),
            )
            "video.trim.start.one_frame" -> listOf(CraftVideoAgentSpan(c.start + c.ticksPerFrame, c.duration - c.ticksPerFrame))
            "video.trim.end.one_frame" -> listOf(CraftVideoAgentSpan(c.start, c.duration - c.ticksPerFrame))
            "video.speed.half" -> listOf(CraftVideoAgentSpan(c.start, c.duration * 2))
            "video.speed.double" -> listOf(CraftVideoAgentSpan(c.start, c.duration / 2))
            else -> return null
        }
        return CraftVideoAgentReview(candidateId, before, after)
    }
}
