package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftPhotoFormat
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthSheet
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthSafeTag
import dev.hearth.core.ui.hearthTag
import kotlin.math.round

enum class PhotoPresetCategory {
    ALL,
    COLOR,
    PORTRAIT,
    SOCIAL,
    CREATIVE,
    SAVED,
}

data class PhotoRecipePresetItem(
    val id: String,
    val titleEn: String,
    val titleAr: String,
    val titleZh: String,
    val subtitleEn: String,
    val subtitleAr: String,
    val subtitleZh: String,
    val category: PhotoPresetCategory,
    val stepsSummary: String,
    val recipe: CraftEditRecipe,
    val isSaved: Boolean = false,
)

private val cachedPhotoBuiltInPresets: List<PhotoRecipePresetItem> =
    listOf(
        // ---- COLOR & TONE ----
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.AUTO_ENHANCE.id,
            titleEn = "Auto Enhance",
            titleAr = "تحسين تلقائي",
            titleZh = "自动增强",
            subtitleEn = "Balanced auto tone, natural vibrance and crisp sharpening",
            subtitleAr = "توازن تلقائي للضوء وحيوية طبيعية وحدة واضحة",
            subtitleZh = "自动色调平衡、自然饱和度与清晰锐化",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.AUTO_ENHANCE.recipe),
            recipe = CraftStarterTemplate.AUTO_ENHANCE.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.BOOST_COLORS.id,
            titleEn = "Boost Colors",
            titleAr = "تعزيز الألوان",
            titleZh = "增强色彩",
            subtitleEn = "Lively saturation lift with gentle punchy contrast",
            subtitleAr = "تشبّع ألوان نابض مع تباين لطيف",
            subtitleZh = "鲜活饱和度提升与柔和对比度增强",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.BOOST_COLORS.recipe),
            recipe = CraftStarterTemplate.BOOST_COLORS.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.CINEMATIC_MOODY.id,
            titleEn = "Cinematic Moody",
            titleAr = "طابع سينمائي",
            titleZh = "电影氛围",
            subtitleEn = "Deep contrast, crisp clarity, dark vignette and fine grain",
            subtitleAr = "تباين عميق ووضوح وتعتيم أطراف وتحبّب فيلم ناعم",
            subtitleZh = "深邃对比、清晰细节、暗角与胶片颗粒",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.CINEMATIC_MOODY.recipe),
            recipe = CraftStarterTemplate.CINEMATIC_MOODY.recipe,
        ),
        PhotoRecipePresetItem(
            id = "warm-golden-hour",
            titleEn = "Warm Golden Hour",
            titleAr = "الساعة الذهبية الدافئة",
            titleZh = "暖金日落",
            subtitleEn = "Sunlit amber warmth, lifted shadows and radiant vibrance",
            subtitleAr = "دفء شمس ذهبي ورفع للظلال وحيوية مشرقة",
            subtitleZh = "琥珀暖调、提亮阴影与明媚自然饱和度",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = "Warmth +28 · Exposure +0.25 · Vibrance +24 · Shadows +20",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 28.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_EXPOSURE, amount = 0.25),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 24.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SHADOWS, amount = 20.0),
                    )
                ),
        ),
        PhotoRecipePresetItem(
            id = "crisp-bw-editorial",
            titleEn = "Crisp B&W Editorial",
            titleAr = "أبيض وأسود تحريري حاد",
            titleZh = "锐利黑白纪实",
            subtitleEn = "High-contrast monochrome with bold micro-clarity and detail",
            subtitleAr = "أحادي لون عالي التباين مع وضوح دقيق وتفاصيل حادة",
            subtitleZh = "高反差黑白搭配通透清晰度与锐利细节",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = "B&W · Contrast +32 · Clarity +35 · Sharpen 95%",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_MONO),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 32.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_CLARITY, amount = 35.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 95.0),
                    )
                ),
        ),
        PhotoRecipePresetItem(
            id = "film-matte",
            titleEn = "Film Matte",
            titleAr = "فيلم مات كلاسيكي",
            titleZh = "胶片哑光",
            subtitleEn = "Faded shadows, muted warmth and soft analog film grain",
            subtitleAr = "ظلال ناعمة وتشبع هادئ ودافئ مع تحبّب فيلم كلاسيكي",
            subtitleZh = "柔和阴影、低饱和暖色与模拟胶片颗粒",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = "Contrast -14 · Shadows +28 · Saturation -16 · Warmth +12 · Grain 9",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = -14.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SHADOWS, amount = 28.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SATURATION, amount = -16.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 12.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_GRAIN, amount = 9.0),
                    )
                ),
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.SOFT_MONOCHROME.id,
            titleEn = "Soft Monochrome",
            titleAr = "أحادي اللون ناعم",
            titleZh = "柔和黑白",
            subtitleEn = "Dreamy black & white with a delicate soft-focus glow",
            subtitleAr = "أبيض وأسود حالم مع تمويه ناعم خفيف",
            subtitleZh = "柔焦微醺质感黑白画面",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.SOFT_MONOCHROME.recipe),
            recipe = CraftStarterTemplate.SOFT_MONOCHROME.recipe,
        ),
        PhotoRecipePresetItem(
            id = "landscape-dehaze",
            titleEn = "Crisp Landscape",
            titleAr = "مناظر طبيعية صافية",
            titleZh = "通透风光",
            subtitleEn = "Cut atmospheric haze, recover bright skies and boost depth",
            subtitleAr = "إزالة الضباب الجوي واستعادة السماء الساطعة وتعزيز العمق",
            subtitleZh = "去除雾霾、恢复高光层次并增强自然色彩",
            category = PhotoPresetCategory.COLOR,
            stepsSummary = "Dehaze +26 · Highlights -24 · Vibrance +26 · Sharpen 85%",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_DEHAZE, amount = 26.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_HIGHLIGHTS, amount = 24.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 26.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SHARPEN, amount = 85.0),
                    )
                ),
        ),
        // ---- PORTRAIT ----
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.PORTRAIT_BOKEH.id,
            titleEn = "Portrait Bokeh",
            titleAr = "بوكيه بورتريه",
            titleZh = "人像虚化",
            subtitleEn = "Creamy background blur with warm glow and gentle vignette",
            subtitleAr = "تمويه ناعم للخلفية مع دفء طبيعي وتعتيم أطراف لطيف",
            subtitleZh = "背景虚化、暖调肤色与柔和暗角",
            category = PhotoPresetCategory.PORTRAIT,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.PORTRAIT_BOKEH.recipe),
            recipe = CraftStarterTemplate.PORTRAIT_BOKEH.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.REMOVE_BACKGROUND.id,
            titleEn = "Remove Background",
            titleAr = "إزالة الخلفية",
            titleZh = "移除背景",
            subtitleEn = "Cleanly isolate the main subject on a transparent canvas",
            subtitleAr = "عزل العنصر الرئيسي بدقة على خلفية شفافة",
            subtitleZh = "精准抠出主体并保留透明背景",
            category = PhotoPresetCategory.PORTRAIT,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.REMOVE_BACKGROUND.recipe),
            recipe = CraftStarterTemplate.REMOVE_BACKGROUND.recipe,
        ),
        PhotoRecipePresetItem(
            id = "soft-studio-portrait",
            titleEn = "Soft Studio Portrait",
            titleAr = "بورتريه استوديو ناعم",
            titleZh = "柔光棚拍人像",
            subtitleEn = "Gentle shadow fill, clean denoise and warm skin vibrance",
            subtitleAr = "تفتيح لطيف للظلال وتنقية التشويش مع ألوان بشرة دافئة",
            subtitleZh = "提亮面部阴影、细腻降噪与自然暖调肤色",
            category = PhotoPresetCategory.PORTRAIT,
            stepsSummary = "Shadows +24 · Denoise 4 · Warmth +10 · Vibrance +14",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_SHADOWS, amount = 24.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_DENOISE, amount = 4.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_WARMTH, amount = 10.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 14.0),
                    )
                ),
        ),
        // ---- SOCIAL ----
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.SQUARE_CROP.id,
            titleEn = "Square 1:1 Crop",
            titleAr = "قصّ مربّع 1:1",
            titleZh = "1:1 正方形裁剪",
            subtitleEn = "Center-frame the photo into a balanced 1:1 square",
            subtitleAr = "توسيط الصورة وقصّها بمقاس مربّع متوازن 1:1",
            subtitleZh = "居中裁剪为均衡 1:1 正方形构图",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.SQUARE_CROP.recipe),
            recipe = CraftStarterTemplate.SQUARE_CROP.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.X_HEADER.id,
            titleEn = "X Header 1500×500",
            titleAr = "غلاف إكس 1500×500",
            titleZh = "X 横幅 1500×500",
            subtitleEn = "Exact 3:1 profile banner crop and resample",
            subtitleAr = "قصّ وتغيير مقاس بدقة لغلاف 3:1",
            subtitleZh = "精确 3:1 主页横幅裁剪与缩放",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.X_HEADER.recipe),
            recipe = CraftStarterTemplate.X_HEADER.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.WHATSAPP_STICKER_SIZE.id,
            titleEn = "WhatsApp Sticker 512×512",
            titleAr = "ملصق واتساب 512×512",
            titleZh = "WhatsApp 贴纸 512×512",
            subtitleEn = "Exact 1:1 square canvas sized for sticker packs",
            subtitleAr = "مقاس مربّع 1:1 مضبوط لحزم الملصقات",
            subtitleZh = "贴纸包专用 1:1 精确尺寸",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary =
                formatPhotoRecipeStepsSummary(CraftStarterTemplate.WHATSAPP_STICKER_SIZE.recipe),
            recipe = CraftStarterTemplate.WHATSAPP_STICKER_SIZE.recipe,
        ),
        PhotoRecipePresetItem(
            id = "instagram-portrait-4-5",
            titleEn = "Instagram Portrait 4:5",
            titleAr = "منشور إنستغرام 4:5",
            titleZh = "Instagram 竖图 4:5",
            subtitleEn = "Feed-filling 1080 × 1350 vertical crop and resize",
            subtitleAr = "قصّ وتغيير مقاس 1080 × 1350 لملء الشاشة",
            subtitleZh = "适配信息流的 1080 × 1350 竖版裁剪与缩放",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary = "1080 × 1350 · 4:5",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(
                            CraftRecipeTool.PHOTO_FORMAT,
                            option = CraftPhotoFormat.INSTAGRAM_PORTRAIT.wireId,
                        )
                    )
                ),
        ),
        PhotoRecipePresetItem(
            id = "story-reel-9-16",
            titleEn = "Story / Reel 9:16",
            titleAr = "ستوري / ريل 9:16",
            titleZh = "快拍 / 短视频 9:16",
            subtitleEn = "Full-screen 1080 × 1920 vertical cover framing",
            subtitleAr = "تأطير عمودي كامل 1080 × 1920 للستوري والريلز",
            subtitleZh = "全屏 1080 × 1920 竖屏封面构图",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary = "1080 × 1920 · 9:16",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(
                            CraftRecipeTool.PHOTO_FORMAT,
                            option = CraftPhotoFormat.STORY_REEL.wireId,
                        )
                    )
                ),
        ),
        PhotoRecipePresetItem(
            id = "youtube-thumbnail-16-9",
            titleEn = "YouTube Thumbnail 16:9",
            titleAr = "صورة مصغّرة يوتيوب 16:9",
            titleZh = "YouTube 封面 16:9",
            subtitleEn = "Punchy color pop framed to crisp 1280 × 720 HD",
            subtitleAr = "ألوان واضحة وتباين قوي بمقاس 1280 × 720",
            subtitleZh = "吸睛色彩对比并精准裁至 1280 × 720 高清封面",
            category = PhotoPresetCategory.SOCIAL,
            stepsSummary = "Contrast +14 · Vibrance +22 · 1280 × 720",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_CONTRAST, amount = 14.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 22.0),
                        CraftRecipeStep(
                            CraftRecipeTool.PHOTO_FORMAT,
                            option = CraftPhotoFormat.YOUTUBE_THUMBNAIL.wireId,
                        ),
                    )
                ),
        ),
        // ---- CREATIVE ----
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.ARABIC_CALLIGRAPHY_TITLE.id,
            titleEn = "Arabic Calligraphy Title",
            titleAr = "عنوان بالخط العربي",
            titleZh = "阿拉伯书法标题",
            subtitleEn = "Amiri Naskh display headline with soft drop shadow",
            subtitleAr = "عنوان بخط أميري نسخ مع ظل ناعم",
            subtitleZh = "Amiri 经典书法标题配柔和投影",
            category = PhotoPresetCategory.CREATIVE,
            stepsSummary =
                formatPhotoRecipeStepsSummary(CraftStarterTemplate.ARABIC_CALLIGRAPHY_TITLE.recipe),
            recipe = CraftStarterTemplate.ARABIC_CALLIGRAPHY_TITLE.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.VECTORIZE_LOGO.id,
            titleEn = "Logo Vectorize",
            titleAr = "تحويل الشعار لـ SVG",
            titleZh = "徽标矢量化",
            subtitleEn = "Trace clean logo vectors and finish with gold foil FX",
            subtitleAr = "تحويل الشعار إلى متجهات SVG مع تأثير تذهيب",
            subtitleZh = "徽标矢量化并叠加金色渐变图层特效",
            category = PhotoPresetCategory.CREATIVE,
            stepsSummary = formatPhotoRecipeStepsSummary(CraftStarterTemplate.VECTORIZE_LOGO.recipe),
            recipe = CraftStarterTemplate.VECTORIZE_LOGO.recipe,
        ),
        PhotoRecipePresetItem(
            id = CraftStarterTemplate.VECTORIZE_STICKER.id,
            titleEn = "Sticker Vectorize",
            titleAr = "ملصق SVG مع حدود",
            titleZh = "贴纸矢量化",
            subtitleEn = "Trace sticker art to vector SVG with die-cut outline FX",
            subtitleAr = "تحويل الملصق إلى SVG مع إضافة حدود خارجية",
            subtitleZh = "转为贴纸矢量 SVG 并添加描边特效",
            category = PhotoPresetCategory.CREATIVE,
            stepsSummary =
                formatPhotoRecipeStepsSummary(CraftStarterTemplate.VECTORIZE_STICKER.recipe),
            recipe = CraftStarterTemplate.VECTORIZE_STICKER.recipe,
        ),
        PhotoRecipePresetItem(
            id = "oil-paint-canvas",
            titleEn = "Oil Paint Canvas",
            titleAr = "لوحة زيتية فنية",
            titleZh = "油画笔触",
            subtitleEn = "Painterly oil brushwork with rich color and warm vignette",
            subtitleAr = "ضربات فرشاة زيتية مع ألوان غنية وتعتيم أطراف ناعم",
            subtitleZh = "油画质感笔触配浓郁色彩与柔和暗角",
            category = PhotoPresetCategory.CREATIVE,
            stepsSummary = "Oil Paint · Vibrance +18 · Vignette -20",
            recipe =
                CraftEditRecipe(
                    listOf(
                        CraftRecipeStep(CraftRecipeTool.PHOTO_OIL_PAINT),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIBRANCE, amount = 18.0),
                        CraftRecipeStep(CraftRecipeTool.PHOTO_VIGNETTE, amount = -20.0),
                    )
                ),
        ),
    )

