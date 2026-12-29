package dev.hearth.feature.workflows

import androidx.compose.ui.graphics.Color
import dev.hearth.core.model.*
import dev.hearth.core.ui.HearthIconName

/** Switchable layout views for the Agentic Studio showcase & marketing screen. */
enum class AgenticViewMode {
    SHOWCASE,
    PIPELINE,
    GRID,
}

/** Curated accent color moods tailored for studio screen recordings and custom views. */
enum class AgenticMood(
    val accent: Color,
    val secondary: Color,
    val glow: Color,
) {
    EMBER(Color(0xFFFF6B35), Color(0xFFFFBC42), Color(0xFFFF5A1F)),
    GOLD(Color(0xFFF5C451), Color(0xFFFF8F4C), Color(0xFFE6A82E)),
    CYAN(Color(0xFF38D9C0), Color(0xFF4E8CFF), Color(0xFF1EC8B5)),
    AMETHYST(Color(0xFFA855F7), Color(0xFFEC4899), Color(0xFF8B5CF6)),
}

enum class AgenticCategory {
    ALL,
    VECTORIZE,
    DESIGN,
    PHOTO_AI,
    VIDEO,
    CUSTOM,
}

enum class AgenticArtworkStyle {
    SVG_TRACE,
    LAYER_EXPLODE,
    STICKER_CUTOUT,
    ARABIC_FOIL,
    PORTRAIT_BOKEH,
    SPLIT_WIPE,
    SOCIAL_FRAMES,
    VIDEO_TIMELINE,
    VIDEO_OVERLAY,
    CUSTOM_PIPELINE,
}

data class AgenticPipelineNode(
    val title: String,
    val subtitle: String,
    val engineTag: String,
    val icon: HearthIconName,
)

data class AgenticWorkflowCardModel(
    val id: String,
    val title: String,
    val tagline: String,
    val category: AgenticCategory,
    val kind: MediaProjectKind,
    val engineBadge: String,
    val highlightChip: String,
    val artwork: AgenticArtworkStyle,
    val accent: Color,
    val secondaryAccent: Color,
    val nodes: List<AgenticPipelineNode>,
    val recipe: CraftEditRecipe,
    val isCustom: Boolean = false,
    val savedRecipeId: String? = null,
)

data class AgenticTargetProject(
    val id: String,
    val title: String,
    val photo: Boolean,
    val updatedLabel: String = "",
)

data class AgenticStudioUiState(
    val language: AppLanguage = AppLanguage.EN,
    val savedWorkflows: List<SavedCraftRecipe> = emptyList(),
    val targetProjects: List<AgenticTargetProject> = emptyList(),
    val svgServerConfigured: Boolean = false,
    val svgServerLabel: String = "",
    val cloudConfiguredCount: Int = 0,
    val d3LocalReady: Boolean = false,
    val layerGenConfigured: Boolean = false,
    val layerGenLabel: String = "",
    /** Provider and model shown to the sender. Null until a configured cloud model is selected. */
    val cloudModelLabel: String? = null,
)

sealed interface AgenticStudioAction {
    data object Home : AgenticStudioAction
    data object Library : AgenticStudioAction
    data object Jobs : AgenticStudioAction
    data object Settings : AgenticStudioAction
    data object OpenAiModels : AgenticStudioAction
    data object ChooseChatModel : AgenticStudioAction
    data class AskProject(val projectId: String, val text: String) : AgenticStudioAction
    data class OpenChat(val projectId: String) : AgenticStudioAction
    data class ImportChat(val photo: Boolean) : AgenticStudioAction
    data class RunOnProject(val projectId: String, val title: String, val recipe: CraftEditRecipe) :
        AgenticStudioAction
    data class ImportAndRun(val photo: Boolean, val title: String, val recipe: CraftEditRecipe) :
        AgenticStudioAction
    data class SaveCustomWorkflow(
        val name: String,
        val recipe: CraftEditRecipe,
        val existingId: String? = null,
    ) : AgenticStudioAction
    data class DeleteCustomWorkflow(val id: String) : AgenticStudioAction
}

internal fun agenticText(language: AppLanguage, en: String, ar: String, zh: String): String =
    when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

