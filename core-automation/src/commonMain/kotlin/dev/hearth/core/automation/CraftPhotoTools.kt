package dev.hearth.core.automation

import dev.hearth.core.model.CraftPhotoFormat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/**
 * The photo tools a decision model (D3 Edge or Cloud Workshop) may combine. Every tool maps to
 * real PhotoCraft Rust commands that the live catalog reports as enabled, journaled, and previewable.
 */
object CraftPhotoTools {
    private const val LIGHT = "light"
    private const val COLOR = "color"
    private const val DETAIL = "detail"
    private const val CUTOUT = "cutout"
    private const val DESIGN = "design"
    private const val SHAPE = "shape"
    private const val STYLE = "style"

    private val groups = listOf(
        CraftAgentGroup(LIGHT, "Light and tone: brightness, contrast, exposure, shadows, highlights, clarity, dehaze, auto tone"),
        CraftAgentGroup(COLOR, "Colour: film looks, LUTs, black and white, saturation, vibrance, warmth, vignette, inverted or auto colour"),
        CraftAgentGroup(DETAIL, "Detail: blur, bokeh, sharpen, noise reduction and film grain"),
        CraftAgentGroup(CUTOUT, "Subject and background: remove background, blur background, select subject, content-aware fill"),
        CraftAgentGroup(DESIGN, "Graphic design: Arabic and English text, curved text, vector shapes, outlines, shadows, glow, gradients and 3D bevel"),
        CraftAgentGroup(SHAPE, "Shape and framing: crop, platform formats, rotate, flip, warp distortion"),
        CraftAgentGroup(STYLE, "Stylised effects: oil paint, posterize, pixelate, halftone, emboss, lens flare and artistic filters"),
    )

    private const val BRIGHTNESS_CONTRAST = "image.adjustments.brightnessContrast"
    private const val EXPOSURE = "image.adjustments.exposure"
    private const val VIBRANCE = "image.adjustments.vibrance"
    private const val PHOTO_FILTER = "image.adjustments.photoFilter"
    private const val LOOKUP = "image.adjustments.colorLookup"
    private const val SHADOWS_HIGHLIGHTS = "image.adjustments.shadowsHighlights"
    private const val DESATURATE = "image.adjustments.desaturate"
    private const val INVERT = "image.adjustments.invert"
    private const val POSTERIZE = "image.adjustments.posterize"
    private const val AUTO_TONE = "image.autoTone"
    private const val CAMERA_RAW = "filter.cameraRaw"
    private const val GAUSSIAN_BLUR = "filter.blur.gaussianBlur"
    private const val UNSHARP_MASK = "filter.sharpen.unsharpMask"
    private const val REDUCE_NOISE = "filter.noise.reduceNoise"
    private const val ADD_NOISE = "filter.noise.addNoise"
    private const val MOSAIC = "filter.pixelate.mosaic"
    private const val OIL_PAINT = "filter.stylize.oilPaint"
    private const val EMBOSS = "filter.stylize.emboss"
    private const val LENS_FLARE = "filter.render.lensFlare"
    private const val TILT_SHIFT = "filter.blurGallery.tiltShift"
    private const val IRIS_BLUR = "filter.blurGallery.irisBlur"
    private const val REMOVE_BG = "layer.removeBackground"
    private const val SELECT_SUBJECT = "select.subject"
    private const val SELECT_INVERSE = "select.inverse"
    private const val SELECT_DESELECT = "select.deselect"
    private const val CONTENT_AWARE_FILL = "edit.contentAwareFill"
    private const val TYPE_CREATE = "type.create"
    private const val TYPE_WARP = "type.warpText"
    private const val TYPE_TO_SHAPE = "type.convertToShape"
    private const val SHAPE_CREATE = "shape.create"
    private const val FX_SHADOW = "layer.layerStyle.dropShadow"
    private const val FX_STROKE = "layer.layerStyle.stroke"
    private const val FX_GLOW = "layer.layerStyle.outerGlow"
    private const val FX_GRADIENT = "layer.layerStyle.gradientOverlay"
    private const val FX_BEVEL = "layer.layerStyle.bevelEmboss"
    private const val FX_CLEAR = "layer.layerStyle.clear"
    private const val TRANSFORM_WARP = "edit.transform.warp"
    private const val CROP = "image.crop"
    private const val IMAGE_SIZE = "image.imageSize"

    private val registryPrefixes = listOf("image.adjustments.", "image.auto", "filter.")
    private val registryExcluded = setOf(
        "filter.lastFilter", "filter.blur.average", "filter.distort.displace", "filter.video.ntscColors", "image.adjustments.colorLookup.list",
    )
    private val registryDescriptions = mapOf(
        "image.autoTone" to "Fix the tones automatically",
        "image.autoContrast" to "Fix the contrast automatically",
        "image.autoColor" to "Fix the colours automatically",
        "image.adjustments.equalize" to "Equalize: spread the brightness evenly",
        "filter.blur.blur" to "Soften the photo slightly",
        "filter.blur.blurMore" to "Soften the photo a little more",
        "filter.sharpen.sharpen" to "Sharpen the photo slightly",
        "filter.sharpen.sharpenMore" to "Sharpen the photo a little more",
        "filter.sharpen.sharpenEdges" to "Sharpen only the edges",
        "filter.noise.despeckle" to "Remove speckles",
        "filter.stylize.findEdges" to "Turn the photo into an outline drawing of its edges",
        "filter.stylize.solarize" to "Solarize: partly invert the tones",
        "filter.pixelate.facet" to "Facet: paint-like blocks of flat colour",
        "filter.pixelate.fragment" to "Fragment: a shaky, doubled look",
    )

