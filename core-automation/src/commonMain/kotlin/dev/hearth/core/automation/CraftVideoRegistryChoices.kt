package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** FilmCraft commands with explicit targets, plus bounded settings from effects.list(detail=true). */
internal object CraftVideoRegistryChoices {
    private val none = JsonObject(emptyMap())
    private val colors = oneOf("#DC3545", "#FF8800", "#FFCC00", "#24A148", "#00AABB", "#3366FF", "#9933CC", "#FFFFFF")

    fun build(
        available: Set<String>, timeline: CraftTimeline, rawEffects: String?, transition: CraftAgentTool?,
    ): List<CraftRegistryChoice> = buildList {
        val rows = effectRows(rawEffects)
        fun choice(
            group: String, id: String, label: String, params: JsonObject = none, controls: JsonObject = none,
            alias: String = id.replace('.', '_'), required: Boolean = false,
            compile: ((JsonObject) -> JsonObject)? = null,
        ) {
            if (id in available) add(CraftRegistryChoice(group, CraftProposedEdit(id, params, label), controls,
                alias = alias, requiresSettings = required, compile = compile))
        }

        timeline.audio?.let { sound ->
            val ids = buildJsonArray { add(sound.clipId) }
            listOf("dialogue", "music", "sfx", "ambience").forEach { role ->
                choice("sound", "essentialSound.setType", "Assign Essential Sound · $role",
                    buildJsonObject { put("clips", ids); put("type", role) }, alias = "sound_$role")
            }
            choice("sound", "essentialSound.autoMatch", "Auto-match loudness · typed audio only, target in LUFS",
                buildJsonObject { put("clips", ids) }, buildJsonObject { put("target", bounded(-60, 0)) })
            if (sound.direct) choice("sound", "clip.remix", "Remix music to a target duration in seconds",
                buildJsonObject { put("clip", sound.clipId) },
                buildJsonObject { put("seconds", bounded(1, 3600)) }, required = true)
            // Reuse the audio planner's exact edge, handle and duration checks.
            val styles = rows.filter { it.string("kind") == "AudioTransition" &&
                it.string("id") in setOf("constant_gain", "exponential_fade") }
            if (styles.isNotEmpty()) for (tool in CraftAudioDecisions.tools(available, timeline)) {
                val choices = (tool.parameter as? CraftAgentParameter.Choice)?.options
                    ?: listOf(CraftAgentOption("apply", tool.description, tool.edits))
                for (option in choices) {
                    val edit = option.edits.singleOrNull()?.takeIf {
                        it.commandId == "sequence.applyAudioTransition" &&
                            it.parameters["effect"] == JsonPrimitive("constant_power")
                    } ?: continue
                    for (style in styles) {
                        val id = style.string("id") ?: continue
                        val name = if (id == "constant_gain") "Constant gain" else "Exponential fade"
                        choice("sound", edit.commandId, "$name · ${option.description}",
                            JsonObject(edit.parameters + ("effect" to JsonPrimitive(id))),
                            alias = "${tool.id}_${option.id}_$id")
                    }
                }
            }
            timeline.audioStack?.let { stack ->
                addAll(effectChoices(available, rows, "Audio", sound.clipId, stack))
            }
        }
        if (timeline.soundOnlySelection || timeline.audio?.direct == true) return@buildList

        choice("sequence", "sequence.addTracks", "Add a video track",
            buildJsonObject { put("video", 1); put("audio", 0) }, buildJsonObject { put("video", bounded(1, 16, true)) },
            "add_video_tracks")
        choice("sequence", "sequence.addTracks", "Add an audio track",
            buildJsonObject { put("video", 0); put("audio", 1) }, buildJsonObject {
                put("audio", bounded(1, 16, true))
                put("audioType", oneOf("standard", "5.1", "adaptive", "mono"))
            }, "add_audio_tracks")
        listOf("rec709", "rec2100-pq", "rec2100-hlg").forEach { space ->
            choice("sequence", "sequence.colorSettings", "Sequence color space · $space",
                buildJsonObject { put("workingSpace", space) },
                buildJsonObject { put("wideGamut", toggle); put("autoToneMap", toggle) }, "space_$space")
        }
        choice("sequence", "sequence.normalizeMixTrack", "Normalize audio mix track · peak in dB",
            buildJsonObject { put("db", -1) }, buildJsonObject { put("db", bounded(-60, 0)) })
        if (timeline.playhead >= 0) {
            val marker = buildJsonObject { put("time", timeline.playhead) }
            val color = buildJsonObject { put("color", colors) }
            choice("markers", "markers.add", "Add a marker at the playhead",
                JsonObject(marker + ("target" to JsonPrimitive("program"))), color)
            choice("markers", "markers.addChapter", "Add chapter marker at the playhead", marker, color)
            choice("markers", "markers.addRange", "Add a range marker at the playhead", marker,
                buildJsonObject { put("color", colors); put("durationFrames", bounded(1, 100000, true)) })
        }

        val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return@buildList
        if (transition != null) {
            val index = timeline.clips.indexOf(clip)
            // Reuse the reviewed cut geometry. No transitions across gaps, locked tracks,
            // occupied cuts or unrelated clips. Shortening the centered span remains safe.
            for ((side, cut) in listOf("before" to index, "after" to index + 1)) {
                val tool = transition.targets.singleOrNull { it.id == "cut$cut" }?.tool ?: continue
                val options = tool.parameter as? CraftAgentParameter.Choice ?: continue
                val edit = options.options.singleOrNull { it.id == "cross_dissolve" }?.edits?.singleOrNull() ?: continue
                val maxFrames = (edit.parameters["frames"] as? JsonPrimitive)?.intOrNull ?: continue
                for (row in rows) {
                    if (row.string("kind") != "VideoTransition") continue
                    val effect = row.string("id")?.takeIf { it.matches(keyPattern) } ?: continue
                    val name = row.string("name")?.takeIf { it.length in 1..95 && it.none(Char::isISOControl) } ?: continue
                    val base = JsonObject(edit.parameters + ("effect" to JsonPrimitive(effect)))
                    val fields = JsonObject(controls(row, null) + mapOf(
                        "frames" to bounded(2, maxFrames, true), "reverse" to toggle))
                    choice("transitions_$side", edit.commandId, "$name transition · $side selected clip",
                        base, fields, "transition_${side}_$effect") { values ->
                        val params = values.filterKeys { it != "frames" && it != "reverse" }
                        buildJsonObject {
                            base.forEach { (key, value) -> put(key, value) }
                            values["frames"]?.let { put("frames", it) }
                            values["reverse"]?.let { put("reverse", it) }
                            if (params.isNotEmpty()) put("params", JsonObject(params))
                        }
                    }
                }
            }
        }
        val target = buildJsonObject { put("clip", clip.id) }
        val clips = buildJsonObject { putJsonArray("clips") { add(clip.id) } }
        fun JsonObject.with(key: String, value: String) = JsonObject(this + (key to JsonPrimitive(value)))
        for ((mode, name) in listOf("frameSampling" to "Frame sampling", "frameBlending" to "Frame blending",
            "opticalFlow" to "Optical flow")) {
            choice("clip_controls", "clip.setTimeInterpolation", "$name · time interpolation",
                clips.with("mode", mode), alias = "interpolation_$mode")
        }
        for ((mode, name) in listOf("alwaysDeinterlace" to "Always deinterlace", "flickerRemoval" to "Remove flicker")) {
            choice("clip_controls", "clip.fieldOptions", "$name · field processing",
                clips.with("processing", mode), buildJsonObject { put("reverseFieldDominance", toggle) }, "field_$mode")
        }
        choice("clip_controls", "clip.fitToFrame", "Fit picture to sequence frame", clips)
        choice("clip_controls", "clip.fillFrame", "Fill sequence frame with picture", clips)
        choice("clip_controls", "edit.label", "Color label selected clip", clips.with("label", "#3366FF"),
            buildJsonObject { put("label", colors) })
        choice("clip_controls", "trim.applyDefaultTransition", "Apply default transitions to selected clip", clips)
        if (clip.sourceType == "Movie" && clip.duration / timeline.ticksPerFrame in 12..18000) {
            for (cut in listOf(true, false)) choice("clip_controls", "clip.sceneEditDetection",
                if (cut) "Detect scenes and cut selected clip" else "Detect scenes and mark scene changes",
                buildJsonObject {
                    put("clips", clips.getValue("clips"))
                    put("applyCuts", cut); put("generateMarkers", !cut); put("wait", true)
                }, buildJsonObject {
                    put("sensitivity", bounded(0, 100))
                    put("minShotFrames", bounded(1, 600, true))
                }, if (cut) "detect_cuts" else "detect_markers")
        }

        if (clip.sourceType == "Graphic" || "graphic_text" in clip.effects) {
            choice("graphics", "graphics.setRoll", "Title roll or horizontal crawl",
                target.with("mode", "roll"), buildJsonObject {
                    put("mode", oneOf("off", "roll", "crawlLeft", "crawlRight"))
                    put("startOffScreen", toggle); put("endOffScreen", toggle)
                    put("easeInFrames", bounded(0, 300, true)); put("easeOutFrames", bounded(0, 300, true))
                })
            if ("graphic_text" in clip.effects) choice("graphics", "graphics.setCharStyle",
                "Style selected title text", target,
                buildJsonObject {
                    put("size", bounded(1, 1000)); put("bold", toggle); put("italic", toggle)
                    put("underline", toggle); put("strikethrough", toggle); put("color", colors)
                    put("stroke", toggle); put("strokeColor", colors); put("strokeWidth", bounded(0, 200))
                    put("caps", oneOf("Normal", "All Caps", "Small Caps"))
                }, required = true) { style -> JsonObject(target + ("style" to style)) }
        }

        if ("opacity" in clip.effects) for (shape in listOf("ellipse", "rectangle")) {
            choice("masks", "masks.add", "Add centered $shape opacity mask",
                target.with("effect", "opacity").with("shape", shape),
                if (shape == "rectangle") buildJsonObject { put("cornerRadius", bounded(0, 1000)) } else none,
                "mask_$shape")
        }
        val stack = clip.effectStack?.takeIf { clip.effectStackKnown && it.size <= 256 } ?: return@buildList
        stack.forEachIndexed { index, value ->
            val effect = value as? JsonObject ?: return@forEachIndexed
            if (effect["enabled"] != JsonPrimitive(true)) return@forEachIndexed
            val count = (effect["masks"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, 32) ?: 0
            for (mask in 0 until count) {
                val selector = buildJsonObject { put("clip", clip.id); put("effect", index); put("mask", mask) }
                val label = "mask ${mask + 1} on effect ${index + 1}"
                choice("masks", "masks.set", "Edit $label", selector, buildJsonObject {
                    put("inverted", toggle); put("feather", bounded(0, 500)); put("opacity", bounded(0, 100))
                    put("expansion", bounded(-500, 500))
                    put("mode", oneOf("none", "add", "subtract", "intersect", "lighten", "darken", "difference"))
                }, "mask_${index}_$mask", required = true)
                if (clip.sourceType == "Movie" && timeline.playhead in clip.start until clip.start + clip.duration) {
                    val params = JsonObject(selector + mapOf("wait" to JsonPrimitive(true), "frames" to JsonPrimitive(30)))
                    choice("masks", "masks.track", "Track $label", params, buildJsonObject {
                        put("direction", oneOf("forward", "backward")); put("frames", bounded(1, 120, true))
                        put("method", oneOf("position", "positionRotation", "positionScaleRotation"))
                    }, "track_mask_${index}_$mask")
                }
            }
        }
        addAll(effectChoices(available, rows, "Video", clip.id, stack))
    }

    private val keyPattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,47}")
    private val dedicated = setOf("graphic_text", "graphic_shape", "motion", "opacity", "time_remap",
        "volume", "channel_volume", "panner", "loudness_radar")
    private val fixedEffects = setOf("black_white", "horizontal_flip", "vertical_flip",
        "fill_left", "fill_right", "invert_a", "swap_channels")
    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