internal fun flagshipAgenticWorkflows(language: AppLanguage): List<AgenticWorkflowCardModel> {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    fun starter(
        id: String,
        title: String,
        summary: String,
        category: AgenticCategory,
        artwork: AgenticArtworkStyle,
        mood: AgenticMood,
        vararg steps: CraftRecipeStep,
    ): AgenticWorkflowCardModel {
        val recipe = CraftEditRecipe(steps.toList())
        return AgenticWorkflowCardModel(
            id = "flagship-$id",
            title = title,
            tagline = summary,
            category = category,
            kind = recipe.kind,
            engineBadge = recipe.engineBadge(),
            highlightChip = tr("${steps.size} steps", "${steps.size} خطوات", "${steps.size} 步"),
            artwork = artwork,
            accent = mood.accent,
            secondaryAccent = mood.secondary,
            nodes = recipe.nodes(language),
            recipe = recipe,
        )
    }

    return listOf(
        starter(
            "social-launch",
            tr("Vertical story", "قصة عمودية", "竖屏故事"),
            tr(
                "Balance light, lift color and sharpen. Center crop to 1080 × 1920.",
                "وازن الإضاءة وعزّز الألوان والحدة واقصص من المنتصف بمقاس 1080 × 1920.",
                "平衡光线，增强色彩和锐度，然后居中裁剪至 1080 × 1920。",
            ),
            AgenticCategory.DESIGN, AgenticArtworkStyle.SOCIAL_FRAMES, AgenticMood.CYAN,
            CraftRecipeStep(CraftRecipeTool.PHOTO_AUTO_TONE),
            CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 18.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 75.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_FORMAT, option = CraftPhotoFormat.STORY_REEL.wireId),
        ),
        starter(
            "video-cinema",
            tr("Warm film grade", "مظهر فيلم دافئ", "暖调胶片"),
            tr(
                "Add contrast and warmth, soften the blacks and add fine grain.",
                "عزّز التباين والدفء وخفف السواد وأضف تحبّبًا خفيفًا.",
                "增强对比和暖色，提亮暗部并加入细腻颗粒。",
            ),
            AgenticCategory.VIDEO, AgenticArtworkStyle.VIDEO_TIMELINE, AgenticMood.EMBER,
            CraftRecipeStep(CraftRecipeTool.VIDEO_CONTRAST, amount = 20.0, range = CraftRecipeRange()),
            CraftRecipeStep(CraftRecipeTool.VIDEO_WARMTH, amount = 18.0, range = CraftRecipeRange()),
            CraftRecipeStep(CraftRecipeTool.VIDEO_VINTAGE, amount = 26.0, range = CraftRecipeRange()),
            CraftRecipeStep(CraftRecipeTool.VIDEO_GRAIN, amount = 12.0, range = CraftRecipeRange()),
        ),
        starter(
            "portrait-bokeh",
            tr("Warm portrait", "بورتريه دافئ", "暖色人像"),
            tr(
                "Blur the background, warm the colors and darken the edges.",
                "موّه الخلفية وأضف دفئًا للألوان وعتّم الحواف.",
                "虚化背景，增强暖色并压暗边缘。",
            ),
            AgenticCategory.PHOTO_AI, AgenticArtworkStyle.PORTRAIT_BOKEH, AgenticMood.GOLD,
            CraftRecipeStep(CraftRecipeTool.PHOTO_BLUR_BG, amount = 12.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 16.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 22.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -24.0),
        ),
        starter(
            "video-launch-title",
            tr("Launch reel title", "عنوان ريلز", "短片标题"),
            tr(
                "Add a lower-third title over a sharper, more vivid clip. Customize the words and timing.",
                "أضف عنوانًا أسفل المقطع مع تحسين الألوان والحدة. خصّص النص والتوقيت.",
                "提升色彩和锐度，在画面下方添加标题。可自定义文字和时间。",
            ),
            AgenticCategory.VIDEO, AgenticArtworkStyle.VIDEO_OVERLAY, AgenticMood.CYAN,
            CraftRecipeStep(CraftRecipeTool.VIDEO_SATURATION, amount = 24.0, range = CraftRecipeRange()),
            CraftRecipeStep(CraftRecipeTool.VIDEO_SHARPEN, amount = 30.0, range = CraftRecipeRange()),
            CraftRecipeStep(
                CraftRecipeTool.VIDEO_TITLE, option = "bottom", range = CraftRecipeRange(),
                text = tr("HEARTH STUDIO", "استوديو هيرث", "HEARTH 工作室"),
            ),
        ),
        starter(
            "product-cutout",
            tr("Product cutout", "عزل المنتج", "商品抠图"),
            tr(
                "Remove the background and fit a square 1080 × 1080 post.",
                "أزل الخلفية وجهّز منشورًا مربعًا بمقاس 1080 × 1080.",
                "移除背景，裁剪为 1080 × 1080 方形帖子。",
            ),
            AgenticCategory.DESIGN, AgenticArtworkStyle.STICKER_CUTOUT, AgenticMood.CYAN,
            CraftRecipeStep(CraftRecipeTool.PHOTO_REMOVE_BG),
            CraftRecipeStep(CraftRecipeTool.PHOTO_FORMAT, option = CraftPhotoFormat.INSTAGRAM_SQUARE.wireId),
        ),
        starter(
            "video-opening",
            tr("Monochrome intro", "مقدمة بالأبيض والأسود", "黑白开场"),
            tr(
                "Make the first two seconds black and white. Choose a clip longer than two seconds.",
                "حوّل أول ثانيتين إلى الأبيض والأسود. اختر مقطعًا أطول من ثانيتين.",
                "将前两秒转为黑白。请选择长于两秒的片段。",
            ),
            AgenticCategory.VIDEO, AgenticArtworkStyle.VIDEO_TIMELINE, AgenticMood.AMETHYST,
            CraftRecipeStep(
                CraftRecipeTool.VIDEO_MONO,
                range = CraftRecipeRange(to = 2 * CraftRecipeTime.TICKS_PER_SECOND),
            ),
        ),
        starter(
            "editorial-grade",
            tr("Editorial grain", "تحبّب وتباين", "质感颗粒"),
            tr(
                "Balance the light, increase contrast and clarity, then add a vignette and grain.",
                "وازن الإضاءة وزِد التباين والوضوح ثم أضف تعتيم الحواف والتحبّب.",
                "平衡光线，增强对比和清晰度，加入暗角与颗粒。",
            ),
            AgenticCategory.PHOTO_AI, AgenticArtworkStyle.SPLIT_WIPE, AgenticMood.AMETHYST,
            CraftRecipeStep(CraftRecipeTool.PHOTO_AUTO_TONE),
            CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 18.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_CLARITY, amount = 28.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -34.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 6.0),
        ),
        starter(
            "video-quiet",
            tr("Quieter sunset clip", "غروب بصوت أخفض", "低音量日落片段"),
            tr(
                "Apply the Golden hour look at 70% and lower the linked audio by 6 dB.",
                "طبّق مظهر الساعة الذهبية بقوة 70٪ واخفض الصوت المرتبط بمقدار 6 ديسيبل.",
                "应用 70% 黄金时刻风格，将关联音频降低 6 dB。",
            ),
            AgenticCategory.VIDEO, AgenticArtworkStyle.VIDEO_TIMELINE, AgenticMood.GOLD,
            CraftRecipeStep(
                CraftRecipeTool.VIDEO_FILM_LOOK, amount = 70.0,
                option = CraftRecipeFilmLook.GOLDEN_HOUR.wireId, range = CraftRecipeRange(),
            ),
            CraftRecipeStep(CraftRecipeTool.VIDEO_VOLUME, amount = -6.0, range = CraftRecipeRange()),
        ),
        starter(
            "arabic-poster",
            tr("Arabic poster", "ملصق عربي", "阿拉伯文海报"),
            tr(
                "Darken the edges, add a centered Rakkas headline and apply a gold gradient.",
                "عتّم الحواف وأضف عنوانًا في الوسط بخط رقّاص مع تدرّج ذهبي.",
                "压暗边缘，居中添加 Rakkas 标题并应用金色渐变。",
            ),
            AgenticCategory.DESIGN, AgenticArtworkStyle.ARABIC_FOIL, AgenticMood.GOLD,
            CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -28.0),
            CraftRecipeStep(CraftRecipeTool.PHOTO_TEXT, option = "rakkas", text = "جمال التفاصيل"),
            CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "gold_gradient"),
        ),
        starter(
            "svg-gold-logo",
            tr("Gold SVG logo", "شعار SVG ذهبي", "金色 SVG 徽标"),
            tr(
                "Trace the canvas with Unlimited-SVG and add a gold gradient to the new layer.",
                "تتبّع اللوحة باستخدام Unlimited-SVG وأضف تدرّجًا ذهبيًا إلى الطبقة الجديدة.",
                "使用 Unlimited-SVG 描摹画布，为新图层添加金色渐变。",
            ),
            AgenticCategory.VECTORIZE, AgenticArtworkStyle.SVG_TRACE, AgenticMood.EMBER,
            CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "logo"),
            CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "gold_gradient"),
        ),
        starter(
            "sticker-factory",
            tr("SVG sticker", "ملصق SVG", "SVG 贴纸"),
            tr(
                "Trace a cutout with Unlimited-SVG and add a sticker outline to the new layer.",
                "تتبّع العنصر المعزول باستخدام Unlimited-SVG وأضف حدود ملصق إلى الطبقة الجديدة.",
                "使用 Unlimited-SVG 描摹抠图，给新图层添加贴纸描边。",
            ),
            AgenticCategory.VECTORIZE, AgenticArtworkStyle.STICKER_CUTOUT, AgenticMood.CYAN,
            CraftRecipeStep(CraftRecipeTool.PHOTO_VECTORIZE, option = "sticker"),
            CraftRecipeStep(CraftRecipeTool.PHOTO_LAYER_FX, option = "outline"),
        ),
    )
}

