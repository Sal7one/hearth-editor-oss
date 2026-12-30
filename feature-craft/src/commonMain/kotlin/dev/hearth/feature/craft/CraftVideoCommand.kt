package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** Parameter editors for FilmCraft's journalled commands. Availability always comes from the live registry. */
internal enum class VideoTarget { SEQUENCE, VIDEO, AUDIO, GRAPHIC, CLIP }
internal enum class VideoInput { INTEGER, OPTION, BOOLEAN, TEXT, COLOR, ID }

internal data class VideoField(
    val key: String,
    val label: String,
    val initial: String,
    val kind: VideoInput,
    val range: IntRange? = null,
    val choices: List<String> = emptyList(),
) {
    fun parse(raw: String): JsonPrimitive? = when (kind) {
        VideoInput.INTEGER -> raw.toIntOrNull()?.takeIf { it in requireNotNull(range) }?.let(::JsonPrimitive)
        VideoInput.BOOLEAN -> raw.toBooleanStrictOrNull()?.let(::JsonPrimitive)
        VideoInput.OPTION -> raw.takeIf { it in choices }?.let(::JsonPrimitive)
        VideoInput.TEXT -> raw.takeIf { it.length <= 512 && '\u0000' !in it }?.let(::JsonPrimitive)
        VideoInput.COLOR -> raw.takeIf { Regex("#[a-fA-F0-9]{6}").matches(it) }?.let(::JsonPrimitive)
        VideoInput.ID -> raw.toLongOrNull()?.takeIf { it > 0 }?.let(::JsonPrimitive)
    }
}

private fun count(key: String, label: String, value: Int, range: IntRange) =
    VideoField(key, label, value.toString(), VideoInput.INTEGER, range)
private fun flag(key: String, label: String, initial: Boolean = false) =
    VideoField(key, label, initial.toString(), VideoInput.BOOLEAN)
private fun entry(key: String, label: String) = VideoField(key, label, "", VideoInput.TEXT)
private fun color(key: String, label: String, initial: String) = VideoField(key, label, initial, VideoInput.COLOR)
private fun choice(key: String, label: String, values: String): VideoField {
    val choices = values.split('|')
    return VideoField(key, label, choices.first(), VideoInput.OPTION, choices = choices)
}