    fun build(
        catalog: CraftCatalog,
        context: CraftPhotoAgentContext,
        workshopFormats: Boolean = false,
        localInstruction: String? = null,
    ): CraftAgentToolbox {
        val curated = tools(catalog, context, workshopFormats, localInstruction)
        val registry = CraftPhotoRegistryChoices.build(catalog, context)
        val all = curated + registry.groupBy { it.group }.flatMap { (category, options) ->
            val (group, description) = when (category) {
                "filter_layers" -> DETAIL to "Add an editable blur, sharpen, noise or effects filter layer"
                "adjustment_layers" -> LIGHT to "Add an editable light, color, clarity, grain or RAW adjustment layer"
                "layer_styles" -> DESIGN to "Style the active layer with shadows, glow, strokes, bevels and overlays"
                "layer_controls" -> DETAIL to "Edit active filters or adjustments"
                "selection" -> CUTOUT to "Change the selection, select the sky or the focused area"
                "adjustments" -> COLOR to "Adjust the photo's colors and tones"
                "design" -> DESIGN to "Change dynamic text or round shape corners"
                else -> STYLE to "Apply an artistic, distortion, lighting, blur, noise or sharpening filter"
            }
            options.filterNot { choice -> curated.any { choice.edit.commandId in it.commandIds } }
                .decisionTools(group, category, description)
        }
        if (localInstruction == null || all.size <= 48) return CraftAgentToolbox(groups, all.take(96), registry)
        // D3 splits multi-part requests only for flat menus. Keep the curated tools,
        // then fill the remaining slots with the most relevant registry shortcuts.
        // Preserve execution order and give compose() exactly the same choices.
        val requested = terms(localInstruction)
        val retained = all.map { tool ->
            val relevance = when {
                tool.id.startsWith("cmd.") -> terms(tool.description).count(requested::contains)
                tool.id.startsWith("live_") -> {
                    val options = (tool.parameter as? CraftAgentParameter.Choice)?.options.orEmpty()
                    (options.map { it.description } + tool.description).maxOf { terms(it).count(requested::contains) }
                }
                else -> Int.MAX_VALUE
            }
            tool to relevance
        }.sortedByDescending { it.second }.take(48).mapTo(mutableSetOf()) { it.first }
        return CraftAgentToolbox(groups, all.filter { it in retained }, registry)
    }