private fun CraftEditRecipe.engineBadge() = when {
    steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE } -> "Unlimited-SVG · PhotoCraft"
    kind == MediaProjectKind.PHOTO -> "PhotoCraft"
    else -> "FilmCraft"
}

private fun CraftEditRecipe.nodes(language: AppLanguage) = steps.map { step ->
    val icon = when (step.tool) {
        CraftRecipeTool.PHOTO_VECTORIZE -> HearthIconName.Vectorize
        CraftRecipeTool.PHOTO_REMOVE_BG, CraftRecipeTool.PHOTO_BLUR_BG -> HearthIconName.Select
        CraftRecipeTool.PHOTO_TEXT, CraftRecipeTool.VIDEO_TITLE -> HearthIconName.Text
        CraftRecipeTool.PHOTO_LAYER_FX -> HearthIconName.Sparkles
        CraftRecipeTool.PHOTO_CROP, CraftRecipeTool.PHOTO_FORMAT -> HearthIconName.Crop
        CraftRecipeTool.VIDEO_FILM_LOOK -> HearthIconName.Filter
        CraftRecipeTool.VIDEO_VOLUME, CraftRecipeTool.VIDEO_MUTE -> HearthIconName.Audio
        else -> if (kind == MediaProjectKind.PHOTO) HearthIconName.Adjust else HearthIconName.Video
    }
    val engine = when {
        step.tool == CraftRecipeTool.PHOTO_VECTORIZE -> "Unlimited-SVG"
        kind == MediaProjectKind.PHOTO -> "PhotoCraft"
        else -> "FilmCraft"
    }
    val detail = listOfNotNull(
        step.option?.let { step.tool.agenticOptionLabel(it, language) },
        step.amount?.let { step.tool.agenticAmountLabel(it) },
        step.text,
        step.range?.let { range ->
            val start = CraftRecipeTime.formatSeconds(range.from)
            val end = range.to?.let(CraftRecipeTime::formatSeconds)
                ?: agenticText(language, "end", "النهاية", "结尾")
            if (range == CraftRecipeRange()) agenticText(language, "Whole clip", "المقطع كاملًا", "整个片段")
            else agenticText(language, "${start}s – $end", "$start ث – $end", "$start 秒 – $end")
        },
    ).joinToString(" · ").ifBlank { engine }
    AgenticPipelineNode(step.tool.agenticStepTitle(language), detail, engine, icon)
}