internal data class VideoCommand(
    val id: String,
    val target: VideoTarget,
    val fields: List<VideoField>,
    val many: Boolean,
    val atPlayhead: Boolean,
) {
    fun clip(state: CraftWorkspaceState): CraftClip? =
        state.clips.singleOrNull { it.selected }?.takeIf { clip ->
            clip.id.toLongOrNull()?.let { it > 0 } == true && clip.trackLocked != true &&
                when (target) {
                    VideoTarget.AUDIO -> clip.track.startsWith("A")
                    VideoTarget.GRAPHIC, VideoTarget.VIDEO -> clip.track.startsWith("V")
                    VideoTarget.CLIP -> clip.track.startsWith("A") || clip.track.startsWith("V")
                    VideoTarget.SEQUENCE -> false
                }
        }

    /** Build one explicit, immutable request only when Preview is pressed. Never reuse a previous target. */
    fun parameters(state: CraftWorkspaceState, changes: Map<String, String>): JsonObject? {
        if (state.photo || state.time < 0 || !state.timelineSeekReady || state.playing || state.busy ||
            state.previewBusy || state.exportActive || state.gainAuditionActive || state.draftCount != 0 ||
            state.stagedTools.isNotEmpty() || state.selectedTool != id ||
            state.tools.none { it.id == id && it.enabled && it.previewable }
        ) return null
        val args = mutableMapOf<String, JsonElement>()
        if (target != VideoTarget.SEQUENCE) {
            val selected = clip(state) ?: return null
            val clipId = JsonPrimitive(selected.id.toLong())
            if (many) args["clips"] = JsonArray(listOf(clipId)) else args["clip"] = clipId
        }
        if (atPlayhead) args["time"] = JsonPrimitive(state.time)
        for (field in fields) {
            val raw = changes[field.key] ?: field.initial
            if (field.kind == VideoInput.TEXT && raw.isBlank()) {
                if (field.key == "text" || id == "essentialSound.savePreset") return null
                continue
            }
            args[field.key] = field.parse(raw) ?: return null
        }
        fun number(key: String) = args.getValue(key).jsonPrimitive.int
        fun pair(key: String, x: String, y: String) {
            args[key] = JsonArray(listOf(args.getValue(x), args.getValue(y)))
            args.remove(x)
            args.remove(y)
        }
        fun nest(key: String, keys: List<String>) {
            args[key] = JsonObject(keys.associateWith { args.getValue(it) })
            keys.forEach(args::remove)
        }
        // UI numbers for layers, masks and vertices start at one. FilmCraft indexes from zero.
        for (key in listOf("layer", "mask", "vertex", "after")) {
            if (key in args) args[key] = JsonPrimitive(number(key) - 1)
        }
        if ("width" in args) pair("size", "width", "height")
        if ("dx" in args) pair("delta", "dx", "dy")
        if (id.startsWith("masks.")) args["effect"] = JsonPrimitive("opacity")
        if (id.startsWith("markers.") && id !in setOf("markers.addRange", "markers.addRangeInOut", "markers.addChapter", "markers.addFlashCue"))
            args["target"] = JsonPrimitive("program")
        when (id) {
            "sequence.addTracks" -> if (number("video") + number("audio") + number("submix") == 0) return null
            "clip.sceneEditDetection" -> {
                if (listOf("applyCuts", "generateMarkers", "createSubclips").none { args.getValue(it).jsonPrimitive.boolean }) return null
                args["wait"] = JsonPrimitive(true)
            }
            "masks.track" -> args["wait"] = JsonPrimitive(true)
            "masks.add" -> if (args["shape"] == JsonPrimitive("ellipse")) args.remove("cornerRadius")
            "masks.addVertex" -> pair("at", "x", "y")
            "graphics.moveLayers" -> args["layers"] = JsonArray(listOf(args.getValue("layer"))).also { args.remove("layer") }
            "graphics.set" -> nest("props", fields.map { it.key }.filterNot { it == "layer" })
            "graphics.setCharStyle" -> nest("style", listOf("size", "color", "bold", "italic", "underline", "tracking", "caps"))
            "essentialSound.set" -> nest("values", fields.map { it.key })
            "essentialSound.applyPreset" -> {
                val preset = args.getValue("preset").jsonPrimitive.content
                args["type"] = JsonPrimitive(preset.substringBefore(" · ").lowercase())
                args["preset"] = JsonPrimitive(preset.substringAfter(" · "))
            }
            "lumetri.applyMatch" -> args["referenceTime"] = JsonPrimitive(state.time)
            "clipMixer.set" -> {
                args["effect"] = JsonPrimitive("panner")
                args["param"] = JsonPrimitive("balance")
            }
            "colors.addCustom", "colors.updateCustom" -> {
                val name = args["name"]?.jsonPrimitive?.content.orEmpty()
                if (name.length > 128 || name.any { it.isISOControl() }) return null
            }
        }
        return JsonObject(args)
    }
}

private const val VIDEO_LABELS = "Rose|Violet|Iris|Caribbean|Lavender|Cerulean|Forest|Mango|Purple|Blue|Teal|Magenta|Tan|Green|Brown|Yellow"

