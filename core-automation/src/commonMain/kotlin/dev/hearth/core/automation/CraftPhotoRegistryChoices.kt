package dev.hearth.core.automation

import kotlinx.serialization.json.*

/** Only canvas operations with known native defaults may use the scalar control adapter. */
internal object CraftPhotoRegistryChoices {
    private const val FILTER = "layer.newFilterLayer."
    private const val ADJUST = "layer.newAdjustmentLayer."
    private val filters = setOf("blur", "sharpen", "noise", "pixelate", "stylize", "other",
        "distort", "blurGallery", "gallery", "render")
    private val skipped = setOf("blur.average", "distort.displace", "distort.shear", "other.custom",
        "other.offset", "render.flame")
    private val adjustments = setOf("clarityDehaze", "light", "grain", "rawDevelop", "brightnessContrast",
        "levels", "exposure", "vibrance", "hueSaturation", "blackWhite", "photoFilter", "invert",
        "posterize", "threshold", "colorLookup", "shadowsHighlights")
    private val layerStyles = setOf("dropShadow", "innerShadow", "outerGlow", "innerGlow", "stroke",
        "colorOverlay", "gradientOverlay", "bevelEmboss", "satin")
    private val rawKeys = setOf("exposure", "temperature", "tint", "contrast", "saturation", "vibrance",
        "curveHighlights", "curveLights", "curveDarks", "curveShadows", "grainAmount", "grainSize",
        "grainRoughness", "vignetteAmount", "vignetteMidpoint", "vignetteFeather", "vignetteRoundness")

    // Parse only complete top-level scalar fields. Notes, nested data and object references
    // cannot authorize a command, a new argument type, or a free-form string.
    private val field = Regex("""^"([a-zA-Z][a-zA-Z0-9]{0,47})"\s*:\s*(.+)$""")
    private val range = Regex("""(-?\d+(?:\.\d+)?)\.\.(-?\d+(?:\.\d+)?)(?:=-?\d+(?:\.\d+)?)?""")
    private val options = Regex(""""([A-Za-z0-9_-]+(?:\|[A-Za-z0-9_-]+)+)"(?:="[A-Za-z0-9_-]+")?""")
    private val blocked = setOf("id", "layer", "index", "path", "file", "data", "url", "uri", "folder",
        "destination", "document", "command", "source", "preset", "name", "target")
    private fun fields(capability: CraftCapability): JsonObject {
        val raw = capability.parameters.trim()
        if (!raw.startsWith("{")) return JsonObject(emptyMap())
        val rawDevelop = capability.id.endsWith(".rawDevelop") || capability.id == "filter.cameraRaw"
        return buildJsonObject {
            for (part in raw.drop(1).substringBefore('}').split(',').take(24)) {
                if ('{' in part || '[' in part) break
                val (key, type) = field.matchEntire(part.trim())?.destructured ?: continue
                if (key.lowercase() in blocked || rawDevelop && key !in rawKeys) continue
                if (capability.id.endsWith(".colorLookup") && key !in setOf("lut", "interpolation", "dither")) continue
                val numeric = range.matchEntire(type)
                val choices = options.matchEntire(type)?.groupValues?.get(1)?.split('|')
                when {
                    numeric != null -> {
                        val min = numeric.groupValues[1].toDoubleOrNull() ?: continue
                        val max = numeric.groupValues[2].toDoubleOrNull() ?: continue
                        if (min >= -10000 && max <= 10000 && min < max) {
                            val whole = key in setOf("cellSize", "levels", "generators", "seed", "level")
                            put(key, bounded(min, max, whole))
                        }
                    }
                    choices != null && choices.size <= 32 && choices.all { it.length <= 64 } ->
                        put(key, oneOf(*choices.toTypedArray()))
                    type in setOf("bool", "bool=false", "bool=true", "bool?") -> put(key, toggle)
                    type == "u32=0" -> put(key, bounded(0, Int.MAX_VALUE, true))
                }
            }
        }
    }

    private fun defaults(kind: String) = buildJsonObject {
        when (kind) {
            "clarityDehaze" -> put("clarity", 30)
            "light", "rawDevelop", "exposure", "cameraRaw" -> put("exposure", 0.5)
            "grain" -> put("amount", 30)
            "brightnessContrast" -> put("brightness", 20)
            "levels" -> put("gamma", 1.15)
            "vibrance" -> put("vibrance", 25)
            "hueSaturation" -> put("saturation", 20)
            "colorLookup" -> put("lut", "warm")
            "gaussianBlur" -> put("radius", 5)
            "roundCorners" -> put("radius", 12)
        }
    }

    private fun filterKind(id: String): Boolean = id.substringBefore('.') in filters && id !in skipped