    private fun effectRows(raw: String?): List<JsonObject> {
        if (raw == null || raw.length !in 2..4_194_304) return emptyList()
        val rows = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?.takeIf { it.size <= 2048 } ?: return emptyList()
        return rows.filterIsInstance<JsonObject>().groupBy { it.string("id") }.values.mapNotNull { it.singleOrNull() }
    }

    private fun controls(row: JsonObject, existing: JsonObject?): JsonObject = buildJsonObject {
        val fields = (row["paramInfo"] as? JsonArray)?.takeIf { it.size <= 512 } ?: return@buildJsonObject
        val seen = mutableSetOf<String>()
        for (value in fields) {
            val field = value as? JsonObject ?: continue
            val key = field.string("id")?.takeIf { it.matches(keyPattern) } ?: continue
            if (!seen.add(key)) continue
            if (existing != null) {
                val param = (existing["params"] as? JsonObject)?.get(key) as? JsonObject ?: continue
                if (param["keyframes"] != JsonPrimitive(0)) continue
            }
            when (field.string("type")) {
                "float" -> {
                    val min = field.number("min") ?: continue
                    val max = field.number("max") ?: continue
                    if (min >= -1e6 && max <= 1e6 && min < max) put(key, bounded(min, max))
                }
                "angle" -> put(key, bounded(-360, 360))
                "bool" -> put(key, toggle)
                "color" -> put(key, colors)
                "point" -> put(key, pointControl)
                "choice" -> {
                    val options = (field["options"] as? JsonArray)?.takeIf { it.size in 2..32 } ?: continue
                    val names = options.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                    if (names.size == options.size && names.all { it.length in 1..64 && it.none(Char::isISOControl) })
                        put(key, oneOf(*names.toTypedArray()))
                }
            }
        }
    }

