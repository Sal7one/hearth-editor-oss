package dev.hearth.core.model

import kotlinx.serialization.Serializable

/**
 * A portable description of a user-visible edit. It contains neither a native command nor a project
 * ID.
 */
@Serializable
enum class CraftRecipeTool(
    val kind: MediaProjectKind,
    val wireId: String,
    val amountRange: ClosedFloatingPointRange<Double>? = null,
    val options: List<String> = emptyList(),
) {
    PHOTO_MONO(MediaProjectKind.PHOTO, "black_white"),
    PHOTO_INVERT(MediaProjectKind.PHOTO, "invert"),
    PHOTO_AUTO_TONE(MediaProjectKind.PHOTO, "auto_tone"),
    PHOTO_REMOVE_BG(MediaProjectKind.PHOTO, "remove_bg"),
    PHOTO_OIL_PAINT(MediaProjectKind.PHOTO, "oil_paint"),
    PHOTO_BRIGHTNESS(MediaProjectKind.PHOTO, "brightness", -70.0..70.0),
    PHOTO_CONTRAST(MediaProjectKind.PHOTO, "contrast", -45.0..60.0),
    PHOTO_EXPOSURE(MediaProjectKind.PHOTO, "exposure", -1.5..1.5),
    PHOTO_SHADOWS(MediaProjectKind.PHOTO, "shadows", 5.0..80.0),
    PHOTO_HIGHLIGHTS(MediaProjectKind.PHOTO, "highlights", 5.0..80.0),
    PHOTO_SATURATION(MediaProjectKind.PHOTO, "saturation", -70.0..70.0),
    PHOTO_VIBRANCE(MediaProjectKind.PHOTO, "vibrance", -70.0..70.0),
    PHOTO_WARMTH(MediaProjectKind.PHOTO, "warmth", -60.0..60.0),
    PHOTO_CLARITY(MediaProjectKind.PHOTO, "clarity", -60.0..80.0),
    PHOTO_DEHAZE(MediaProjectKind.PHOTO, "dehaze", -40.0..80.0),
    PHOTO_VIGNETTE(MediaProjectKind.PHOTO, "vignette", -80.0..80.0),
    PHOTO_BLUR(MediaProjectKind.PHOTO, "blur", 0.5..16.0),
    PHOTO_BLUR_BG(MediaProjectKind.PHOTO, "blur_bg", 2.0..24.0),
    PHOTO_SHARPEN(MediaProjectKind.PHOTO, "sharpen", 20.0..250.0),
    PHOTO_DENOISE(MediaProjectKind.PHOTO, "denoise", 1.0..10.0),
    PHOTO_GRAIN(MediaProjectKind.PHOTO, "grain", 1.0..25.0),
    PHOTO_WARP(
        MediaProjectKind.PHOTO,
        "warp",
        options = listOf("arc", "wave", "bulge", "fisheye", "flag", "twist"),
    ),
    PHOTO_TEXT(
        MediaProjectKind.PHOTO,
        "text",
        options = listOf("amiri", "reem_kufi", "aref_ruqaa", "cairo", "rakkas"),
    ),
    PHOTO_LAYER_FX(
        MediaProjectKind.PHOTO,
        "layer_fx",
        options = listOf("drop_shadow", "outline", "outer_glow", "gold_gradient", "bevel_3d"),
    ),
    PHOTO_VECTORIZE(
        MediaProjectKind.PHOTO,
        "vectorize",
        options = listOf("logo", "diagram", "sketch", "poster", "sticker"),
    ),
    PHOTO_CROP(
        MediaProjectKind.PHOTO,
        "crop",
        options =
            listOf(
                "square",
                "portrait",
                "wide",
                "tall",
                "header",
                "left",
                "right",
                "top",
                "bottom",
                "tighter",
            ),
    ),
    PHOTO_FORMAT(
        MediaProjectKind.PHOTO,
        "format",
        options = CraftPhotoFormat.entries.map { it.wireId },
    ),
    PHOTO_ROTATE(MediaProjectKind.PHOTO, "rotate", options = listOf("right", "left", "around")),
    PHOTO_FLIP(MediaProjectKind.PHOTO, "flip", options = listOf("horizontal", "vertical")),
    VIDEO_FILM_LOOK(
        MediaProjectKind.VIDEO,
        "film_look",
        1.0..200.0,
        options = CraftRecipeFilmLook.entries.map { it.wireId },
    ),
    VIDEO_MONO(MediaProjectKind.VIDEO, "black_white"),
    VIDEO_INVERT(MediaProjectKind.VIDEO, "invert"),
    VIDEO_MIRROR(MediaProjectKind.VIDEO, "mirror"),
    VIDEO_BRIGHTNESS(MediaProjectKind.VIDEO, "brightness", -60.0..60.0),
    VIDEO_CONTRAST(MediaProjectKind.VIDEO, "contrast", -60.0..60.0),
    VIDEO_SATURATION(MediaProjectKind.VIDEO, "saturation", -60.0..60.0),
    VIDEO_WARMTH(MediaProjectKind.VIDEO, "warmth", -60.0..60.0),
    VIDEO_VINTAGE(MediaProjectKind.VIDEO, "vintage", 5.0..90.0),
    VIDEO_BLUR(MediaProjectKind.VIDEO, "blur", 1.0..60.0),
    VIDEO_SHARPEN(MediaProjectKind.VIDEO, "sharpen", 10.0..100.0),
    VIDEO_GRAIN(MediaProjectKind.VIDEO, "grain", 5.0..50.0),
    VIDEO_VOLUME(MediaProjectKind.VIDEO, "volume", -12.0..12.0),
    VIDEO_MUTE(MediaProjectKind.VIDEO, "mute"),
    VIDEO_TITLE(MediaProjectKind.VIDEO, "title", options = listOf("bottom", "middle", "top")),
}