fun photoBuiltInPresets(): List<PhotoRecipePresetItem> = cachedPhotoBuiltInPresets

internal fun filterPhotoPresets(
    builtIn: List<PhotoRecipePresetItem>,
    saved: List<SavedCraftRecipe>,
    category: PhotoPresetCategory,
    query: String,
): List<PhotoRecipePresetItem> {
    val savedPhotoItems =
        saved
            .asSequence()
            .filter { it.recipe.kind == MediaProjectKind.PHOTO }
            .sortedByDescending { it.updatedAtEpochMs }
            .map(::savedRecipeToPresetItem)
            .toList()

    val scoped =
        when (category) {
            PhotoPresetCategory.ALL -> savedPhotoItems + builtIn
            PhotoPresetCategory.SAVED ->
                savedPhotoItems + builtIn.filter { it.category == PhotoPresetCategory.SAVED }
            else -> builtIn.filter { it.category == category }
        }

    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return scoped

    return scoped.filter { item ->
        item.titleEn.contains(normalizedQuery, ignoreCase = true) ||
            item.titleAr.contains(normalizedQuery, ignoreCase = true) ||
            item.titleZh.contains(normalizedQuery, ignoreCase = true) ||
            item.subtitleEn.contains(normalizedQuery, ignoreCase = true) ||
            item.subtitleAr.contains(normalizedQuery, ignoreCase = true) ||
            item.subtitleZh.contains(normalizedQuery, ignoreCase = true) ||
            item.stepsSummary.contains(normalizedQuery, ignoreCase = true) ||
            item.id.contains(normalizedQuery, ignoreCase = true) ||
            item.recipe.steps.any { step ->
                step.tool.wireId.contains(normalizedQuery, ignoreCase = true) ||
                    (step.option?.contains(normalizedQuery, ignoreCase = true) == true) ||
                    (step.text?.contains(normalizedQuery, ignoreCase = true) == true)
            }
    }
}