    private fun tools(
        catalog: CraftCatalog,
        context: CraftPhotoAgentContext,
        workshopFormats: Boolean,
        localInstruction: String? = null,
    ): List<CraftAgentTool> {
        val available = catalog.capabilities.filter { it.enabled && it.journal && it.previewable }.map { it.id }.toSet()
        val tools = mutableListOf<CraftAgentTool>()
        fun add(command: String, tool: () -> CraftAgentTool?) {
            if (command in available) tool()?.let(tools::add)
        }
        // Workshop recipes bind by option ID even when the engine offers one choice.
        fun choice(id: String, group: String, description: String, question: String, options: List<CraftAgentOption>) =
            buildChoice(id, group, description, question, options, workshopFormats)
        val unit = max(context.width, context.height) / 1000.0

        // ---- 1. LIGHT & TONE ----
        add(AUTO_TONE) {
            CraftAgentTool("auto_tone", LIGHT, "Automatically balance exposure, contrast, and tone", setOf(AUTO_TONE),
                edits = listOf(edit(AUTO_TONE, "Auto tone")), family = AUTO, standalone = true)
        }
        add(BRIGHTNESS_CONTRAST) {
            amount("brightness", LIGHT, "Make the photo brighter or darker", BRIGHTNESS_CONTRAST,
                "How should the brightness change?", bipolar("darker", "brighter", 70.0, 40.0, 18.0)) { value ->
                val v = value.roundToInt().coerceIn(-150, 150)
                if (abs(v) < 3) null else edit(BRIGHTNESS_CONTRAST, "Brightness ${signed(v)}") {
                    put("brightness", v); put("contrast", 0); put("legacy", false)
                }
            }
        }
        add(BRIGHTNESS_CONTRAST) {
            amount("contrast", LIGHT, "Give the photo more or less contrast", BRIGHTNESS_CONTRAST,
                "How should the contrast change?", listOf(
                    "much less contrast" to -45.0, "less contrast" to -28.0, "slightly less contrast" to -12.0,
                    "slightly more contrast" to 15.0, "more contrast" to 35.0, "much more contrast" to 60.0,
                )) { value ->
                val v = value.roundToInt().coerceIn(-50, 100)
                if (abs(v) < 3) null else edit(BRIGHTNESS_CONTRAST, "Contrast ${signed(v)}") {
                    put("brightness", 0); put("contrast", v); put("legacy", false)
                }
            }
        }
        add(EXPOSURE) {
            amount("exposure", LIGHT, "Raise or lower the exposure, as if the camera had let in more or less light", EXPOSURE,
                "How should the exposure change?", bipolar("less exposure", "more exposure", 1.5, 0.8, 0.35), family = "brightness") { value ->
                val stops = ((value * 100).roundToInt() / 100.0).coerceIn(-20.0, 20.0)
                if (abs(stops) < 0.05) null else edit(EXPOSURE, "Exposure ${signed(stops)} EV") {
                    put("exposure", stops); put("offset", 0); put("gamma", 1)
                }
            }
        }
        add(SHADOWS_HIGHLIGHTS) {
            amount("shadows", LIGHT, "Lift the dark areas so their detail shows", SHADOWS_HIGHLIGHTS,
                "How much should the shadows be lifted?", listOf(
                    "lift the shadows slightly" to 20.0, "lift the shadows" to 40.0, "lift the shadows strongly" to 65.0,
                )) { value ->
                val v = value.roundToInt().coerceIn(1, 100)
                edit(SHADOWS_HIGHLIGHTS, "Shadows +$v") { put("shadowAmount", v); put("highlightAmount", 0) }
            }
        }
        add(SHADOWS_HIGHLIGHTS) {
            amount("highlights", LIGHT, "Tone down the bright areas so their detail shows", SHADOWS_HIGHLIGHTS,
                "How much should the highlights be recovered?", listOf(
                    "recover the highlights slightly" to 20.0, "recover the highlights" to 40.0,
                    "recover the highlights strongly" to 65.0,
                )) { value ->
                val v = value.roundToInt().coerceIn(1, 100)
                edit(SHADOWS_HIGHLIGHTS, "Highlights -$v") { put("shadowAmount", 0); put("highlightAmount", v) }
            }
        }
        add(CAMERA_RAW) {
            amount("clarity", LIGHT, "Add midtone punch and crisp micro-contrast, or soften skin/glow", CAMERA_RAW,
                "How much clarity should be applied?", bipolar("softer clarity", "stronger clarity", 55.0, 30.0, 15.0)) { value ->
                val v = value.roundToInt().coerceIn(-100, 100)
                if (abs(v) < 3) null else edit(CAMERA_RAW, "Clarity ${signed(v)}") { put("clarity", v) }
            }
        }
        add(CAMERA_RAW) {
            amount("dehaze", LIGHT, "Cut atmospheric haze and fog, or add misty haze", CAMERA_RAW,
                "How much dehaze should be applied?", listOf(
                    "add soft haze" to -25.0, "lightly dehaze" to 18.0, "dehaze clearly" to 40.0, "strong dehaze" to 65.0,
                )) { value ->
                val v = value.roundToInt().coerceIn(-100, 100)
                if (abs(v) < 3) null else edit(CAMERA_RAW, "Dehaze ${signed(v)}") { put("dehaze", v) }
            }
        }

        // ---- 2. COLOR ----
        add(LOOKUP) {
            choice("color_lookup", COLOR, "Apply a film look or cinematic colour grade with a built-in LUT",
                "Which colour lookup fits the requested style?", lookups)
        }
        add(DESATURATE) {
            CraftAgentTool("black_white", COLOR, "Make ${context.adjustmentTarget} black and white", setOf(DESATURATE),
                edits = listOf(edit(DESATURATE, "Black and white")))
        }
        add(VIBRANCE) {
            amount("saturation", COLOR, "Make the colours more vivid or more muted", VIBRANCE,
                "How should the colour strength change?", bipolar("less saturated", "more saturated", 70.0, 40.0, 18.0)) { value ->
                val v = value.roundToInt().coerceIn(-100, 100)
                if (abs(v) < 3) null else edit(VIBRANCE, "Saturation ${signed(v)}") {
                    put("vibrance", 0); put("saturation", v)
                }
            }
        }
        add(VIBRANCE) {
            amount("vibrance", COLOR, "Boost muted colours naturally while protecting skin tones", VIBRANCE,
                "How much vibrance should be applied?", bipolar("less vibrant", "more vibrant", 65.0, 35.0, 18.0)) { value ->
                val v = value.roundToInt().coerceIn(-100, 100)
                if (abs(v) < 3) null else edit(VIBRANCE, "Vibrance ${signed(v)}") {
                    put("vibrance", v); put("saturation", 0)
                }
            }
        }
        add(PHOTO_FILTER) {
            amount("warmth", COLOR, "Make the photo warmer (golden/orange) or cooler (blue)", PHOTO_FILTER,
                "How should the colour temperature change?", bipolar("cooler", "warmer", 60.0, 35.0, 15.0)) { value ->
                val density = abs(value).roundToInt().coerceIn(0, 100)
                if (density < 3) null else edit(PHOTO_FILTER, "${if (value > 0) "Warmer" else "Cooler"} $density%") {
                    put("filter", if (value > 0) "warming85" else "cooling80")
                    put("density", density)
                    put("preserveLuminosity", true)
                }
            }
        }
        add(CAMERA_RAW) {
            amount("vignette", COLOR, "Darken or brighten the corners and edges to focus on the subject", CAMERA_RAW,
                "How strong should the vignette be?", listOf(
                    "strong dark vignette" to -65.0, "medium dark vignette" to -35.0, "subtle dark vignette" to -18.0,
                    "subtle light vignette" to 20.0, "bright light vignette" to 45.0,
                )) { value ->
                val v = value.roundToInt().coerceIn(-100, 100)
                if (abs(v) < 3) null else edit(CAMERA_RAW, "Vignette ${signed(v)}") { put("vignetteAmount", v) }
            }
        }
        add(INVERT) {
            CraftAgentTool("invert", COLOR, "Invert the colours, like a film negative", setOf(INVERT),
                edits = listOf(edit(INVERT, "Invert colours")))
        }

        // ---- 3. DETAIL & BLUR ----
        add(GAUSSIAN_BLUR) {
            amount("blur", DETAIL, "Blur ${context.adjustmentTarget}", GAUSSIAN_BLUR, "How strong should the blur be?", listOf(
                "a very soft blur" to 2.0, "a light blur" to 4.0, "a clear blur" to 8.0, "a heavy blur" to 16.0,
            )) { value ->
                val radius = tenth((value * unit).coerceIn(0.3, 250.0))
                edit(GAUSSIAN_BLUR, "Blur $radius px") { put("radius", radius) }
            }
        }
        add(UNSHARP_MASK) {
            amount("sharpen", DETAIL, "Sharpen the photo", UNSHARP_MASK, "How much sharper should it be?", listOf(
                "slightly sharper" to 50.0, "sharper" to 90.0, "much sharper" to 150.0, "as sharp as possible" to 220.0,
            )) { value ->
                val percent = value.roundToInt().coerceIn(1, 500)
                edit(UNSHARP_MASK, "Sharpen $percent%") {
                    put("amount", percent); put("radius", tenth((unit / 2).coerceIn(0.6, 4.0))); put("threshold", 0)
                }
            }
        }
        add(REDUCE_NOISE) {
            amount("denoise", DETAIL, "Reduce noise and grain", REDUCE_NOISE, "How much noise should be removed?", listOf(
                "remove a little noise" to 3.0, "remove noise" to 6.0, "remove heavy noise" to 9.0,
            )) { value ->
                val strength = tenth(value.coerceIn(0.5, 10.0))
                edit(REDUCE_NOISE, "Reduce noise $strength") { put("strength", strength) }
            }
        }
        add(ADD_NOISE) {
            amount("grain", DETAIL, "Add film grain", ADD_NOISE, "How much grain should be added?", listOf(
                "a little grain" to 4.0, "clear grain" to 8.0, "heavy grain" to 15.0,
            )) { value ->
                val percent = tenth(value.coerceIn(0.1, 400.0))
                edit(ADD_NOISE, "Grain $percent%") {
                    put("amount", percent); put("distribution", "gaussian"); put("monochromatic", true)
                }
            }
        }
        add(TILT_SHIFT) {
            CraftAgentTool("tilt_shift", DETAIL, "Add a miniature tilt-shift blur effect", setOf(TILT_SHIFT),
                edits = listOf(edit(TILT_SHIFT, "Tilt-Shift blur")))
        }
        add(IRIS_BLUR) {
            CraftAgentTool("iris_blur", DETAIL, "Add a soft circular portrait lens blur around the center", setOf(IRIS_BLUR),
                edits = listOf(edit(IRIS_BLUR, "Iris portrait blur")))
        }

        // ---- 4. CUTOUT & SMART BACKGROUND ----
        if (!context.hasLayerMask) add(REMOVE_BG) {
            CraftAgentTool(
                "remove_bg",
                CUTOUT,
                "Remove the background automatically so only the main subject remains on transparency",
                setOf(REMOVE_BG),
                edits = listOf(edit(REMOVE_BG, "Remove background")),
            )
        }
        if (SELECT_SUBJECT in available && SELECT_INVERSE in available && GAUSSIAN_BLUR in available && SELECT_DESELECT in available) {
            tools += CraftAgentTool(
                id = "blur_bg",
                group = CUTOUT,
                description = "Blur the background while keeping the main subject sharp (portrait bokeh mode)",
                commandIds = setOf(SELECT_SUBJECT, SELECT_INVERSE, GAUSSIAN_BLUR, SELECT_DESELECT),
                parameter = CraftAgentParameter.Amount(
                    "How strongly should the background be blurred?",
                    listOf(
                        CraftAgentLevel("subtle background blur", 5.0),
                        CraftAgentLevel("portrait bokeh blur", 10.0),
                        CraftAgentLevel("strong background blur", 18.0),
                    ),
                ) { value ->
                    val radius = tenth((value * unit).coerceIn(1.5, 250.0))
                    listOf(
                        edit(SELECT_SUBJECT, "Select subject"),
                        edit(SELECT_INVERSE, "Select background"),
                        edit(GAUSSIAN_BLUR, "Blur background ($radius px)") { put("radius", radius) },
                        edit(SELECT_DESELECT, "Clear selection"),
                    )
                },
            )
        }
        add(SELECT_SUBJECT) {
            CraftAgentTool("select_subject", CUTOUT, "Automatically select the main subject", setOf(SELECT_SUBJECT),
                edits = listOf(edit(SELECT_SUBJECT, "Select subject")))
        }
        if (context.hasSelection && CONTENT_AWARE_FILL in available) {
            tools += CraftAgentTool(
                "content_aware_fill",
                CUTOUT,
                "Fill or remove the selected area using content-aware synthesis from the surrounding image",
                setOf(CONTENT_AWARE_FILL),
                edits = listOf(edit(CONTENT_AWARE_FILL, "Content-Aware Fill")),
            )
        }

        // ---- 5. GRAPHIC DESIGN: ARABIC TYPOGRAPHY, SHAPES & LAYER FX ----
        if (TYPE_CREATE in available) {
            val fontSize = round((min(context.width, context.height) * 0.085).coerceIn(28.0, 140.0))
            val fontOptions = listOf(
                Triple("amiri", "Amiri", "Classic Arabic Naskh & serif calligraphy (Amiri)"),
                Triple("reem_kufi", "Reem Kufi", "Geometric Arabic Kufi display (Reem Kufi)"),
                Triple("aref_ruqaa", "Aref Ruqaa", "Handwritten Arabic Ruq'ah calligraphy (Aref Ruqaa)"),
                Triple("cairo", "Cairo", "Modern clean Arabic & English geometric (Cairo)"),
                Triple("rakkas", "Rakkas", "Bold Arabic Thuluth display (Rakkas)"),
            ).map { (id, family, desc) ->
                CraftAgentOption(
                    id,
                    desc,
                    listOf(
                        edit(TYPE_CREATE, "Add text ($family): ${CraftAgentToolbox.TEXT}") {
                            put("text", CraftAgentToolbox.TEXT)
                            put("x", context.width / 2)
                            put("y", context.height / 2)
                            put("size", fontSize)
                            put("font", family)
                            put("color", "#ffffff")
                            put("align", "center")
                            put("orientation", "horizontal")
                        }
                    ),
                )
            }
            tools += CraftAgentTool(
                id = "text",
                group = DESIGN,
                description = "Add an editable Arabic or English text headline layer in calligraphy or modern typography",
                commandIds = setOf(TYPE_CREATE),
                parameter = CraftAgentParameter.Choice("Which font style fits the text?", fontOptions),
                text = true,
            )
        }
        val fxOptions = listOfNotNull(
            if (FX_SHADOW in available) CraftAgentOption(
                "drop_shadow",
                "Soft dark drop shadow behind the active layer or text",
                listOf(edit(FX_SHADOW, "Add drop shadow") {
                    put("color", "#000000"); put("opacity", 78); put("angle", 120); put("distance", 10); put("size", 14); put("add", true)
                }),
            ) else null,
            if (FX_STROKE in available) CraftAgentOption(
                "outline",
                "Crisp dark outline stroke around the active layer or text",
                listOf(edit(FX_STROKE, "Add outline stroke") {
                    put("size", 6); put("position", "outside"); put("color", "#141414"); put("add", true)
                }),
            ) else null,
            if (FX_GLOW in available) CraftAgentOption(
                "outer_glow",
                "Warm golden outer glow around the active layer or text",
                listOf(edit(FX_GLOW, "Add outer glow") {
                    put("color", "#ffbc42"); put("opacity", 85); put("blend", "screen"); put("size", 22); put("add", true)
                }),
            ) else null,
            if (FX_GRADIENT in available) CraftAgentOption(
                "gold_gradient",
                "Metallic gold gradient fill overlay on the active layer or text",
                listOf(edit(FX_GRADIENT, "Add gold gradient overlay") {
                    put("from", "#ffd166"); put("to", "#b87333"); put("opacity", 100); put("angle", 90); put("add", true)
                }),
            ) else null,
            if (FX_BEVEL in available) CraftAgentOption(
                "bevel_3d",
                "3D bevel and emboss highlight/depth on the active layer or text",
                listOf(edit(FX_BEVEL, "Add 3D bevel") {
                    put("style", "inner"); put("technique", "smooth"); put("depth", 180); put("size", 8); put("add", true)
                }),
            ) else null,
        )
        choice(
            "layer_fx",
            DESIGN,
            "Add non-destructive layer effects (drop shadow, outline, outer glow, gold gradient, or 3D bevel) to the active layer or text",
            "Which layer effect should be applied?",
            fxOptions,
        )?.let(tools::add)
        add(FX_CLEAR) {
            CraftAgentTool("clear_fx", DESIGN, "Remove all layer effects from the active layer", setOf(FX_CLEAR),
                edits = listOf(edit(FX_CLEAR, "Clear layer FX")))
        }
        if (TYPE_WARP in available) {
            val warpTextOptions = listOf(
                "arc" to "Curve text in a smooth arc",
                "arch" to "Arch text upward",
                "wave" to "Wave text smoothly",
                "flag" to "Flow text like a waving flag",
                "rise" to "Rise text diagonally",
                "bulge" to "Bulge text outward",
            ).map { (style, desc) ->
                CraftAgentOption(style, desc, listOf(edit(TYPE_WARP, "Warp text · $style") {
                    put("style", style); put("bend", 45); put("orientation", "horizontal")
                }))
            }
            choice("warp_text", DESIGN, "Curve or warp the active text layer", "Which curve style for the text?", warpTextOptions)?.let(tools::add)
        }
        add(TYPE_TO_SHAPE) {
            CraftAgentTool("text_to_vector", DESIGN, "Convert the active text layer into editable vector shapes", setOf(TYPE_TO_SHAPE),
                edits = listOf(edit(TYPE_TO_SHAPE, "Convert text to vector shape")))
        }
        if (SHAPE_CREATE in available && context.width >= 32 && context.height >= 32) {
            val bw = (context.width * 0.72).roundToInt().coerceAtLeast(32)
            val bh = (context.height * 0.16).roundToInt().coerceAtLeast(24)
            val bx = (context.width - bw) / 2
            val by = (context.height - bh) / 2
            val pad = (min(context.width, context.height) * 0.06).roundToInt().coerceAtLeast(3)
            val shapeOptions = listOf(
                CraftAgentOption(
                    "banner",
                    "A centered dark rounded banner bar",
                    listOf(edit(SHAPE_CREATE, "Add rounded banner") {
                        put("kind", "roundedRect")
                        putJsonArray("rect") { add(bx); add(by); add(bw); add(bh) }
                        put("radii", minOf(28, bw / 2, bh / 2))
                        put("fill", "#141414")
                    }),
                ),
                CraftAgentOption(
                    "frame",
                    "A crisp white border frame inset from the image edges",
                    listOf(edit(SHAPE_CREATE, "Add border frame") {
                        put("kind", "rect")
                        putJsonArray("rect") { add(pad); add(pad); add(context.width - pad * 2); add(context.height - pad * 2) }
                        put("fill", JsonNull)
                        putJsonObject("stroke") { put("width", (unit * 6).roundToInt().coerceIn(1, pad)); put("color", "#ffffff") }
                    }),
                ),
            )
            choice("add_shape", DESIGN, "Add a clean vector banner or frame shape layer", "Which graphic shape should be added?", shapeOptions)?.let(tools::add)
        }

        // ---- 6. STYLIZED EFFECTS ----
        add(OIL_PAINT) {
            CraftAgentTool("oil_paint", STYLE, "Turn the photo into a rich oil painting with smooth brushwork", setOf(OIL_PAINT),
                edits = listOf(edit(OIL_PAINT, "Oil Paint")))
        }
        add(EMBOSS) {
            CraftAgentTool("emboss", STYLE, "Give the photo a sculpted relief emboss look", setOf(EMBOSS),
                edits = listOf(edit(EMBOSS, "Emboss")))
        }
        add(LENS_FLARE) {
            CraftAgentTool("lens_flare", STYLE, "Add a bright cinematic sun lens flare", setOf(LENS_FLARE),
                edits = listOf(edit(LENS_FLARE, "Lens Flare")))
        }
        add(POSTERIZE) {
            amount("posterize", STYLE, "Posterize: reduce the photo to a few flat tones", POSTERIZE,
                "How strong should the poster effect be?", listOf(
                    "a subtle poster effect" to 10.0, "a clear poster effect" to 5.0, "a strong poster effect" to 3.0,
                )) { value ->
                val levels = value.roundToInt().coerceIn(2, 255)
                edit(POSTERIZE, "Posterize to $levels levels") { put("levels", levels) }
            }
        }
        add(MOSAIC) {
            amount("pixelate", STYLE, "Pixelate the photo into large square blocks", MOSAIC,
                "How large should the blocks be?", listOf(
                    "small blocks" to 8.0, "medium blocks" to 16.0, "large blocks" to 32.0,
                )) { value ->
                val cell = (value * unit).roundToInt().coerceIn(2, 200)
                edit(MOSAIC, "Pixelate $cell px") { put("cellSize", cell) }
            }
        }

        // One-step commands straight from the engine's registry.
        val covered = tools.flatMap { it.commandIds }.toSet() + setOf(CROP)
        catalog.capabilities.asSequence()
            .filter { it.id in available && it.id !in covered && it.id !in registryExcluded && it.id.length <= 100 }
            .filter { capability -> registryPrefixes.any { capability.id.startsWith(it) } }
            .filter { capability -> capability.parameters.trim().let { it.isEmpty() || it == "{}" } }
            .filterNot { localInstruction != null && it.id.startsWith("filter.gallery.") }
            .take(if (localInstruction == null) 24 else 4096)
            .forEach { capability ->
                val label = capability.label.trimEnd('…', '.', ' ').ifBlank { capability.id }
                val description = registryDescriptions[capability.id]
                    ?: (label + capability.menu.joinToString(" > ").let { if (it.isBlank()) "" else " ($it)" }).take(160)
                val family = registryFamily(capability.id)
                tools += CraftAgentTool("cmd.${capability.id}", registryGroup(capability.id), description,
                    setOf(capability.id), edits = listOf(CraftProposedEdit(capability.id, buildJsonObject {}, label)),
                    family = family ?: "cmd.${capability.id}", standalone = family == AUTO)
            }

        // Artistic Filter Gallery looks.
        catalog.capabilities.asSequence()
            .filter { it.id.startsWith("filter.gallery.") && it.id in available && it.id.length <= 100 }
            .map { capability ->
                val label = capability.label.trimEnd('…', '.', ' ').ifBlank { capability.id.substringAfterLast('.') }
                CraftAgentOption(capability.id.substringAfterLast('.'), "$label style", listOf(edit(capability.id, label)))
            }
            .distinctBy { it.id }
            .take(60)
            .toList()
            .let { styles ->
                choice("style", STYLE, "Turn the photo into an artwork in an artistic style, such as a sketch, a watercolour or a painting",
                    "Which artistic style does the request ask for?", styles)?.let(tools::add)
            }

        // ---- 7. SHAPE, WARP & GEOMETRY ----
        if (TRANSFORM_WARP in available) {
            val warpOptions = listOf(
                "arc" to "Bend into an arc",
                "wave" to "Apply a wave distortion",
                "bulge" to "Bulge outward in the middle",
                "fisheye" to "Fisheye wide-lens warp",
                "flag" to "Waving flag warp",
                "twist" to "Twisted swirl warp",
            ).map { (style, desc) ->
                CraftAgentOption(style, desc, listOf(edit(TRANSFORM_WARP, "Warp · $style") {
                    put("style", style); put("bend", 40); put("interpolation", "bicubic")
                }))
            }
            choice("warp", SHAPE, "Distort or bend the layer with a creative warp", "Which warp shape should be applied?", warpOptions)?.let(tools::add)
        }
        if (CROP in available) choice("crop", SHAPE, "Crop the photo so that only part of it is kept",
            "What shape or part should the crop keep?", cropOptions(context))?.let(tools::add)
        choice("rotate", SHAPE, "Rotate the whole photo", "Which way should the photo turn?", listOfNotNull(
            turn(available, "image.imageRotation.90cw", "right", "a quarter turn to the right (clockwise)", "Rotate 90° clockwise"),
            turn(available, "image.imageRotation.90ccw", "left", "a quarter turn to the left (counterclockwise)", "Rotate 90° counterclockwise"),
            turn(available, "image.imageRotation.180", "around", "upside down (a half turn)", "Rotate 180°"),
        ))?.let(tools::add)
        choice("flip", SHAPE, "Mirror the whole photo", "Which way should the photo be mirrored?", listOfNotNull(
            turn(available, "image.imageRotation.flipCanvasHorizontal", "horizontal", "left to right, like a mirror", "Flip horizontally"),
            turn(available, "image.imageRotation.flipCanvasVertical", "vertical", "top to bottom", "Flip vertically"),
        ))?.let(tools::add)

        if ((workshopFormats || localInstruction != null) && CROP in available && IMAGE_SIZE in available) {
            val options = CraftPhotoFormat.entries.mapNotNull { formatOption(context, it) }
            if (options.size >= 2 || (workshopFormats && options.isNotEmpty())) {
                val format = CraftAgentTool(
                    "format", SHAPE, "Fit the photo to an exact platform image size (X header, WhatsApp sticker, Instagram, Story, YouTube)",
                    setOf(CROP, IMAGE_SIZE),
                    CraftAgentParameter.Choice("What is the required output format?", options),
                    family = "crop",
                )
                // Each rectangle is relative to the original canvas, before any quarter turn.
                val rotation = tools.indexOfFirst { it.id == "rotate" }
                if (localInstruction != null && rotation >= 0) tools.add(rotation, format) else tools.add(format)
            }
        }

        return tools
    }

