package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** Rank visual effects only when the active FilmCraft build actually lists them. */
object CraftCreativeEffects {
    private const val TOOL = "creative_effect"
    private const val STACK = "creative_stack"
    private const val APPLY = "effects.apply"
    private const val SET = "effects.setParam"

    private data class Effect(
        val id: String,
        val name: String,
        val description: String,
        val parameter: String? = null,
        val value: Double = 0.0,
    )

    // All options require an exact entry in effects.list(kind=Video). Most have visible native
    // defaults. Distortions with a neutral default require an editable numeric parameter too.
    private val effects = listOf(
        Effect("light_leaks", "Light leaks", "Analog film burns and soft colored light"),
        Effect("rgb_split", "RGB split", "Chromatic aberration with glitchy color separation"),
        Effect("posterize", "Posterize", "Flat comic book colors with a limited palette"),
        Effect("lens_flare", "Lens flare", "Bright reflections from a camera lens"),
        Effect("edge_glow", "Edge glow", "Glowing neon contours"),
        Effect("wonder_glow", "Wonder glow", "Soft dreamy light and bloom"),
        Effect("echo_glow", "Echo glow", "Radiating echoes around bright areas"),
        Effect("glint", "Glint", "Sparkling stars on highlights"),
        Effect("brush_strokes", "Brush strokes", "Painted picture with textured brush marks"),
        Effect("emboss", "Emboss", "Stamped relief with raised edges"),
        Effect("color_emboss", "Color emboss", "Sculpted relief retaining the original colors"),
        Effect("roughen_edges", "Roughen edges", "Distressed torn picture border"),
        Effect("replicate", "Replicate", "Repeat the image in a tiled grid"),
        Effect("wave_warp", "Wave warp", "Rolling waves and watery distortion"),
        Effect("turbulent_displace", "Turbulent displace", "Irregular flowing distortion"),
        Effect("color_pass", "Color pass", "Isolate one color against a grayscale image"),
        Effect("twirl", "Twirl", "Spiral twist around the center", "angle", 90.0),
        Effect("lens_distortion", "Lens distortion", "Curved fisheye perspective", "curvature", -35.0),
    )

    private data class Preset(
        val id: String,
        val name: String,
        val description: String,
        val parts: List<Effect>,
    ) {
        val label = if (parts.size == 1) "$name · selected clip" else
            "$name · " + parts.joinToString(" + ") { it.name }
    }

    private val singles = effects.map { Preset(it.id, it.name, it.description, listOf(it)) }
    private val byId = effects.associateBy { it.id }

    private fun part(id: String) = byId.getValue(id)
    private fun tuned(id: String, parameter: String, value: Double) =
        part(id).copy(parameter = parameter, value = value)

