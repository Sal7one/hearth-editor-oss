package dev.hearth.feature.workshop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.*
import dev.hearth.core.ui.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

data class WorkshopRecipePreview(
    val active: Boolean,
    val original: ImageBitmap?,
    val edited: ImageBitmap?,
    val rendered: CraftEditRecipe?,
    val canApply: Boolean,
    val onApply: () -> Unit,
    val onDiscard: () -> Unit,
    val compare: (@Composable () -> Unit)? = null,
    val applyLabel: String? = null,
)

private enum class RecipeTab {
    LOOKS,
    ADJUST,
    DESIGN,
    CROP,
    SOUND,
    TITLES,
    STEPS,
}

private data class RecipeRow(
    val tool: CraftRecipeTool,
    val amount: String = "",
    val option: String = "",
    val from: String = "0",
    val to: String = "",
    val text: String = "",
    val enabled: Boolean = true,
) {
    fun step(): CraftRecipeStep? {
        if (!enabled) return null
        val value =
            tool.amountRange?.let { amount.toDoubleOrNull() ?: error("Enter a valid amount.") }
        if (value == 0.0) return null
        val range =
            if (tool.kind == MediaProjectKind.PHOTO) null
            else
                CraftRecipeRange(
                    CraftRecipeTime.parseSeconds(from) ?: error("Enter a valid start."),
                    if (to.isBlank()) null
                    else CraftRecipeTime.parseSeconds(to) ?: error("Enter a valid end."),
                )
        return CraftRecipeStep(
            tool,
            value,
            option.ifBlank { null },
            range,
            text.trim().ifBlank { null },
        )
    }

    companion object {
        fun create(tool: CraftRecipeTool): RecipeRow {
            val defaultAmount = when {
                tool.amountRange == null -> ""
                tool == CraftRecipeTool.VIDEO_FILM_LOOK -> "100"
                tool == CraftRecipeTool.VIDEO_VOLUME -> "-6"
                tool == CraftRecipeTool.PHOTO_EXPOSURE -> "0.35"
                tool == CraftRecipeTool.PHOTO_BLUR -> "4"
                tool == CraftRecipeTool.PHOTO_BLUR_BG -> "10"
                tool == CraftRecipeTool.PHOTO_SHARPEN -> "80"
                tool == CraftRecipeTool.PHOTO_DENOISE -> "4"
                tool == CraftRecipeTool.PHOTO_GRAIN -> "6"
                tool == CraftRecipeTool.PHOTO_VIGNETTE -> "-25"
                else -> "20"
            }
            val defaultText = if (tool == CraftRecipeTool.PHOTO_TEXT) "جمال التفاصيل" else ""
            return RecipeRow(
                tool,
                defaultAmount,
                tool.options.firstOrNull().orEmpty(),
                text = defaultText,
            )
        }

        fun from(step: CraftRecipeStep) =
            RecipeRow(
                step.tool,
                step.amount?.toString().orEmpty(),
                step.option.orEmpty(),
                CraftRecipeTime.formatSeconds(step.range?.from ?: 0),
                step.range?.to?.let(CraftRecipeTime::formatSeconds).orEmpty(),
                step.text.orEmpty(),
            )
    }
}

private val recipeRowsSaver =
    listSaver<List<RecipeRow>, String>(
        save = { rows ->
            rows.flatMap {
                listOf(
                    it.tool.name,
                    it.amount,
                    it.option,
                    it.from,
                    it.to,
                    it.text,
                    it.enabled.toString(),
                )
            }
        },
        restore = { fields ->
            fields.chunked(7).map {
                RecipeRow(
                    CraftRecipeTool.valueOf(it[0]),
                    it[1],
                    it[2],
                    it[3],
                    it[4],
                    it[5],
                    it[6] == "true",
                )
            }
        },
    )