    /** Explicitly reviewed command set for fixed choices. No arbitrary registry entries. */
    val presetCommands: Set<String> = setOf(
        DESATURATE, BRIGHTNESS_CONTRAST, AUTO_TONE, REMOVE_BG, CROP, LOOKUP, VIBRANCE, REDUCE_NOISE, UNSHARP_MASK,
        EXPOSURE, SHADOWS_HIGHLIGHTS, CAMERA_RAW, PHOTO_FILTER, INVERT, GAUSSIAN_BLUR, ADD_NOISE, IMAGE_SIZE,
        IRIS_BLUR, TILT_SHIFT, MOSAIC, OIL_PAINT, EMBOSS, LENS_FLARE, POSTERIZE, CONTENT_AWARE_FILL,
        "image.imageRotation.90cw", "image.imageRotation.90ccw", "image.imageRotation.180",
        "image.imageRotation.flipCanvasHorizontal", "image.imageRotation.flipCanvasVertical",
    )

    // Only built-in looks are eligible. Never accept lookup files or LUT data from a model.
    private val lookups = listOf(
        Triple("tealOrange", "Teal & orange", "Cinematic teal shadows with orange highlights"),
        Triple("fadedFilm", "Faded film", "Soft vintage matte film"),
        Triple("warm", "Warm", "Golden warm colours"),
        Triple("cool", "Cool", "Crisp cool blue colours"),
        Triple("bleachBypass", "Bleach bypass", "Gritty desaturated contrast"),
        Triple("dayForNight", "Day for night", "Dark blue moonlit look"),
        Triple("monoContrast", "Monochrome contrast", "High contrast black and white"),
        Triple("crossProcess", "Cross process", "Shifted colours like cross-processed film"),
    ).map { (id, name, description) ->
        CraftAgentOption(id, "$name. $description", listOf(edit(LOOKUP, name) {
            put("lut", id)
            put("interpolation", "trilinear")
            put("dither", false)
        }))
    }