internal val videoCommands: Map<String, VideoCommand> = buildMap {
    fun add(id: String, target: VideoTarget, vararg fields: VideoField, many: Boolean = false, atPlayhead: Boolean = false) {
        put(id, VideoCommand(id, target, fields.toList(), many, atPlayhead))
    }
    val sequence = VideoTarget.SEQUENCE
    val video = VideoTarget.VIDEO
    val audio = VideoTarget.AUDIO
    val graphic = VideoTarget.GRAPHIC
    val label = choice("color", "Color", VIDEO_LABELS)
    val name = entry("name", "Name")
    val comment = entry("comment", "Comment")
    val marker = VideoField("marker", "Marker ID", "", VideoInput.ID)
    val frames = count("durationFrames", "Length in frames", 30, 1..600)
    val width = count("width", "Width in pixels", 400, 4..3840)
    val height = count("height", "Height in pixels", 200, 4..3840)
    val dx = count("dx", "Move right in pixels", 0, -1920..1920)
    val dy = count("dy", "Move down in pixels", 0, -1920..1920)
    val layer = count("layer", "Graphic layer", 1, 1..64)
    val mask = count("mask", "Opacity mask", 1, 1..32)
    val vertex = count("vertex", "Vertex", 1, 1..128)
    val seconds = count("seconds", "Length in seconds", 5, 1..60)
    val labelColor = color("color", "Color (#RRGGBB)", "#FF8040")

    add("clip.makeSubclip", VideoTarget.CLIP, name, flag("restrictTrims", "Limit trimming to clip bounds", true))
    add("clip.setTimeInterpolation", video, choice("mode", "Interpolation", "frameSampling|frameBlending|opticalFlow"), many = true)
    add("clip.fieldOptions", video,
        choice("processing", "Processing", "alwaysDeinterlace|flickerRemoval|none"),
        flag("reverseFieldDominance", "Reverse field dominance"), many = true)
    add("clip.sceneEditDetection", video,
        count("sensitivity", "Sensitivity", 50, 0..100), count("minShotFrames", "Shortest shot in frames", 6, 1..120),
        flag("generateMarkers", "Mark scene changes", true), flag("applyCuts", "Split at scene changes"),
        flag("createSubclips", "Create subclips"), many = true)
    add("edit.label", VideoTarget.CLIP, choice("label", "Clip color", VIDEO_LABELS), many = true)
    add("trim.applyDefaultTransition", VideoTarget.CLIP, many = true)
    add("sequence.addTracks", sequence, count("video", "Video tracks", 1, 0..8), count("audio", "Audio tracks", 0, 0..8),
        count("submix", "Submix tracks", 0, 0..8), choice("audioType", "Audio channels", "stereo|mono|5.1|adaptive"),
        choice("submixType", "Submix channels", "stereo|mono|5.1|adaptive"))
    add("sequence.colorSettings", sequence, choice("workingSpace", "Working space", "rec709|rec2100-pq|rec2100-hlg"),
        flag("wideGamut", "Wide gamut"), flag("autoToneMap", "Automatic tone mapping", true))
    add("sequence.normalizeMixTrack", sequence, count("db", "Peak in dB", -1, -24..0))
    for (id in listOf("sequence.setWorkAreaIn", "sequence.setWorkAreaOut", "markers.markIn", "markers.markOut",
            "markers.markSplitVideoIn", "markers.markSplitVideoOut", "markers.markSplitAudioIn", "markers.markSplitAudioOut"))
        add(id, sequence, atPlayhead = true)
    for (id in listOf("markers.add", "markers.addChapter", "markers.addFlashCue"))
        add(id, sequence, name, comment, label, atPlayhead = true)
    add("markers.addRange", sequence, name, comment, label, frames, atPlayhead = true)
    add("markers.addRangeInOut", sequence, name, comment, label)
    add("markers.delete", sequence, marker)
    for (id in listOf("markers.clearCurrent", "markers.clearIn", "markers.clearOut", "markers.clearInOut"))
        add(id, sequence)
    add("colors.addCustom", sequence, labelColor, name)
    add("colors.updateCustom", sequence, labelColor, color("replacement", "New color (#RRGGBB)", "#278AFF"), name)
    add("colors.removeCustom", sequence, labelColor)

    add("lumetri.applyMatch", video, flag("faceDetection", "Detect faces", true))
    add("lumetri.setSection", video, choice("section", "Color section", "basic|creative|curves|wheels|hsl|vignette"),
        flag("on", "Enabled", true))
    add("masks.add", video, choice("shape", "Shape", "ellipse|rectangle"), width, height, count("cornerRadius", "Corner radius", 0, 0..300))
    add("masks.set", video, mask, choice("mode", "Blend", "add|subtract|intersect|lighten|darken|difference|none"),
        flag("inverted", "Invert"), count("feather", "Feather in pixels", 10, 0..300),
        count("opacity", "Opacity (%)", 100, 0..100), count("expansion", "Expansion in pixels", 0, -300..300))
    add("masks.translate", video, mask, dx, dy)
    add("masks.roundCorners", video, mask, count("radius", "Corner radius", 20, 0..300))
    add("masks.moveVertex", video, mask, vertex, dx, dy)
    add("masks.toggleVertexSmooth", video, mask, vertex)
    add("masks.addVertex", video, mask, count("after", "Insert after vertex", 1, 1..128),
        count("x", "Horizontal position", 200, 0..7680), count("y", "Vertical position", 100, 0..7680))
    add("masks.removeVertex", video, mask, vertex)
    add("masks.remove", video, mask)
    add("masks.track", video, mask, choice("direction", "Direction", "forward|backward"),
        choice("method", "Motion", "position|positionRotation|positionScaleRotation"), count("frames", "Frames to track", 12, 1..120))

    add("essentialSound.setType", audio, choice("type", "Sound type", "dialogue|music|sfx|ambience"), many = true)
    add("essentialSound.clearType", audio, many = true)
    // The native preset name "Duck Under Dialogue" is shared by Music and Ambience.
    add("essentialSound.applyPreset", audio, choice("preset", "Sound preset",
        "Dialogue · Podcast Voice|Dialogue · Balanced Voice|Dialogue · Clean Up Noisy Dialogue|" +
            "Dialogue · Dry Up a Roomy Voice|Dialogue · Phone Call|Dialogue · Radio Announcer|Dialogue · Voice in a Hall|" +
            "Music · Duck Under Dialogue|Music · Duck Deep Under Dialogue|Music · Duck Under Voice and Effects|" +
            "SFX · From the Left|SFX · From the Right|SFX · In a Room|SFX · Far Away|" +
            "Ambience · Wide Outdoor|Ambience · Interior Room Tone|Ambience · Duck Under Dialogue"), many = true)
    add("essentialSound.savePreset", audio, name, many = true)
    add("essentialSound.autoMatch", audio, count("target", "Target loudness (LUFS)", -16, -60..0), many = true)
    add("essentialSound.generateDucking", audio, many = true)
    add("essentialSound.set", audio, flag("repair.noise.on", "Reduce noise", true),
        count("repair.noise.amount", "Noise reduction", 4, 0..10), flag("repair.rumble.on", "Reduce rumble"),
        flag("clarity.dynamics.on", "Improve dynamics"), many = true)
    add("clipMixer.set", audio, count("value", "Stereo balance", 0, -100..100), flag("keyframe", "Keyframe at playhead"), atPlayhead = true)
    for (id in listOf("clip.remix", "clip.remix.properties"))
        add(id, audio, count("seconds", "Target length in seconds", 15, 1..600),
            count("segments", "Segments", 50, 0..100), count("variations", "Variations", 50, 0..100))
    add("clip.remix.enable", audio)
    add("clip.remix.revert", audio)

    add("graphics.newShape", sequence, choice("shape", "Shape", "rectangle|ellipse|polygon"), width, height, seconds, atPlayhead = true)
    for (id in listOf("graphics.newRectangle", "graphics.newEllipse", "graphics.newPolygon"))
        add(id, sequence, width, height, seconds, atPlayhead = true)
    add("graphics.newVerticalText", sequence, entry("text", "Title"), count("size", "Text size", 72, 6..512),
        seconds, atPlayhead = true)
    add("graphics.moveLayers", graphic, layer, dx, dy)
    add("graphics.set", graphic, layer, color("fill_color", "Fill (#RRGGBB)", "#FFFFFF"),
        flag("stroke", "Outline"), color("stroke_color", "Outline (#RRGGBB)", "#000000"),
        count("stroke_width", "Outline width", 4, 0..100), flag("shadow", "Shadow"),
        count("opacity", "Opacity (%)", 100, 0..100))
    add("graphics.setTextType", graphic, layer, choice("type", "Layout", "point|paragraph"))
    add("graphics.setText", graphic, layer, entry("text", "Replacement text"))
    add("graphics.setCharStyle", graphic, layer, count("size", "Text size", 72, 6..512),
        color("color", "Text color (#RRGGBB)", "#FFFFFF"), flag("bold", "Bold"), flag("italic", "Italic"),
        flag("underline", "Underline"), count("tracking", "Tracking", 0, -100..400),
        choice("caps", "Capitalization", "normal|all caps|small caps"))
    add("graphics.setRoll", graphic, choice("mode", "Title motion", "roll|crawlLeft|crawlRight|off"),
        flag("startOffScreen", "Start off screen", true), flag("endOffScreen", "End off screen", true),
        count("easeInFrames", "Ease in frames", 0, 0..120), count("easeOutFrames", "Ease out frames", 0, 0..120))
    add("graphics.setResponsiveTime", graphic, count("introFrames", "Protected intro frames", 12, 0..300),
        count("outroFrames", "Protected outro frames", 12, 0..300))
    add("graphics.resetDuration", graphic, seconds)
    add("graphics.pin", graphic, layer, choice("to", "Pin to", "frame|none"))
    for (id in listOf("graphics.bringToFront", "graphics.bringForward", "graphics.sendBackward", "graphics.sendToBack"))
        add(id, graphic, layer)
}