internal enum class PhotoPresetAction { PREVIEW, REPLACE, VECTORIZE, FINISH_DRAFT }

internal fun photoPresetAction(recipe: CraftEditRecipe, drafts: Int): PhotoPresetAction {
    val vector = recipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }
    return when {
        vector && drafts > 0 -> PhotoPresetAction.FINISH_DRAFT
        vector -> PhotoPresetAction.VECTORIZE
        drafts > 0 -> PhotoPresetAction.REPLACE
        else -> PhotoPresetAction.PREVIEW
    }
}

private data class PhotoPresetPrompt(val item: PhotoRecipePresetItem, val delete: Boolean = false)

@Composable
internal fun PhotoRecipesPanel(
    state: CraftWorkspaceState,
    savedRecipes: List<SavedCraftRecipe>,
    onApplyRecipe: (title: String, recipe: CraftEditRecipe) -> Unit,
    onSaveCurrentAsRecipe: ((name: String) -> Unit)? = null,
    onDeleteSavedRecipe: ((id: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val builtIn = remember { photoBuiltInPresets() }
    val savedPhotoCount = remember(savedRecipes) {
        savedRecipes.count { it.recipe.kind == MediaProjectKind.PHOTO }
    }
    var categoryName by rememberSaveable(state.projectId) {
        mutableStateOf(PhotoPresetCategory.ALL.name)
    }
    var searchQuery by rememberSaveable(state.projectId) { mutableStateOf("") }
    var savePresetName by rememberSaveable(state.projectId) { mutableStateOf("") }

    val selectedCategory =
        PhotoPresetCategory.entries.firstOrNull { it.name == categoryName }
            ?: PhotoPresetCategory.ALL
    val filteredPresets =
        remember(builtIn, savedRecipes, selectedCategory, searchQuery) {
            filterPhotoPresets(builtIn, savedRecipes, selectedCategory, searchQuery)
        }
    val canInteract = !state.busy
    var pending by remember(state.projectId, state.revision, state.draftCount, state.parameters) {
        mutableStateOf<PhotoPresetPrompt?>(null)
    }
    pending?.let { prompt ->
        val item = prompt.item
        val title = item.localizedTitle(state.language)
        val stillAvailable = !item.isSaved || savedRecipes.any {
            it.id == item.id && it.recipe == item.recipe && it.name == title
        }
        val blocked = !prompt.delete && photoPresetAction(item.recipe, state.draftCount) == PhotoPresetAction.FINISH_DRAFT
        HearthSheet(
            when {
                prompt.delete -> state.text("Delete saved recipe?", "حذف الوصفة المحفوظة؟", "删除已保存的配方？")
                blocked -> state.text("Finish the preview first", "أكمل المعاينة أولاً", "请先完成当前预览")
                else -> state.text("Replace current edits?", "استبدال التعديلات الحالية؟", "替换当前编辑？")
            },
            { pending = null },
            state.text("Close", "إغلاق", "关闭"),
        ) {
            Text(title, style = HearthType.label, color = HearthColors.textPrimary)
            Text(
                when {
                    !stillAvailable -> state.text("This recipe changed. Choose it again.", "تغيرت الوصفة. اخترها من جديد.", "配方已更改，请重新选择。")
                    prompt.delete -> state.text(
                        "This removes the recipe from your library. Photos already edited with it stay the same.",
                        "ستتم إزالة الوصفة من مكتبتك وستبقى الصور المعدّلة بها كما هي.",
                        "将从库中移除此配方，使用它编辑过的照片保持不变。",
                    )
                    blocked -> state.text(
                        "Apply or cancel your current edits before tracing this photo.",
                        "طبّق التعديلات الحالية أو ألغها قبل تحويل الصورة إلى رسم متجهي.",
                        "请先应用或取消当前编辑，然后再进行矢量描摹。",
                    )
                    else -> state.text(
                        "Previewing this preset replaces all unapplied edits. Keep editing to apply or save them first.",
                        "ستستبدل معاينة هذا النمط جميع التعديلات غير المطبّقة. تابع التحرير لتطبيقها أو حفظها أولاً.",
                        "预览此预设会替换所有尚未应用的编辑。继续编辑可先应用或保存这些更改。",
                    )
                },
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            if (!blocked && stillAvailable) HearthButton(
                if (prompt.delete) state.text("Delete recipe", "حذف الوصفة", "删除配方")
                else state.text("Replace and preview", "استبدال ومعاينة", "替换并预览"),
                {
                    pending = null
                    if (prompt.delete) onDeleteSavedRecipe?.invoke(item.id)
                    else onApplyRecipe(title, item.recipe)
                },
                Modifier.fillMaxWidth().hearthTag("craft.recipes.confirm"),
                enabled = canInteract,
            )
            HearthButton(
                if (prompt.delete) state.text("Cancel", "إلغاء", "取消")
                else state.text("Keep editing", "متابعة التحرير", "继续编辑"),
                { pending = null },
                Modifier.fillMaxWidth().hearthTag("craft.recipes.dismiss"),
                variant = HearthButtonVariant.Secondary,
            )
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().hearthTag("craft.recipes.panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Save Current Staged Edits as Personal Preset banner
        AnimatedVisibility(
            visible = state.draftCount > 0 && onSaveCurrentAsRecipe != null,
            enter =
                expandVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                    fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
            exit =
                shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) +
                    fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            SaveCurrentEditsBanner(
                state = state,
                presetName = savePresetName,
                onPresetNameChange = { savePresetName = it.filterNot(Char::isISOControl).take(100) },
                enabled = canInteract,
                onSave = {
                    val trimmed = savePresetName.trim()
                    if (trimmed.isNotEmpty() && onSaveCurrentAsRecipe != null) {
                        onSaveCurrentAsRecipe(trimmed)
                        savePresetName = ""
                    }
                },
            )
        }

        // 2. Search input
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label =
                    state.text(
                        "Search presets & saved recipes",
                        "ابحث في الأنماط والوصفات المحفوظة",
                        "搜索预设与已保存配方",
                    ),
                modifier = Modifier.weight(1f).hearthTag("craft.recipes.search"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            if (searchQuery.isNotEmpty()) {
                HearthIconButton(
                    icon = HearthIconName.Close,
                    label = state.text("Clear search", "مسح البحث", "清除搜索"),
                    onClick = { searchQuery = "" },
                    modifier = Modifier.hearthTag("craft.recipes.search_clear"),
                )
            }
        }

        // 3. Horizontal category filter chips
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoPresetCategory.entries.forEach { category ->
                HearthChoiceChip(
                    label = state.categoryChipLabel(category, savedPhotoCount),
                    selected = selectedCategory == category,
                    onClick = { categoryName = category.name },
                    modifier = Modifier.hearthTag("craft.recipes.cat.${category.name.lowercase()}"),
                )
            }
        }

        // 4. Empty state or compact 2-column preset grid
        if (filteredPresets.isEmpty()) {
            PhotoRecipesEmptyState(
                state = state,
                category = selectedCategory,
                query = searchQuery,
                onClearSearch = { searchQuery = "" },
                onBrowseAll = { categoryName = PhotoPresetCategory.ALL.name },
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 320.dp) 2 else 1
                val rows = remember(filteredPresets, columns) { filteredPresets.chunked(columns) }
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rows.forEach { rowItems ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            rowItems.forEach { item ->
                                PhotoRecipePresetCard(
                                    state = state,
                                    item = item,
                                    enabled = canInteract,
                                    onApply = {
                                        when (photoPresetAction(item.recipe, state.draftCount)) {
                                            PhotoPresetAction.PREVIEW, PhotoPresetAction.VECTORIZE ->
                                                onApplyRecipe(item.localizedTitle(state.language), item.recipe)
                                            PhotoPresetAction.REPLACE, PhotoPresetAction.FINISH_DRAFT ->
                                                pending = PhotoPresetPrompt(item)
                                        }
                                    },
                                    onDelete =
                                        if (item.isSaved && onDeleteSavedRecipe != null) {
                                            { pending = PhotoPresetPrompt(item, delete = true) }
                                        } else {
                                            null
                                        },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (columns == 2 && rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveCurrentEditsBanner(
    state: CraftWorkspaceState,
    presetName: String,
    onPresetNameChange: (String) -> Unit,
    enabled: Boolean,
    onSave: () -> Unit,
) {
    val canSave = enabled && presetName.trim().isNotEmpty()
    Column(
        Modifier.fillMaxWidth()
            .clip(HearthShapes.field)
            .background(HearthColors.ember.copy(alpha = 0.11f))
            .border(1.dp, HearthColors.ember.copy(alpha = 0.42f), HearthShapes.field)
            .padding(10.dp)
            .hearthTag("craft.recipes.save_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(
                icon = HearthIconName.Sparkles,
                label = null,
                modifier = Modifier.size(18.dp),
                tint = HearthColors.ember,
            )
            Text(
                text =
                    state.text(
                        "Save current edits as Preset",
                        "حفظ التعديلات الحالية كنمط",
                        "将当前编辑保存为预设",
                    ),
                style = HearthType.label,
                color = HearthColors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.clip(HearthShapes.pill)
                    .background(HearthColors.surface3)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text =
                        state.text(
                            "${state.draftCount} staged",
                            "${state.draftCount} معلّق",
                            "暂存 ${state.draftCount} 项",
                        ),
                    style = HearthType.clipLabel,
                    color = HearthColors.ember,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthTextField(
                value = presetName,
                onValueChange = onPresetNameChange,
                label =
                    state.text(
                        "Preset name",
                        "اسم النمط",
                        "预设名称",
                    ),
                modifier = Modifier.weight(1f).hearthTag("craft.recipes.save_name"),
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave() }),
            )
            HearthButton(
                label = state.text("Save", "حفظ", "保存"),
                onClick = onSave,
                modifier = Modifier.hearthTag("craft.recipes.save_button"),
                icon = HearthIconName.Check,
                variant = HearthButtonVariant.Primary,
                enabled = canSave,
                compact = true,
            )
        }
    }
}

@Composable
private fun PhotoRecipePresetCard(
    state: CraftWorkspaceState,
    item: PhotoRecipePresetItem,
    enabled: Boolean,
    onApply: () -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val accent = categoryAccentColor(item.category)
    val stepCount = item.recipe.steps.size
    val stepBadge =
        state.text(
            if (stepCount == 1) "1 step" else "$stepCount steps",
            if (stepCount == 1) "خطوة واحدة" else "$stepCount خطوات",
            "$stepCount 步",
        )
    val title = item.localizedTitle(state.language)
    val subtitle = item.localizedSubtitle(state.language)

    Column(
        modifier =
            modifier
                .defaultMinSize(minHeight = 148.dp)
                .clip(HearthShapes.field)
                .background(HearthColors.surface2)
                .border(
                    1.dp,
                    if (item.isSaved) accent.copy(alpha = 0.42f)
                    else HearthColors.line.copy(alpha = 0.72f),
                    HearthShapes.field,
                )
                .hearthTag(hearthSafeTag("craft.recipes.card", item.id)),
    ) {
        // Category accent stripe
        Box(Modifier.fillMaxWidth().height(3.dp).background(accent))

        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Header row: category icon + step badge + optional delete action for saved recipes
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(22.dp)
                        .clip(HearthShapes.pill)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(
                        icon = categoryIcon(item.category),
                        label = null,
                        modifier = Modifier.size(13.dp),
                        tint = accent,
                    )
                }
                Box(
                    Modifier.clip(HearthShapes.pill)
                        .background(HearthColors.surface3)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stepBadge,
                        style = HearthType.clipLabel,
                        color = HearthColors.textSecondary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (onDelete != null) {
                    HearthIconButton(
                        icon = HearthIconName.Delete,
                        label =
                            state.text(
                                "Delete $title",
                                "حذف $title",
                                "删除 $title",
                            ),
                        onClick = onDelete,
                        modifier = Modifier.hearthTag(hearthSafeTag("craft.recipes.delete", item.id)),
                        enabled = enabled,
                    )
                }
            }

            // Title & subtitle
            Text(
                text = title,
                style = HearthType.label,
                color = if (enabled) HearthColors.textPrimary else HearthColors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.stepsSummary,
                style = HearthType.clipLabel,
                color = HearthColors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            HearthButton(
                label = when (photoPresetAction(item.recipe, state.draftCount)) {
                    PhotoPresetAction.VECTORIZE, PhotoPresetAction.FINISH_DRAFT ->
                        state.text("Trace SVG", "تتبّع SVG", "描摹 SVG")
                    PhotoPresetAction.REPLACE -> state.text("Replace…", "استبدال…", "替换…")
                    PhotoPresetAction.PREVIEW -> state.text("Preview", "معاينة", "预览")
                },
                onClick = onApply,
                modifier =
                    Modifier.fillMaxWidth()
                        .hearthTag(hearthSafeTag("craft.recipes.apply", item.id)),
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
                compact = true,
            )
        }
    }
}

@Composable
private fun PhotoRecipesEmptyState(
    state: CraftWorkspaceState,
    category: PhotoPresetCategory,
    query: String,
    onClearSearch: () -> Unit,
    onBrowseAll: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(HearthShapes.field)
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.65f), HearthShapes.field)
            .padding(14.dp)
            .hearthTag("craft.recipes.empty"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HearthIcon(
            icon = if (category == PhotoPresetCategory.SAVED) HearthIconName.Pin else HearthIconName.Search,
            label = null,
            modifier = Modifier.size(24.dp),
            tint = if (category == PhotoPresetCategory.SAVED) HearthColors.audio else HearthColors.textTertiary,
        )
        Text(
            text =
                when {
                    query.isNotBlank() ->
                        state.text(
                            "No presets match \"$query\"",
                            "لا توجد أنماط تطابق \"$query\"",
                            "没有与“$query”匹配的预设",
                        )
                    category == PhotoPresetCategory.SAVED ->
                        state.text(
                            "No saved photo presets yet",
                            "لا توجد أنماط صور محفوظة بعد",
                            "还没有已保存的照片预设",
                        )
                    else ->
                        state.text(
                            "No presets in this category",
                            "لا توجد أنماط في هذا التصنيف",
                            "该分类下暂无预设",
                        )
                },
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        Text(
            text =
                when {
                    query.isNotBlank() ->
                        state.text(
                            "Try another keyword or clear your search filter.",
                            "جرّب كلمة أخرى أو امسح البحث.",
                            "尝试其他关键词或清除搜索条件。",
                        )
                    category == PhotoPresetCategory.SAVED ->
                        state.text(
                            "Stage adjustments or filters on your photo, then save them here for 1-tap offline reuse.",
                            "جهّز التعديلات أو المرشحات على صورتك ثم احفظها هنا لإعادة استخدامها بنقرة واحدة دون إنترنت.",
                            "在照片上暂存调整或滤镜，然后保存到此处以便离线一键复用。",
                        )
                    else ->
                        state.text(
                            "Browse all built-in looks to get started.",
                            "تصفّح جميع الأنماط الجاهزة للبدء.",
                            "浏览全部内置预设即可开始。",
                        )
                },
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        if (query.isNotBlank()) {
            HearthButton(
                label = state.text("Clear search", "مسح البحث", "清除搜索"),
                onClick = onClearSearch,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        } else if (category != PhotoPresetCategory.ALL) {
            HearthButton(
                label = state.text("Browse all presets", "تصفّح كل الأنماط", "浏览全部预设"),
                onClick = onBrowseAll,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        }
    }
}

private fun CraftWorkspaceState.categoryChipLabel(
    category: PhotoPresetCategory,
    savedPhotoCount: Int,
): String =
    when (category) {
        PhotoPresetCategory.ALL -> text("All", "الكل", "全部")
        PhotoPresetCategory.COLOR -> text("Color", "الألوان", "色彩")
        PhotoPresetCategory.PORTRAIT -> text("Portrait", "بورتريه", "人像")
        PhotoPresetCategory.SOCIAL -> text("Social", "تواصل", "社交")
        PhotoPresetCategory.CREATIVE -> text("Creative", "إبداعي", "创意")
        PhotoPresetCategory.SAVED ->
            text(
                "Saved ($savedPhotoCount)",
                "المحفوظة ($savedPhotoCount)",
                "已保存 ($savedPhotoCount)",
            )
    }

private fun categoryAccentColor(category: PhotoPresetCategory): Color =
    when (category) {
        PhotoPresetCategory.ALL -> HearthColors.ember
        PhotoPresetCategory.COLOR -> HearthColors.ember
        PhotoPresetCategory.PORTRAIT -> HearthColors.photo
        PhotoPresetCategory.SOCIAL -> HearthColors.video
        PhotoPresetCategory.CREATIVE -> HearthColors.caption
        PhotoPresetCategory.SAVED -> HearthColors.audio
    }

private fun categoryIcon(category: PhotoPresetCategory): HearthIconName =
    when (category) {
        PhotoPresetCategory.ALL -> HearthIconName.Sparkles
        PhotoPresetCategory.COLOR -> HearthIconName.Adjust
        PhotoPresetCategory.PORTRAIT -> HearthIconName.Filter
        PhotoPresetCategory.SOCIAL -> HearthIconName.Resize
        PhotoPresetCategory.CREATIVE -> HearthIconName.Vectorize
        PhotoPresetCategory.SAVED -> HearthIconName.Pin
    }

internal fun PhotoRecipePresetItem.localizedTitle(language: AppLanguage): String =
    when (language) {
        AppLanguage.EN -> titleEn
        AppLanguage.AR -> titleAr
        AppLanguage.ZH -> titleZh
    }

internal fun PhotoRecipePresetItem.localizedSubtitle(language: AppLanguage): String =
    when (language) {
        AppLanguage.EN -> subtitleEn
        AppLanguage.AR -> subtitleAr
        AppLanguage.ZH -> subtitleZh
    }

private fun savedRecipeToPresetItem(saved: SavedCraftRecipe): PhotoRecipePresetItem {
    val count = saved.recipe.steps.size
    val isWorkflow = saved.collection == CraftRecipeCollection.WORKFLOW
    val subtitleEn =
        if (isWorkflow) "Saved workflow · $count ${if (count == 1) "step" else "steps"}"
        else "Saved preset · $count ${if (count == 1) "step" else "steps"}"
    val subtitleAr =
        if (isWorkflow) "سير عمل محفوظ · $count ${if (count == 1) "خطوة" else "خطوات"}"
        else "نمط محفوظ · $count ${if (count == 1) "خطوة" else "خطوات"}"
    val subtitleZh =
        if (isWorkflow) "已保存工作流 · $count 步"
        else "已保存预设 · $count 步"
    return PhotoRecipePresetItem(
        id = saved.id,
        titleEn = saved.name,
        titleAr = saved.name,
        titleZh = saved.name,
        subtitleEn = subtitleEn,
        subtitleAr = subtitleAr,
        subtitleZh = subtitleZh,
        category = PhotoPresetCategory.SAVED,
        stepsSummary = formatPhotoRecipeStepsSummary(saved.recipe),
        recipe = saved.recipe,
        isSaved = true,
    )
}

internal fun formatPhotoRecipeStepsSummary(recipe: CraftEditRecipe): String =
    recipe.steps.joinToString(" · ", transform = ::formatPhotoStepLabel)

private fun formatPhotoStepLabel(step: CraftRecipeStep): String =
    when (step.tool) {
        CraftRecipeTool.PHOTO_AUTO_TONE -> "Auto Tone"
        CraftRecipeTool.PHOTO_MONO -> "B&W"
        CraftRecipeTool.PHOTO_INVERT -> "Invert"
        CraftRecipeTool.PHOTO_REMOVE_BG -> "Remove BG"
        CraftRecipeTool.PHOTO_OIL_PAINT -> "Oil Paint"
        CraftRecipeTool.PHOTO_BRIGHTNESS -> "Brightness ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_CONTRAST -> "Contrast ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_EXPOSURE -> "Exposure ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_SHADOWS -> "Shadows +${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_HIGHLIGHTS -> "Highlights -${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_SATURATION -> "Saturation ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_VIBRANCE -> "Vibrance ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_WARMTH -> "Warmth ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_CLARITY -> "Clarity ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_DEHAZE -> "Dehaze ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_VIGNETTE -> "Vignette ${signedAmount(step.amount)}"
        CraftRecipeTool.PHOTO_BLUR -> "Blur ${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_BLUR_BG -> "Bokeh ${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_SHARPEN -> "Sharpen ${formatAmount(step.amount)}%"
        CraftRecipeTool.PHOTO_DENOISE -> "Denoise ${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_GRAIN -> "Grain ${formatAmount(step.amount)}"
        CraftRecipeTool.PHOTO_WARP -> "Warp ${formatOptionLabel(step.option)}"
        CraftRecipeTool.PHOTO_TEXT -> "Text (${formatOptionLabel(step.option)})"
        CraftRecipeTool.PHOTO_LAYER_FX -> "FX ${formatOptionLabel(step.option)}"
        CraftRecipeTool.PHOTO_VECTORIZE -> "SVG ${formatOptionLabel(step.option)}"
        CraftRecipeTool.PHOTO_CROP -> "Crop ${formatOptionLabel(step.option)}"
        CraftRecipeTool.PHOTO_FORMAT -> {
            val format = CraftPhotoFormat.entries.firstOrNull { it.wireId == step.option }
            if (format != null) "${format.dimensions} · ${format.aspectWidth}:${format.aspectHeight}"
            else "Format ${formatOptionLabel(step.option)}"
        }
        CraftRecipeTool.PHOTO_ROTATE -> "Rotate ${formatOptionLabel(step.option)}"
        CraftRecipeTool.PHOTO_FLIP -> "Flip ${formatOptionLabel(step.option)}"
        else -> step.tool.wireId.replace('_', ' ')
    }

private fun formatOptionLabel(option: String?): String =
    option
        .orEmpty()
        .split('_')
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word -> word.replaceFirstChar(Char::uppercase) }

private fun signedAmount(value: Double?): String {
    if (value == null) return ""
    val formatted = formatAmount(value)
    return if (value > 0.0) "+$formatted" else formatted
}

private fun formatAmount(value: Double?): String {
    if (value == null) return ""
    val rounded = round(value * 100.0) / 100.0
    val whole = rounded.toLong()
    return if (rounded == whole.toDouble()) whole.toString() else rounded.toString()
}