    private val ignoredTerms = setOf(
        "for", "the", "and", "then", "this", "with", "make", "photo", "image", "layer", "area", "selected", "active",
    )
    private val wordOrAspect = Regex("[a-z0-9]+(?::[0-9]+)?")
    private fun terms(value: String): Set<String> = wordOrAspect.findAll(value.lowercase()).map { it.value }
        .filter { it.length >= 3 && it !in ignoredTerms }
        .map {
            when (it) {
                "monochrome", "grayscale", "greyscale" -> "mono"
                "warmer", "warming" -> "warm"
                "cooler", "cooling" -> "cool"
                "mirror" -> "flip"
                "denoise" -> "noise"
                "colour" -> "color"
                "lut", "luts", "looks", "presets" -> "look"
                "bokeh" -> "blur"
                "horizontally" -> "horizontal"
                "vertically" -> "vertical"
                else -> it
            }
        }.toSet()

    /**
     * Build fixed, reviewable choices from the same parameter factories as D3. The words
     * only decide which descriptions fit in the request. The model can still abstain.
     */
    internal fun shortlist(
        catalog: CraftCatalog,
        context: CraftPhotoAgentContext,
        instruction: String,
        base: List<CraftCandidate>,
    ): List<CraftCandidate> {
        val allowed = catalog.copy(capabilities = catalog.capabilities.filter { it.id in presetCommands })
        val extras = mutableListOf<CraftCandidate>()
        for (tool in tools(allowed, context, workshopFormats = true)) {
            // Preserve stable IDs, amounts, labels and compound options for existing reviews.
            if (tool.id in setOf("brightness", "contrast", "black_white", "rotate")) continue
            fun option(id: String, description: String, edits: List<CraftProposedEdit>) {
                if (edits.isNotEmpty()) extras += CraftCandidate("photo.$id", description, edits)
            }
            when (val parameter = tool.parameter) {
                is CraftAgentParameter.Choice -> parameter.options.forEach { choice ->
                    if (tool.id == "crop" && choice.id in setOf("left", "right", "top", "bottom")) return@forEach
                    val id = if (tool.id == "color_lookup") "look" else tool.id
                    val hint = when (tool.id) {
                        "crop" -> "Crop to ${choice.description}"
                        "flip" -> "Flip ${choice.id}, ${choice.description}"
                        else -> choice.description
                    }
                    option("$id.${choice.id}", hint, choice.edits)
                }
                is CraftAgentParameter.Amount -> parameter.levels.forEachIndexed { i, level ->
                    val edits = parameter.edits(level.value)
                    val label = edits.singleOrNull()?.label ?: return@forEachIndexed
                    val id = when {
                        tool.id == "vibrance" && level.value == 35.0 -> "vibrance"
                        tool.id == "denoise" && level.value == 6.0 -> "denoise"
                        tool.id == "sharpen" && level.value == 90.0 -> "sharpen"
                        else -> "${tool.id}.$i"
                    }
                    option(id, "$label · ${level.description} on ${context.adjustmentTarget}", edits)
                }
                null -> option(tool.id, tool.description, tool.edits)
            }
        }
        // Prefer a varied set of common corrections over four half-crops and their
        // monochrome variants. An explicit match takes precedence over these defaults.
        val defaults = setOf(
            "photo.mono", "photo.auto_tone", "photo.remove_bg", "photo.vibrance", "photo.denoise", "photo.sharpen",
            "photo.crop.square", "photo.look.tealOrange", "photo.look.fadedFilm", "photo.look.warm", "photo.look.cool",
        )
        val requested = terms(instruction)
        val registry = CraftPhotoRegistryChoices.build(catalog, context)
            .filterNot { it.requiresSettings || it.edit.commandId in presetCommands }
            .map { CraftCandidate("photo.${it.id}", it.label, listOf(it.edit)) }
        return (base + extras + registry).map { candidate ->
            val matches = terms(candidate.id + " " + candidate.description).count(requested::contains)
            val preferred = candidate.id in defaults || candidate.id.startsWith("photo.adjust.")
            candidate to (2 * matches + if (preferred) 1 else 0)
        }.sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { candidate -> candidate.edits.map { it.commandId to it.parameters } }
            .take(19)
    }