    private fun effectChoices(
        available: Set<String>, rows: List<JsonObject>, kind: String, clip: Long, stack: JsonArray,
    ): List<CraftRegistryChoice> = buildList {
        if ("effects.setParam" !in available || stack.size > 256) return@buildList
        val active = stack.filterIsInstance<JsonObject>()
        if (active.size != stack.size || active.any { it.string("effect").isNullOrBlank() }) return@buildList
        for (row in rows) {
            val id = row.string("id")?.takeIf { it.matches(keyPattern) && it !in dedicated } ?: continue
            val name = row.string("name")?.takeIf { it.length in 1..90 && it.none(Char::isISOControl) } ?: continue
            if (row.string("kind") != kind) continue
            val matched = active.indices.filter { active[it].string("effect") == id }
            val create = matched.isEmpty()
            if (create && (stack.size >= 256 || "effects.apply" !in available)) continue
            for (index in matched.ifEmpty { listOf(stack.size) }) {
                val instance = active.getOrNull(index)
                if (instance != null && instance["enabled"] != JsonPrimitive(true)) continue
                val controls = controls(row, instance)
                val action = if (create) "Add $name" else "Edit $name · effect ${index + 1}"
                val apply = CraftProposedEdit("effects.apply", buildJsonObject {
                    putJsonArray("clips") { add(clip) }
                    put("effect", id)
                }, action)
                val base = if (create) apply else CraftProposedEdit("effects.setParam", none, action)
                val group = "${kind.lowercase()}_effects"
                if (controls.isEmpty()) {
                    if (create && id in fixedEffects)
                        add(CraftRegistryChoice(group, apply, alias = "${group}_${id}_$index"))
                    continue
                }
                add(CraftRegistryChoice(group, base, controls, alias = "${group}_${id}_$index",
                    requiresSettings = true, commandIds = setOf(base.commandId, "effects.setParam"), expand = { settings ->
                        buildList {
                            if (create) add(apply)
                            settings.forEach { (key, value) ->
                                add(CraftProposedEdit("effects.setParam", buildJsonObject {
                                    put("clip", clip); put("effect", index); put("param", key); put("value", value)
                                }, action))
                            }
                        }
                    }))
            }
        }
    }
}