    // Stacks are ordered and indivisible in review. Always advertise the component names.
    // Names, selector IDs, order and strengths come from the app, never a provider response.
    private val stacks = listOf(
        Preset("neon_glitch", "Neon glitch", "Electric outlines with strong chromatic fringing",
            listOf(tuned("edge_glow", "intensity", 115.0), tuned("rgb_split", "amount", 12.0))),
        Preset("soft_film", "Soft film", "Gentle analog light leaks with subtle highlight bloom",
            listOf(tuned("light_leaks", "intensity", 24.0), tuned("wonder_glow", "intensity", 32.0))),
        Preset("sun_flare", "Sun flare", "Bright lens reflections and golden film burns",
            listOf(part("lens_flare"), tuned("light_leaks", "intensity", 48.0))),
        Preset("star_filter", "Star filter", "Soft light and small sparkling highlights on jewelry or city lights",
            listOf(tuned("wonder_glow", "intensity", 35.0), tuned("glint", "length", 24.0))),
        Preset("signal_loss", "Signal loss", "Retro television interference with warped color channels",
            listOf(tuned("wave_warp", "height", 5.0), tuned("rgb_split", "amount", 6.0))),
        Preset("underwater", "Underwater", "Dreamy ripples with a luminous haze",
            listOf(tuned("wave_warp", "height", 12.0), tuned("wonder_glow", "intensity", 45.0))),
        Preset("prism", "Prism", "Subtle spectral echoes and slight color separation",
            listOf(tuned("echo_glow", "intensity", 40.0), tuned("rgb_split", "amount", 3.0))),
        Preset("comic_print", "Comic print", "Bold blocks of color with raised ink contours",
            listOf(tuned("posterize", "levels", 5.0), part("color_emboss"))),
        Preset("pop_grid", "Pop art grid", "Nine tiled frames with a bright limited palette",
            listOf(tuned("posterize", "levels", 4.0), tuned("replicate", "count", 3.0))),
        Preset("vintage_postcard", "Vintage postcard", "Textured paint, weathered paper edges and faint film light",
            listOf(part("brush_strokes"), part("roughen_edges"), tuned("light_leaks", "intensity", 18.0))),
        Preset("red_ink", "Red ink", "Red details against flat grayscale tones",
            listOf(part("color_pass"), part("posterize"))),
        Preset("torn_canvas", "Torn canvas", "Painted texture with a rough torn border",
            listOf(part("brush_strokes"), part("roughen_edges"))),
        Preset("chrome", "Chrome", "Embossed relief with sparkling highlights",
            listOf(part("emboss"), part("glint"))),
        Preset("kaleidoscope", "Kaleidoscope", "Tiled images twisted into a spiral",
            listOf(part("replicate"), part("twirl"))),
    )

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.number(key: String) =
        (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

    private fun Effect.supported(row: JsonObject, available: Set<String>): Boolean {
        if ("kind" in row && row.string("kind")?.equals("video", ignoreCase = true) != true) return false
        if (parameter == null) return true
        if (SET !in available) return false
        val info = (row["paramInfo"] as? JsonArray)?.filterIsInstance<JsonObject>()
            ?.singleOrNull { it.string("id") == parameter } ?: return false
        if (info.string("type") != "float") return false
        val min = info.number("min") ?: return false
        val max = info.number("max") ?: return false
        return min < max && value in min..max
    }

    private fun target(timeline: CraftTimeline): CraftTimelineClip? {
        if (timeline.soundOnlySelection || timeline.audio?.direct == true) return null
        val clip = timeline.clips.singleOrNull { it.id == timeline.selectedClipId } ?: return null
        return clip.takeIf { it.id > 0 && it.effectStackKnown && it.effectCount in 0..255 &&
            it.start >= 0 && it.duration in timeline.ticksPerFrame..(Long.MAX_VALUE - it.start) &&
            timeline.ticksPerFrame > 0 }
    }

    private fun Preset.fits(clip: CraftTimelineClip) =
        clip.effectCount + parts.size <= 256 && parts.none { it.id in clip.effects }

    private fun Preset.edits(clip: CraftTimelineClip) = buildList {
        parts.forEachIndexed { offset, part ->
            add(CraftProposedEdit(APPLY, buildJsonObject {
                putJsonArray("clips") { add(clip.id) }
                put("effect", part.id)
            }, label))
            if (part.parameter != null) add(CraftProposedEdit(SET, buildJsonObject {
                put("clip", clip.id)
                put("effect", clip.effectCount + offset)
                put("param", part.parameter)
                put("value", part.value)
            }, label))
        }
    }

    internal fun tools(available: Set<String>, timeline: CraftTimeline, rawVideoEffects: String?): List<CraftAgentTool> {
        if (APPLY !in available || rawVideoEffects == null || rawVideoEffects.length !in 2..4_194_304) return emptyList()
        val clip = target(timeline) ?: return emptyList()
        val catalog = runCatching { Json.parseToJsonElement(rawVideoEffects) as? JsonArray }.getOrNull()
            ?.takeIf { it.size <= 2048 } ?: return emptyList()
        val rows = catalog.filterIsInstance<JsonObject>().groupBy { it.string("id") }
        fun tool(id: String, presets: List<Preset>, purpose: String, question: String): CraftAgentTool? {
            val options = presets.mapNotNull { preset ->
                if (!preset.fits(clip) || !preset.parts.all { part ->
                    rows[part.id]?.singleOrNull()?.let { part.supported(it, available) } == true
                }) return@mapNotNull null
                CraftAgentOption(preset.id, "${preset.name}. ${preset.description}", preset.edits(clip))
            }
            if (options.isEmpty()) return null
            val commands = options.flatMap { option -> option.edits.map { it.commandId } }.toSet()
            // A lone choice is a fixed tool. D3 requires at least two alternatives for a question.
            options.singleOrNull()?.let { only ->
                return CraftAgentTool(id, "video", only.description, commands,
                    edits = only.edits, family = TOOL, span = "never")
            }
            return CraftAgentTool(id, "video",
                purpose + options.joinToString { it.description.substringBefore('.') },
                commands, CraftAgentParameter.Choice(question, options), family = TOOL, span = "never")
        }
        return listOfNotNull(
            tool(TOOL, singles, "Stylize the selected clip with a visual effect such as ", "Which creative visual effect?"),
            tool(STACK, stacks, "Combine visual effects on the selected clip for a style such as ", "Which effect stack?"),
        )
    }

    private fun CraftAgentStep.creative() = toolId == TOOL || toolId == STACK

    /** Every parameter write must still address the intended newly appended instance. */
    internal fun validate(steps: List<CraftAgentStep>, timeline: CraftTimeline) {
        val index = steps.indexOfFirst { it.creative() }
        if (index < 0) return
        val step = requireNotNull(steps.singleOrNull { it.creative() }) { "Choose one visual effect or effect stack." }
        val clip = requireNotNull(target(timeline)) { "Select the original picture clip again." }
        val presets = if (step.toolId == TOOL) singles else stacks
        val first = step.edits.firstOrNull()?.parameters?.string("effect")
        require(presets.any { it.parts.first().id == first && it.fits(clip) && step.edits == it.edits(clip) }) {
            "Review the current effect stack again."
        }
        require(steps.none { other -> other.edits.any { it.commandId == "edit.rippleDelete" } }) {
            "Review the picture effect separately from clip deletion."
        }
        // Camera moves write existing Motion keys. Other parameter writes can cause the
        // planner to append a fresh grade even without an explicit effects.apply.
        if (step.edits.any { it.commandId == SET }) require(steps.take(index).none { other ->
            other.edits.any { it.commandId == APPLY || it.commandId == "effects.remove" ||
                (it.commandId == SET && it.parameters.string("effect") != "motion") }
        }) { "Place this visual effect before other effects." }
    }

    fun previewTick(steps: List<CraftAgentStep>, timeline: CraftTimeline): Long? {
        if (steps.none { it.creative() }) return null
        val clip = target(timeline) ?: return null
        return clip.start + (clip.duration / timeline.ticksPerFrame / 2) * timeline.ticksPerFrame
    }
}
