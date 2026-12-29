package dev.hearth.core.model

/** App-provided starting points. A copy becomes a saved recipe only when the user saves it. */
enum class CraftStarterTemplate(val id: String, val recipe: CraftEditRecipe) {
    AUTO_ENHANCE(
        "auto-enhance",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_AUTO_TONE),
                CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 22.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 75.0),
            )
        ),
    ),
    REMOVE_BACKGROUND(
        "remove-background",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_REMOVE_BG),
            )
        ),
    ),
    PORTRAIT_BOKEH(
        "portrait-bokeh",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_BLUR_BG, amount = 10.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 14.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -24.0),
            )
        ),
    ),
    CINEMATIC_MOODY(
        "cinematic-moody",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 18.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_CLARITY, amount = 28.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -35.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 6.0),
            )
        ),
    ),
    ARABIC_CALLIGRAPHY_TITLE(
        "arabic-title",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_TEXT, option = "amiri", text = "جمال التفاصيل"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "drop_shadow"),
            )
        ),
    ),
    VECTORIZE_LOGO(
        "vectorize-logo",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "logo"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "gold_gradient"),
            )
        ),
    ),
    VECTORIZE_STICKER(
        "vectorize-sticker",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "sticker"),
                CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "outline"),
            )
        ),
    ),
    BOOST_COLORS(
        "boost-colors",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_SATURATION, amount = 18.0),
                CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 8.0),
            )
        ),
    ),
    SOFT_MONOCHROME(
        "soft-monochrome",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.PHOTO_MONO),
                CraftRecipeStep(CraftRecipeTool.PHOTO_BLUR, amount = 4.0),
            )
        ),
    ),
    SQUARE_CROP(
        "square-crop",
        CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.PHOTO_CROP, option = "square"))),
    ),
    X_HEADER(
        "x-header",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(
                    CraftRecipeTool.PHOTO_FORMAT,
                    option = CraftPhotoFormat.X_HEADER.wireId,
                )
            )
        ),
    ),
    WHATSAPP_STICKER_SIZE(
        "whatsapp-sticker-size",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(
                    CraftRecipeTool.PHOTO_FORMAT,
                    option = CraftPhotoFormat.WHATSAPP_STICKER_SIZE.wireId,
                )
            )
        ),
    ),
    CINEMATIC_CLIP(
        "cinematic-clip",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.VIDEO_CONTRAST, amount = 20.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_WARMTH, amount = 18.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_VINTAGE, amount = 25.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_GRAIN, amount = 12.0, range = CraftRecipeRange()),
            )
        ),
    ),
    VIVID_CLIP(
        "vivid-clip",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.VIDEO_SATURATION, amount = 28.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_CONTRAST, amount = 15.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_SHARPEN, amount = 30.0, range = CraftRecipeRange()),
            )
        ),
    ),
    RETRO_FILM_CLIP(
        "retro-film-clip",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(CraftRecipeTool.VIDEO_VINTAGE, amount = 55.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_WARMTH, amount = 22.0, range = CraftRecipeRange()),
                CraftRecipeStep(CraftRecipeTool.VIDEO_GRAIN, amount = 28.0, range = CraftRecipeRange()),
            )
        ),
    ),
    MONO_CLIP(
        "mono-clip",
        CraftEditRecipe(
            listOf(CraftRecipeStep(CraftRecipeTool.VIDEO_MONO, range = CraftRecipeRange()))
        ),
    ),
    BRIGHTEN_CLIP(
        "brighten-clip",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(
                    CraftRecipeTool.VIDEO_BRIGHTNESS,
                    amount = 15.0,
                    range = CraftRecipeRange(),
                )
            )
        ),
    ),
    SOFTEN_CLIP(
        "soften-clip",
        CraftEditRecipe(
            listOf(
                CraftRecipeStep(
                    CraftRecipeTool.VIDEO_BLUR,
                    amount = 8.0,
                    range = CraftRecipeRange(),
                )
            )
        ),
    ),
}