internal fun SavedCraftRecipe.toAgenticCard(language: AppLanguage, mood: AgenticMood): AgenticWorkflowCardModel {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val isPhoto = recipe.kind == MediaProjectKind.PHOTO
    val usesVector = recipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }
    return AgenticWorkflowCardModel(
        id = "custom:$id",
        title = name,
        tagline =
            tr(
                "${if (isPhoto) "Photo" else "Video"} · ${recipe.steps.size} saved steps",
                "سير عمل ${if (isPhoto) "صور" else "فيديو"} مخصّص · ${recipe.steps.size} خطوات محفوظة.",
                "自定义${if (isPhoto) "照片" else "视频"}智能体工作流 · ${recipe.steps.size} 个已保存步骤。",
            ),
        category = AgenticCategory.CUSTOM,
        kind = recipe.kind,
        engineBadge = recipe.engineBadge(),
        highlightChip = tr("Custom Workflow", "سير عمل مخصّص", "自定义工作流"),
        artwork = if (usesVector) AgenticArtworkStyle.SVG_TRACE else AgenticArtworkStyle.CUSTOM_PIPELINE,
        accent = mood.accent,
        secondaryAccent = mood.secondary,
        nodes = recipe.nodes(language),
        recipe = recipe,
        isCustom = true,
        savedRecipeId = id,
    )
}