/** The same typed editor is used by a generated card and the saved recipe library. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkshopRecipeEditor(
    title: String,
    kind: MediaProjectKind,
    initial: CraftEditRecipe?,
    language: AppLanguage,
    onSave: (CraftEditRecipe) -> Unit,
    onPreview: ((CraftEditRecipe) -> Boolean)? = null,
    preview: WorkshopRecipePreview? = null,
    ready: Boolean = true,
) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    val photo = kind == MediaProjectKind.PHOTO
    val tabs =
        if (photo) listOf(RecipeTab.LOOKS, RecipeTab.ADJUST, RecipeTab.DESIGN, RecipeTab.CROP, RecipeTab.STEPS)
        else
            listOf(
                RecipeTab.LOOKS,
                RecipeTab.ADJUST,
                RecipeTab.SOUND,
                RecipeTab.TITLES,
                RecipeTab.STEPS,
            )
    val originalRows = remember(initial) { initial?.steps?.map(RecipeRow::from).orEmpty() }
    var rows by
        rememberSaveable(initial, stateSaver = recipeRowsSaver) { mutableStateOf(originalRows) }
    var chosenTab by
        rememberSaveable(initial) {
            mutableStateOf(originalRows.firstOrNull()?.tool?.tab()?.name ?: RecipeTab.LOOKS.name)
        }
    var customize by rememberSaveable(initial) { mutableStateOf(initial == null) }
    var original by rememberSaveable { mutableStateOf(false) }
    var live by rememberSaveable {
        mutableStateOf(preview?.active == true && preview.rendered == initial)
    }
    var submitted by remember { mutableStateOf<CraftEditRecipe?>(null) }
    var lastEdited by remember { mutableStateOf<ImageBitmap?>(null) }
    val previewFocus = remember { BringIntoViewRequester() }

    val tab = RecipeTab.valueOf(chosenTab)
    val resolution =
        remember(rows) {
            runCatching {
                rows.mapNotNull(RecipeRow::step).takeIf { it.isNotEmpty() }?.let(::CraftEditRecipe)
            }
        }
    val recipe = resolution.getOrNull()
    val vector = recipe?.steps?.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE } == true
    val requestPreview = onPreview
    val rendered = preview?.rendered == recipe && preview?.edited != null && recipe != null
    LaunchedEffect(preview?.edited, preview?.active, preview?.rendered) {
        if (preview?.active == true && preview.edited != null && preview.rendered != null) {
            lastEdited = preview.edited
            live = true
        }
    }
    LaunchedEffect(preview?.active) {
        if (preview?.active == true) previewFocus.bringIntoView()
    }
    // Debounce edits and keep the last frame on screen while the native session is busy.
    LaunchedEffect(live, recipe, submitted, ready, preview?.active) {
        if (
            !photo ||
                vector ||
                !live ||
                !ready ||
                preview?.active != true ||
                recipe == null ||
                recipe == submitted ||
                recipe == preview.rendered ||
                requestPreview == null
        )
            return@LaunchedEffect
        delay(220)
        if (requestPreview(recipe)) submitted = recipe
    }

    fun change(row: RecipeRow) {
        rows = rows.map { if (it.tool == row.tool) row else it }
    }
    fun add(tool: CraftRecipeTool) {
        if (rows.size >= CraftEditRecipe.MAX_STEPS || rows.any { it.tool == tool }) return
        val new = RecipeRow.create(tool)
        val cropBefore = rows.indexOfFirst {
            it.tool == CraftRecipeTool.PHOTO_FLIP || it.tool == CraftRecipeTool.PHOTO_ROTATE
        }
        val format = rows.indexOfFirst { it.tool == CraftRecipeTool.PHOTO_FORMAT }
        rows =
            when {
                tool == CraftRecipeTool.PHOTO_CROP && cropBefore >= 0 ->
                    rows.toMutableList().apply { add(cropBefore, new) }
                format >= 0 -> rows.toMutableList().apply { add(format, new) }
                else -> rows + new
            }
    }

    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface2, HearthShapes.card)
            .padding(12.dp)
            .hearthTag("workshop.recipe.editor"),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().bringIntoViewRequester(previewFocus),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                HearthIconButton(
                    HearthIconName.Adjust,
                    tr("Customize tools", "خصّص الأدوات", "自定义工具"),
                    { customize = !customize },
                    selected = customize,
                )
            }
            if (preview?.original != null) {
                val frame =
                    if (original || recipe == null) preview.original
                    else (preview.edited ?: lastEdited ?: preview.original)
                Image(
                    frame,
                    if (original || frame === preview.original) tr("Original", "الأصل", "原图")
                    else tr("Craft preview", "معاينة Craft", "Craft 预览"),
                    Modifier.fillMaxWidth()
                        .height(206.dp)
                        .clip(HearthShapes.field)
                        .background(HearthColors.background),
                    contentScale = ContentScale.Fit,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            original -> tr("Original", "الأصل", "原图")
                            rendered -> tr("Preview", "معاينة", "预览")
                            live && preview.active && !ready ->
                                tr("Updating preview", "جارٍ تحديث المعاينة", "正在更新预览")
                            frame !== preview.original ->
                                tr("Previous preview", "المعاينة السابقة", "上次预览")
                            else ->
                                tr(
                                    "Original · preview your recipe",
                                    "الأصل · عاين وصفتك",
                                    "原图 · 预览配方",
                                )
                        },
                        Modifier.weight(1f),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                    if (preview.edited != null || lastEdited != null)
                        HearthChoiceChip(
                            tr("Compare original", "قارن بالأصل", "对比原图"),
                            original,
                            { original = !original },
                        )
                }
            }
        }

        val visibleTabs =
            if (customize || originalRows.isEmpty()) tabs
            else
                tabs.filter {
                    it == tab ||
                        it == RecipeTab.STEPS ||
                        originalRows.any { row -> row.tool.tab() == it }
                }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            visibleTabs.forEach { item ->
                HearthChoiceChip(
                    item.label(language),
                    tab == item,
                    { chosenTab = item.name },
                    Modifier.hearthTag("workshop.recipe.tab." + item.name.lowercase()),
                )
            }
        }

        if (photo && tab == RecipeTab.LOOKS) {
            val looks = listOf(
                CraftRecipeTool.PHOTO_AUTO_TONE,
                CraftRecipeTool.PHOTO_MONO,
                CraftRecipeTool.PHOTO_OIL_PAINT,
                CraftRecipeTool.PHOTO_INVERT,
            )
            val used = rows.filter { it.tool in looks && it.enabled }.map { it.tool }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthChoiceChip(
                    tr("None", "بلا فلتر", "无滤镜"),
                    used.isEmpty(),
                    { rows = rows.filterNot { it.tool in looks } },
                    Modifier.hearthTag("workshop.look.none"),
                )
                looks.forEach { look ->
                    HearthChoiceChip(
                        look.label(language),
                        look in used,
                        {
                            rows = rows.filterNot { it.tool in looks }
                            add(look)
                        },
                        Modifier.hearthTag("workshop.look." + look.wireId),
                    )
                }
            }
        } else if (tab == RecipeTab.STEPS) {
            rows.forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    HearthToggle(
                        row.tool.label(language),
                        row.enabled,
                        { change(row.copy(enabled = it)) },
                        Modifier.weight(1f),
                    )
                    HearthIconButton(
                        HearthIconName.NudgeUp,
                        tr("Move earlier", "حرّك للأعلى", "上移"),
                        {
                            rows = rows.toMutableList().apply { add(index - 1, removeAt(index)) }
                        },
                        enabled = index > 0,
                    )
                    HearthIconButton(
                        HearthIconName.Delete,
                        tr("Remove step", "احذف الخطوة", "移除步骤"),
                        { rows = rows.filterNot { it.tool == row.tool } },
                    )
                }
            }
        } else {
            rows
                .filter { it.tool.tab() == tab }
                .forEach { row ->
                    key(row.tool) { RecipeStepEditor(row, language, ::change) }
                }
            val available =
                CraftRecipeTool.entries.filter { tool ->
                    tool.kind == kind && tool.tab() == tab && rows.none { it.tool == tool }
                }
            if (customize && available.isNotEmpty() && rows.size < CraftEditRecipe.MAX_STEPS) {
                HearthDropdown(
                    tr("Add a step", "أضف خطوة", "添加步骤"),
                    available.map { HearthDropdownOption(it.name, it.label(language)) },
                    "",
                    { add(CraftRecipeTool.valueOf(it)) },
                    modifier = Modifier.hearthTag("workshop.recipe.add"),
                )
            }
        }
        if (rendered && preview?.canApply == true) preview.compare?.invoke()
        resolution.exceptionOrNull()?.let {
            Text(it.message.orEmpty(), style = HearthType.caption, color = HearthColors.warning)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (requestPreview != null) {
                if (rendered && preview?.canApply == true)
                    HearthButton(
                        preview.applyLabel ?: tr("Apply edits", "طبّق التعديلات", "应用编辑"),
                        {
                            live = false
                            submitted = null
                            lastEdited = null
                            preview.onApply()
                        },
                        Modifier.hearthTag("craft.assistant.apply"),
                        enabled = ready,
                        compact = true,
                    )
                else
                    HearthButton(
                        if (vector) tr("Add SVG layer…", "إضافة طبقة SVG…", "添加 SVG 图层…")
                        else tr("Preview", "معاينة", "预览"),
                        {
                            if (recipe != null && requestPreview(recipe) && !vector) {
                                submitted = recipe
                                live = true
                                original = false
                            }
                        },
                        Modifier.hearthTag("workshop.recipe.preview"),
                        enabled = ready && recipe != null,
                        compact = true,
                    )
                if (preview?.active == true)
                    HearthButton(
                        tr("Discard preview", "تجاهل المعاينة", "舍弃预览"),
                        {
                            live = false
                            submitted = null
                            lastEdited = null
                            preview.onDiscard()
                        },
                        variant = HearthButtonVariant.Quiet,
                        enabled = ready,
                        compact = true,
                    )
            }
            if (recipe != null)
                HearthButton(
                    tr("Save recipe", "احفظ الوصفة", "保存配方"),
                    { onSave(recipe) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = ready,
                    compact = true,
                )
            if (rows != originalRows)
                HearthButton(
                    tr("Reset", "إعادة ضبط", "重置"),
                    { rows = originalRows },
                    variant = HearthButtonVariant.Quiet,
                    compact = true,
                )
        }
    }
}

@Composable
private fun RecipeStepEditor(row: RecipeRow, language: AppLanguage, onChange: (RecipeRow) -> Unit) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    val range = row.tool.amountRange
    val label = row.tool.label(language)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (range != null) {
            val value = row.amount.toFloatOrNull() ?: 0f
            HearthRulerSlider(
                value,
                { onChange(row.copy(amount = ((it * 100).roundToInt() / 100.0).toString())) },
                if (row.tool == CraftRecipeTool.VIDEO_FILM_LOOK)
                    tr("Look strength", "قوة المظهر", "风格强度")
                else label,
                amountCaption(row.tool, value),
                Modifier.hearthTag("workshop.amount." + row.tool.wireId),
                range = if (row.tool == CraftRecipeTool.VIDEO_FILM_LOOK) 1f..200f
                    else minOf(0f, range.start.toFloat())..range.endInclusive.toFloat(),
                step =
                    when (row.tool) {
                        CraftRecipeTool.PHOTO_EXPOSURE -> 0.05f
                        CraftRecipeTool.PHOTO_BLUR,
                        CraftRecipeTool.PHOTO_BLUR_BG,
                        CraftRecipeTool.PHOTO_DENOISE,
                        CraftRecipeTool.VIDEO_VOLUME -> 0.5f
                        CraftRecipeTool.PHOTO_SHARPEN -> 5f
                        else -> 1f
                    },
                enabled = row.enabled,
            )
        }
        if (row.tool.options.isNotEmpty())
            HearthDropdown(
                label,
                row.tool.options.map { HearthDropdownOption(it, recipeOption(it, language)) },
                row.option,
                { onChange(row.copy(option = it)) },
                enabled = row.enabled,
            )
        if (row.tool == CraftRecipeTool.VIDEO_TITLE || row.tool == CraftRecipeTool.PHOTO_TEXT)
            HearthTextField(
                row.text,
                { onChange(row.copy(text = it.take(160))) },
                if (row.tool == CraftRecipeTool.PHOTO_TEXT)
                    tr("Text (Arabic or English)", "النص (عربي أو إنجليزي)", "文字（支持阿拉伯语/英语）")
                else tr("Title text", "نص العنوان", "标题文字"),
                enabled = row.enabled,
            )
        if (row.tool.kind == MediaProjectKind.PHOTO && range == null && row.tool.options.isEmpty())
            Text(label, style = HearthType.label, color = HearthColors.textPrimary)
        if (row.tool.kind == MediaProjectKind.VIDEO) {
            if (range == null && row.tool.options.isEmpty())
                Text(label, style = HearthType.label, color = HearthColors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthValueField(
                    row.from,
                    { onChange(row.copy(from = it.take(24))) },
                    tr("From (s)", "من (ث)", "起点（秒）"),
                    Modifier.weight(1f).hearthTag("workshop.timeline.from." + row.tool.wireId),
                    enabled = row.enabled,
                )
                HearthValueField(
                    row.to,
                    { onChange(row.copy(to = it.take(24))) },
                    tr("To (s)", "إلى (ث)", "终点（秒）"),
                    Modifier.weight(1f).hearthTag("workshop.timeline.to." + row.tool.wireId),
                    enabled = row.enabled,
                )
            }
            Text(
                tr(
                    "Seconds from the clip start. Blank To uses the clip end.",
                    "الثواني من بداية المقطع. اترك النهاية فارغة لاستخدام نهاية المقطع.",
                    "从片段起点算秒。终点留空使用片段结尾。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}

private fun CraftRecipeTool.tab() =
    when (this) {
        CraftRecipeTool.PHOTO_AUTO_TONE,
        CraftRecipeTool.PHOTO_MONO,
        CraftRecipeTool.PHOTO_OIL_PAINT,
        CraftRecipeTool.PHOTO_INVERT,
        CraftRecipeTool.VIDEO_MONO,
        CraftRecipeTool.VIDEO_INVERT,
        CraftRecipeTool.VIDEO_FILM_LOOK,
        CraftRecipeTool.VIDEO_MIRROR -> RecipeTab.LOOKS
        CraftRecipeTool.PHOTO_REMOVE_BG,
        CraftRecipeTool.PHOTO_BLUR_BG,
        CraftRecipeTool.PHOTO_TEXT,
        CraftRecipeTool.PHOTO_LAYER_FX,
        CraftRecipeTool.PHOTO_VECTORIZE,
        CraftRecipeTool.PHOTO_WARP -> RecipeTab.DESIGN
        CraftRecipeTool.PHOTO_CROP,
        CraftRecipeTool.PHOTO_FORMAT,
        CraftRecipeTool.PHOTO_ROTATE,
        CraftRecipeTool.PHOTO_FLIP -> RecipeTab.CROP
        CraftRecipeTool.VIDEO_VOLUME,
        CraftRecipeTool.VIDEO_MUTE -> RecipeTab.SOUND
        CraftRecipeTool.VIDEO_TITLE -> RecipeTab.TITLES
        else -> RecipeTab.ADJUST
    }

private fun RecipeTab.label(language: AppLanguage) =
    when (this) {
        RecipeTab.LOOKS -> language.workshopText("Looks", "المظاهر", "外观")
        RecipeTab.ADJUST -> language.workshopText("Adjust", "اضبط", "调整")
        RecipeTab.DESIGN -> language.workshopText("Design & BG", "تصميم وخلفية", "设计与背景")
        RecipeTab.CROP -> language.workshopText("Size & crop", "المقاس والقصّ", "尺寸与裁剪")
        RecipeTab.SOUND -> language.workshopText("Sound", "الصوت", "声音")
        RecipeTab.TITLES -> language.workshopText("Titles", "العناوين", "标题")
        RecipeTab.STEPS -> language.workshopText("Steps", "الخطوات", "步骤")
    }

fun CraftRecipeTool.label(language: AppLanguage) =
    when (this) {
        CraftRecipeTool.PHOTO_MONO,
        CraftRecipeTool.VIDEO_MONO -> language.workshopText("Black & white", "أبيض وأسود", "黑白")
        CraftRecipeTool.PHOTO_INVERT,
        CraftRecipeTool.VIDEO_INVERT -> language.workshopText("Invert", "عكس الألوان", "反相")
        CraftRecipeTool.PHOTO_AUTO_TONE -> language.workshopText("Auto tone", "ضبط تلقائي", "自动色调")
        CraftRecipeTool.PHOTO_REMOVE_BG -> language.workshopText("Remove background", "إزالة الخلفية", "移除背景")
        CraftRecipeTool.PHOTO_OIL_PAINT -> language.workshopText("Oil paint", "رسم زيتي", "油画效果")
        CraftRecipeTool.PHOTO_BRIGHTNESS,
        CraftRecipeTool.VIDEO_BRIGHTNESS -> language.workshopText("Brightness", "السطوع", "亮度")
        CraftRecipeTool.PHOTO_CONTRAST,
        CraftRecipeTool.VIDEO_CONTRAST -> language.workshopText("Contrast", "التباين", "对比度")
        CraftRecipeTool.PHOTO_EXPOSURE -> language.workshopText("Exposure", "التعريض", "曝光")
        CraftRecipeTool.PHOTO_SHADOWS -> language.workshopText("Shadows", "الظلال", "阴影")
        CraftRecipeTool.PHOTO_HIGHLIGHTS -> language.workshopText("Highlights", "الإضاءة", "高光")
        CraftRecipeTool.PHOTO_SATURATION -> language.workshopText("Saturation", "التشبّع", "饱和度")
        CraftRecipeTool.PHOTO_VIBRANCE -> language.workshopText("Vibrance", "الحيوية", "自然饱和度")
        CraftRecipeTool.PHOTO_WARMTH -> language.workshopText("Warmth", "الدفء", "色温")
        CraftRecipeTool.PHOTO_CLARITY -> language.workshopText("Clarity", "الوضوح", "清晰度")
        CraftRecipeTool.PHOTO_DEHAZE -> language.workshopText("Dehaze", "إزالة الضباب", "去朦胧")
        CraftRecipeTool.PHOTO_VIGNETTE -> language.workshopText("Vignette", "تعتيم الأطراف", "暗角")
        CraftRecipeTool.PHOTO_BLUR,
        CraftRecipeTool.VIDEO_BLUR -> language.workshopText("Blur", "تمويه", "模糊")
        CraftRecipeTool.PHOTO_BLUR_BG -> language.workshopText("Background bokeh", "تمويه الخلفية", "背景虚化")
        CraftRecipeTool.PHOTO_SHARPEN -> language.workshopText("Sharpen", "الحدة", "锐化")
        CraftRecipeTool.PHOTO_DENOISE -> language.workshopText("Denoise", "تقليل الضوضاء", "降噪")
        CraftRecipeTool.PHOTO_GRAIN -> language.workshopText("Film grain", "تحبّب الفيلم", "胶片颗粒")
        CraftRecipeTool.PHOTO_WARP -> language.workshopText("Warp", "تشويه حر", "变形")
        CraftRecipeTool.PHOTO_TEXT -> language.workshopText("Typography", "نص وخط عربي", "文字与书法")
        CraftRecipeTool.PHOTO_LAYER_FX -> language.workshopText("Layer FX", "تأثيرات الطبقة", "图层样式 FX")
        CraftRecipeTool.PHOTO_VECTORIZE -> language.workshopText("Vectorize (Unlimited-SVG)", "تحويل إلى SVG", "矢量化（Unlimited-SVG）")
        CraftRecipeTool.PHOTO_CROP -> language.workshopText("Crop", "قصّ", "裁剪")
        CraftRecipeTool.PHOTO_FORMAT ->
            language.workshopText("Fit output size", "القصّ إلى مقاس الإخراج", "适配输出尺寸")
        CraftRecipeTool.PHOTO_ROTATE -> language.workshopText("Rotate", "تدوير", "旋转")
        CraftRecipeTool.PHOTO_FLIP -> language.workshopText("Flip", "قلب", "翻转")
        CraftRecipeTool.VIDEO_FILM_LOOK -> language.workshopText("Film look", "مظهر الفيلم", "胶片风格")
        CraftRecipeTool.VIDEO_VOLUME -> language.workshopText("Volume", "مستوى الصوت", "音量")
        CraftRecipeTool.VIDEO_MUTE -> language.workshopText("Mute", "كتم الصوت", "静音")
        CraftRecipeTool.VIDEO_TITLE -> language.workshopText("Title", "عنوان", "标题")
        CraftRecipeTool.VIDEO_MIRROR -> language.workshopText("Mirror", "عكس أفقي", "水平镜像")
        CraftRecipeTool.VIDEO_SATURATION -> language.workshopText("Saturation", "التشبّع", "饱和度")
        CraftRecipeTool.VIDEO_WARMTH -> language.workshopText("Warmth", "الدفء", "色温")
        CraftRecipeTool.VIDEO_VINTAGE -> language.workshopText("Vintage fade", "بهتان فيلم", "复古褪色")
        CraftRecipeTool.VIDEO_SHARPEN -> language.workshopText("Sharpen", "الحدة", "锐化")
        CraftRecipeTool.VIDEO_GRAIN -> language.workshopText("Film grain", "تحبّب الفيلم", "胶片颗粒")
    }

private fun recipeOption(id: String, language: AppLanguage) =
    when (id) {
        "square" -> "1:1"
        "portrait" -> "4:5"
        "wide" -> "16:9"
        "tall" -> "9:16"
        "header" -> "3:1"
        CraftPhotoFormat.X_HEADER.wireId ->
            "X / Twitter · ${CraftPhotoFormat.X_HEADER.dimensions} px"
        CraftPhotoFormat.WHATSAPP_STICKER_SIZE.wireId ->
            "WhatsApp · ${CraftPhotoFormat.WHATSAPP_STICKER_SIZE.dimensions} px"
        CraftPhotoFormat.INSTAGRAM_SQUARE.wireId ->
            "Instagram Square · ${CraftPhotoFormat.INSTAGRAM_SQUARE.dimensions} px"
        CraftPhotoFormat.INSTAGRAM_PORTRAIT.wireId ->
            "Instagram 4:5 · ${CraftPhotoFormat.INSTAGRAM_PORTRAIT.dimensions} px"
        CraftPhotoFormat.STORY_REEL.wireId ->
            "Story / Reel · ${CraftPhotoFormat.STORY_REEL.dimensions} px"
        CraftPhotoFormat.YOUTUBE_THUMBNAIL.wireId ->
            "YouTube · ${CraftPhotoFormat.YOUTUBE_THUMBNAIL.dimensions} px"
        "amiri" -> language.workshopText("Amiri · Naskh", "أميري · نسخ", "Amiri · 纳斯赫")
        "reem_kufi" -> language.workshopText("Reem Kufi", "ريم كوفي", "Reem Kufi")
        "aref_ruqaa" -> language.workshopText("Aref Ruqaa", "عارف رقعة", "Aref Ruqaa")
        "cairo" -> language.workshopText("Cairo · Modern", "كايرو · حديث", "Cairo · 现代")
        "rakkas" -> language.workshopText("Rakkas · Thuluth", "رقّاص · ثلث", "Rakkas · 苏鲁斯")
        "drop_shadow" -> language.workshopText("Drop shadow", "ظل", "投影")
        "outline" -> language.workshopText("Outline stroke", "حدود", "描边")
        "outer_glow" -> language.workshopText("Outer glow", "توهّج", "外发光")
        "gold_gradient" -> language.workshopText("Gold gradient", "تدرّج ذهبي", "金色渐变")
        "bevel_3d" -> language.workshopText("3D bevel", "بروز ثلاثي الأبعاد", "3D 斜面")
        "logo" -> language.workshopText("Logo · Calligraphy (temp 0.0)", "شعار · خط عربي (0.0)", "徽标 · 书法 (0.0)")
        "diagram" -> language.workshopText("Diagram · UI (temp 0.1)", "مخطط · واجهة (0.1)", "图表 · 界面 (0.1)")
        "sketch" -> language.workshopText("Sketch · Ink (temp 0.25)", "رسم · حبر (0.25)", "草图 · 线稿 (0.25)")
        "poster" -> language.workshopText("Photo poster (temp 0.65)", "بوستر صورة (0.65)", "照片海报 (0.65)")
        "sticker" -> language.workshopText("Sticker cutout (Remove BG + SVG)", "ملصق مفرغ (إزالة خلفية + SVG)", "贴纸抠图（去背景 + SVG）")
        "around" -> "180°"
        else -> CraftRecipeFilmLook.fromWireId(id)?.label(language)
            ?: id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

private fun amountCaption(tool: CraftRecipeTool, value: Float): String {
    val text =
        if (value == value.roundToInt().toFloat()) value.roundToInt().toString()
        else value.toString()
    return when (tool) {
        CraftRecipeTool.PHOTO_EXPOSURE -> "$text EV"
        CraftRecipeTool.VIDEO_VOLUME -> "$text dB"
        CraftRecipeTool.PHOTO_BLUR,
        CraftRecipeTool.PHOTO_BLUR_BG -> "$text px / 1k"
        CraftRecipeTool.VIDEO_FILM_LOOK,
        CraftRecipeTool.PHOTO_SHARPEN,
        CraftRecipeTool.PHOTO_GRAIN -> "$text%"
        else -> text
    }
}