    private const val AUTO = "auto"
    private fun registryFamily(command: String): String? = when {
        command.startsWith("image.auto") || command == "image.adjustments.equalize" -> AUTO
        command.startsWith("filter.blur.") -> "blur"
        command.startsWith("filter.sharpen.") -> "sharpen"
        else -> null
    }

    private fun registryGroup(command: String): String = when {
        command == "image.autoColor" -> COLOR
        command.startsWith("image.") -> LIGHT
        command.startsWith("filter.blur.") || command.startsWith("filter.sharpen.") || command.startsWith("filter.noise.") -> DETAIL
        else -> STYLE
    }

    private fun edit(command: String, label: String, parameters: JsonObjectBuilder.() -> Unit = {}) =
        CraftProposedEdit(command, buildJsonObject(parameters), label)

    private fun amount(
        id: String,
        group: String,
        description: String,
        command: String,
        question: String,
        levels: List<Pair<String, Double>>,
        family: String = id,
        build: (Double) -> CraftProposedEdit?,
    ) = CraftAgentTool(id, group, description, setOf(command),
        CraftAgentParameter.Amount(question, levels.map { CraftAgentLevel(it.first, it.second) }) { value ->
            listOfNotNull(build(value))
        }, family = family)

    /** A choice needs two options; a single available option becomes a plain one-step tool. */
    private fun buildChoice(id: String, group: String, description: String, question: String, options: List<CraftAgentOption>, retainId: Boolean): CraftAgentTool? {
        val commands = options.flatMap { option -> option.edits.map { it.commandId } }.toSet()
        return when {
            options.isEmpty() -> null
            options.size == 1 && !retainId -> CraftAgentTool(id, group, "$description: ${options[0].description}", commands, edits = options[0].edits)
            else -> CraftAgentTool(id, group, description, commands, CraftAgentParameter.Choice(question, options))
        }
    }