    fun build(catalog: CraftCatalog, context: CraftPhotoAgentContext): List<CraftRegistryChoice> = buildList {
        val live = catalog.capabilities.filter { it.enabled && it.journal && it.previewable }.associateBy { it.id }
        val specs = catalog.capabilities.associateBy { it.id }
        for ((id, spec) in live) {
            if (id.length > 100 || spec.label.isBlank() || spec.label == id) continue
            val kind = id.substringAfterLast('.')
            val name = spec.label.trimEnd('…', '.', ' ').removeSuffix(" Layer").take(92)
            val (group, label) = when {
                id.startsWith(FILTER) && filterKind(id.removePrefix(FILTER)) ->
                    "filter_layers" to "Editable $name filter layer"
                id.startsWith(ADJUST) && kind in adjustments ->
                    "adjustment_layers" to "$name adjustment layer"
                id.startsWith("layer.layerStyle.") && kind in layerStyles ->
                    "layer_styles" to "$name layer style"
                id.startsWith("image.adjustments.") && kind in adjustments || id == "filter.cameraRaw" ->
                    "adjustments" to "Adjust $name"
                id.startsWith("filter.") && filterKind(id.removePrefix("filter.")) ->
                    "filters" to "$name filter"
                id.startsWith("select.modify.") && context.hasSelection ->
                    "selection" to "$name selection"
                id in setOf("select.sky", "select.focusArea") ->
                    "selection" to "Select $name"
                id == "shape.roundCorners" && context.activeLayerKind == "Shape" ->
                    "design" to "Round shape corners"
                id in setOf("type.dynamicText.block", "type.dynamicText.off", "type.dynamicText.set") &&
                    context.activeLayerKind in setOf("Type", "Text") -> "design" to "Dynamic text · $name"
                else -> continue
            }
            val controls = when (id) {
                "shape.roundCorners" -> buildJsonObject { put("radius", bounded(1, 10000)) }
                "type.dynamicText.set" -> buildJsonObject {
                    put("wordSpacing", bounded(0, 300))
                    put("lineSpacing", bounded(0, 200))
                }
                else -> fields(spec)
            }
            val preset = defaults(kind)
            // Existing no-parameter tools are already in the menu.
            if (group in setOf("filters", "adjustments") && controls.isEmpty()) continue
            val edit = CraftProposedEdit(id, preset, label)
            add(CraftRegistryChoice(group, edit, controls, requiresSettings = id == "type.dynamicText.set") { values ->
                if (values.isEmpty()) preset else values
            })
        }

        // Reuse the current layer's concrete type, never a model-supplied layer ID or kind.
        fun retune(source: String, command: String, title: String, current: JsonObject?, index: Int? = null) {
            if (command !in live) return
            val spec = specs[source] ?: return
            val controls = fields(spec)
            if (controls.isEmpty()) return
            val initial = buildJsonObject { index?.let { put("index", it) } }
            val edit = CraftProposedEdit(command, initial, title)
            add(CraftRegistryChoice("layer_controls", edit, controls,
                alias = command.replace('.', '_') + "_" + source.replace('.', '_') + (index?.let { "_$it" } ?: ""),
                requiresSettings = true) { values ->
                when (command) {
                    "layer.setAdjustment" -> values
                    else -> buildJsonObject {
                        initial.forEach { (key, value) -> put(key, value) }
                        put("params", JsonObject(current.orEmpty() + values))
                    }
                }
            })
        }
        context.activeFilter?.let { layer ->
            val command = (layer["command"] as? JsonPrimitive)?.content?.removePrefix("filter.") ?: return@let
            val current = layer["params"] as? JsonObject ?: return@let
            if (filterKind(command)) retune(FILTER + command, "layer.setFilterLayer", "Edit active filter layer", current)
        }
        context.activeAdjustment?.let { layer ->
            val kind = (layer["kind"] as? JsonPrimitive)?.content ?: return@let
            if (kind in adjustments) retune(ADJUST + kind, "layer.setAdjustment", "Edit active adjustment layer", null)
        }
        context.smartFilters?.take(32)?.forEachIndexed { index, item ->
            val filter = item as? JsonObject ?: return@forEachIndexed
            val source = (filter["command"] as? JsonPrimitive)?.content ?: return@forEachIndexed
            if (!source.startsWith("filter.") || !filterKind(source.removePrefix("filter."))) return@forEachIndexed
            val label = specs[source]?.label?.trimEnd('…')?.take(70) ?: return@forEachIndexed
            if (filter["visible"] == JsonPrimitive(true))
                retune(source, "layer.smartFilter.setParams", "Edit smart filter ${index + 1} · $label", null, index)
            if ("layer.smartFilter.setVisible" in live) {
                val visible = filter["visible"] == JsonPrimitive(true)
                val command = CraftProposedEdit("layer.smartFilter.setVisible", buildJsonObject {
                    put("index", index)
                    put("visible", !visible)
                }, "${if (visible) "Hide" else "Show"} smart filter ${index + 1} · $label")
                add(CraftRegistryChoice("layer_controls", command, alias = "smart_visibility_$index"))
            }
        }
    }
}