internal fun CraftRecipeTool.agenticStepTitle(language: AppLanguage): String {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    return when (this) {
        CraftRecipeTool.PHOTO_VECTORIZE -> tr("Vectorize SVG", "تحويل إلى SVG", "矢量化 SVG")
        CraftRecipeTool.PHOTO_REMOVE_BG -> tr("Remove BG", "إزالة الخلفية", "移除背景")
        CraftRecipeTool.PHOTO_BLUR_BG -> tr("Portrait Bokeh", "بوكيه الخلفية", "背景虚化")
        CraftRecipeTool.PHOTO_AUTO_TONE -> tr("Auto Tone", "ضبط تلقائي", "自动色调")
        CraftRecipeTool.PHOTO_TEXT -> tr("Arabic / Title Text", "نص وخط عربي", "文字与书法")
        CraftRecipeTool.PHOTO_LAYER_FX -> tr("Layer FX", "تأثير الطبقة", "图层样式")
        CraftRecipeTool.PHOTO_CONTRAST, CraftRecipeTool.VIDEO_CONTRAST -> tr("Contrast", "التباين", "对比度")
        CraftRecipeTool.PHOTO_BRIGHTNESS, CraftRecipeTool.VIDEO_BRIGHTNESS -> tr("Brightness", "السطوع", "亮度")
        CraftRecipeTool.PHOTO_EXPOSURE -> tr("Exposure", "التعريض", "曝光")
        CraftRecipeTool.PHOTO_SHADOWS -> tr("Shadows", "الظلال", "阴影")
        CraftRecipeTool.PHOTO_HIGHLIGHTS -> tr("Highlights", "الإضاءة", "高光")
        CraftRecipeTool.PHOTO_SATURATION, CraftRecipeTool.VIDEO_SATURATION -> tr("Saturation", "التشبّع", "饱和度")
        CraftRecipeTool.PHOTO_VIBRANCE -> tr("Vibrance", "الحيوية", "自然饱和度")
        CraftRecipeTool.PHOTO_WARMTH, CraftRecipeTool.VIDEO_WARMTH -> tr("Warmth", "الدفء", "色温")
        CraftRecipeTool.PHOTO_CLARITY -> tr("Clarity", "الوضوح", "清晰度")
        CraftRecipeTool.PHOTO_DEHAZE -> tr("Dehaze", "إزالة الضباب", "去朦胧")
        CraftRecipeTool.PHOTO_VIGNETTE -> tr("Vignette", "تعتيم الأطراف", "暗角")
        CraftRecipeTool.PHOTO_BLUR, CraftRecipeTool.VIDEO_BLUR -> tr("Blur", "تمويه", "模糊")
        CraftRecipeTool.PHOTO_SHARPEN, CraftRecipeTool.VIDEO_SHARPEN -> tr("Sharpen", "الحدة", "锐化")
        CraftRecipeTool.PHOTO_DENOISE -> tr("Denoise", "تقليل الضوضاء", "降噪")
        CraftRecipeTool.PHOTO_GRAIN, CraftRecipeTool.VIDEO_GRAIN -> tr("Film Grain", "تحبّب الفيلم", "胶片颗粒")
        CraftRecipeTool.PHOTO_MONO, CraftRecipeTool.VIDEO_MONO -> tr("Black & White", "أبيض وأسود", "黑白")
        CraftRecipeTool.PHOTO_INVERT, CraftRecipeTool.VIDEO_INVERT -> tr("Invert", "عكس الألوان", "反相")
        CraftRecipeTool.PHOTO_OIL_PAINT -> tr("Oil Paint", "رسم زيتي", "油画")
        CraftRecipeTool.PHOTO_WARP -> tr("Warp", "تشويه حر", "变形")
        CraftRecipeTool.PHOTO_CROP -> tr("Crop", "قصّ", "裁剪")
        CraftRecipeTool.PHOTO_FORMAT -> tr("Social Format", "مقاس النشر", "社媒尺寸")
        CraftRecipeTool.PHOTO_ROTATE -> tr("Rotate", "تدوير", "旋转")
        CraftRecipeTool.PHOTO_FLIP -> tr("Flip", "قلب", "翻转")
        CraftRecipeTool.VIDEO_FILM_LOOK -> tr("Film look", "مظهر الفيلم", "胶片风格")
        CraftRecipeTool.VIDEO_MIRROR -> tr("Mirror", "عكس أفقي", "镜像")
        CraftRecipeTool.VIDEO_VINTAGE -> tr("Vintage Film", "فيلم كلاسيكي", "复古胶片")
        CraftRecipeTool.VIDEO_VOLUME -> tr("Volume", "الصوت", "音量")
        CraftRecipeTool.VIDEO_MUTE -> tr("Mute", "كتم", "静音")
        CraftRecipeTool.VIDEO_TITLE -> tr("Video Title", "عنوان فيديو", "视频标题")
    }
}