    private fun turn(available: Set<String>, command: String, id: String, description: String, label: String): CraftAgentOption? =
        if (command in available) CraftAgentOption(id, description, listOf(edit(command, label))) else null

    private fun bipolar(lower: String, higher: String, strong: Double, medium: Double, slight: Double) = listOf(
        "much $lower" to -strong, lower to -medium, "slightly $lower" to -slight,
        "slightly $higher" to slight, higher to medium, "much $higher" to strong,
    )

    private fun cropOptions(context: CraftPhotoAgentContext): List<CraftAgentOption> {
        val w = context.width
        val h = context.height
        fun option(id: String, description: String, label: String, x: Int, y: Int, width: Int, height: Int): CraftAgentOption? {
            if (width < 1 || height < 1 || x < 0 || y < 0 || x + width > w || y + height > h) return null
            if (width == w && height == h) return CraftAgentOption(id, description, emptyList())
            return CraftAgentOption(id, description, listOf(edit(CROP, label) {
                put("x", x); put("y", y); put("width", width); put("height", height)
            }))
        }
        fun centred(id: String, description: String, label: String, across: Int, down: Int): CraftAgentOption? {
            val width = min(w.toLong(), h.toLong() * across / down).toInt()
            val height = min(h.toLong(), w.toLong() * down / across).toInt()
            return option(id, description, label, (w - width) / 2, (h - height) / 2, width, height)
        }
        return listOfNotNull(
            centred("square", "a square: crop to a 1:1 square", "Crop · centred square", 1, 1),
            option("left", "keep only the left half", "Crop · keep left half", 0, 0, w / 2, h),
            option("right", "keep only the right half", "Crop · keep right half", w / 2, 0, w - w / 2, h),
            option("top", "keep only the top half", "Crop · keep top half", 0, 0, w, h / 2),
            option("bottom", "keep only the bottom half", "Crop · keep bottom half", 0, h / 2, w, h - h / 2),
            centred("portrait", "an upright 4:5 shape", "Crop · centred 4:5", 4, 5),
            centred("wide", "a wide 16:9 shape", "Crop · centred 16:9", 16, 9),
            centred("tall", "a tall 9:16 shape for stories", "Crop · centred 9:16", 9, 16),
            exactCrop(context, 3, 1)?.let { CraftAgentOption("header", "a 3:1 profile banner", it) },
            option("tighter", "trim a little off every side", "Crop · trim the edges",
                w / 10, h / 10, w - 2 * (w / 10), h - 2 * (h / 10)),
        )
    }