/** Portable IDs used by both recipe editors. The automation layer maps them to FilmCraft. */
enum class CraftRecipeFilmLook(
    val wireId: String,
    private val en: String,
    private val ar: String,
    private val zh: String,
) {
    TEAL_ORANGE("teal_orange", "Teal & orange", "تركوازي وبرتقالي", "青橙"),
    WARM_FILM("warm_film", "Warm film", "فيلم دافئ", "暖色胶片"),
    COOL_BLUE("cool_blue", "Cool blue", "أزرق بارد", "冷蓝"),
    BLEACH_BYPASS("bleach_bypass", "Bleach bypass", "تجاوز التبييض", "漂白跳过"),
    FADED_MATTE("faded_matte", "Faded matte", "باهت ومطفي", "哑光褪色"),
    MONOCHROME("monochrome", "Monochrome", "أحادي اللون", "单色"),
    GOLDEN_HOUR("golden_hour", "Golden hour", "الساعة الذهبية", "黄金时刻"),
    NIGHT("night", "Night", "ليلي", "夜晚");

    fun label(language: AppLanguage) = when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

    companion object {
        fun fromWireId(id: String?) = entries.firstOrNull { it.wireId == id }
    }
}

/** Half-open FilmCraft ticks relative to the target clip. Null ends at the clip boundary. */
@Serializable
data class CraftRecipeRange(val from: Long = 0, val to: Long? = null) {
    init {
        require(
            from in 0 until CraftRecipeTime.MAX_TICKS &&
                (to == null || to in (from + 1)..CraftRecipeTime.MAX_TICKS)
        ) {
            "Choose an end after the start."
        }
    }
}

@Serializable
data class CraftRecipeStep(
    val tool: CraftRecipeTool,
    val amount: Double? = null,
    val option: String? = null,
    val range: CraftRecipeRange? = null,
    val text: String? = null,
) {
    init {
        val bounds = tool.amountRange
        require(
            if (bounds == null) amount == null
            else amount != null && amount.isFinite() && amount != 0.0 && amount in bounds
        ) {
            "Enter a nonzero amount within the tool's range."
        }
        if (tool == CraftRecipeTool.VIDEO_FILM_LOOK) {
            require(amount != null && amount % 1.0 == 0.0) { "Use whole percentages for film strength." }
        }
        require(if (tool.options.isEmpty()) option == null else option in tool.options) {
            "Choose a supported option."
        }
        require((tool.kind == MediaProjectKind.VIDEO) == (range != null))
        val acceptsText = tool == CraftRecipeTool.VIDEO_TITLE || tool == CraftRecipeTool.PHOTO_TEXT
        require(
            if (acceptsText)
                text != null &&
                    text.isNotBlank() &&
                    text.length <= 160 &&
                    text.none { it.isISOControl() }
            else text == null
        ) {
            "Enter a one-line title (up to 160 characters)."
        }
    }
}

@Serializable
data class CraftEditRecipe(val steps: List<CraftRecipeStep>) {
    val kind: MediaProjectKind
        get() = steps.first().tool.kind

    init {
        require(steps.size in 1..MAX_STEPS && steps.all { it.tool.kind == kind }) {
            "Choose up to $MAX_STEPS steps for one editor."
        }
        require(steps.map { it.tool }.distinct().size == steps.size) {
            "Use each tool once in a recipe."
        }
        val crop = steps.indexOfFirst { it.tool == CraftRecipeTool.PHOTO_CROP }
        require(
            crop < 0 ||
                steps.take(crop).none {
                    it.tool == CraftRecipeTool.PHOTO_ROTATE || it.tool == CraftRecipeTool.PHOTO_FLIP
                }
        ) {
            "Move Crop before rotation or flipping."
        }
        val format = steps.indexOfFirst { it.tool == CraftRecipeTool.PHOTO_FORMAT }
        require(
            format < 0 ||
                (format == steps.lastIndex &&
                    steps.take(format).none {
                        it.tool == CraftRecipeTool.PHOTO_CROP ||
                            it.tool == CraftRecipeTool.PHOTO_ROTATE
                    })
        ) {
            "Put the output format last. It sets the crop and size."
        }
    }

    companion object {
        const val MAX_STEPS = 8
    }
}

@Serializable
enum class CraftRecipeCollection {
    TEMPLATE,
    WORKFLOW,
}

@Serializable
data class SavedCraftRecipe(
    override val id: String,
    val name: String,
    val collection: CraftRecipeCollection,
    val recipe: CraftEditRecipe,
    val updatedAtEpochMs: Long,
) : IdentifiedRecord {
    init {
        requireId(id)
        require(name.isNotBlank() && name.length <= 100 && name.none { it.isISOControl() })
        require(updatedAtEpochMs >= 0)
    }
}