    private fun exactCrop(context: CraftPhotoAgentContext, across: Int, down: Int): List<CraftProposedEdit>? {
        val unitScale = min(context.width / across, context.height / down)
        if (unitScale <= 0) return null
        val width = unitScale * across
        val height = unitScale * down
        if (width == context.width && height == context.height) return emptyList()
        return listOf(edit(CROP, "Crop · centred $across:$down") {
            put("x", (context.width - width) / 2)
            put("y", (context.height - height) / 2)
            put("width", width)
            put("height", height)
        })
    }

    private fun formatOption(context: CraftPhotoAgentContext, format: CraftPhotoFormat): CraftAgentOption? {
        val crop = exactCrop(context, format.aspectWidth, format.aspectHeight) ?: return null
        val unitScale = min(context.width / format.aspectWidth, context.height / format.aspectHeight)
        val croppedWidth = unitScale * format.aspectWidth
        val croppedHeight = unitScale * format.aspectHeight
        val edits = if (croppedWidth == format.width && croppedHeight == format.height) crop else crop + edit(
            IMAGE_SIZE, "Resize · ${format.dimensions} px",
        ) {
            put("width", format.width)
            put("height", format.height)
            put("resample", "automatic")
        }
        val label = when (format) {
            CraftPhotoFormat.X_HEADER -> "X or Twitter profile header"
            CraftPhotoFormat.WHATSAPP_STICKER_SIZE -> "WhatsApp sticker dimensions"
            CraftPhotoFormat.INSTAGRAM_SQUARE -> "Instagram square post"
            CraftPhotoFormat.INSTAGRAM_PORTRAIT -> "Instagram 4:5 portrait post"
            CraftPhotoFormat.STORY_REEL -> "Instagram / TikTok 9:16 Story"
            CraftPhotoFormat.YOUTUBE_THUMBNAIL -> "YouTube 16:9 thumbnail"
        }
        return CraftAgentOption(format.wireId, "$label at ${format.dimensions} pixels", edits)
    }

    private fun signed(value: Int): String = if (value > 0) "+$value" else "$value"
    private fun signed(value: Double): String = if (value > 0) "+$value" else "$value"
    private fun tenth(value: Double): Double = (value * 10).roundToInt() / 10.0
}
