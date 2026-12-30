package dev.hearth.feature.workshop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkshopGeneratedCard(
    card: WorkshopCard,
    language: AppLanguage,
    nativeEnabled: Boolean,
    modelEnabled: Boolean,
    replyEnabled: Boolean,
    recipePreview: WorkshopRecipePreview? = null,
    onSaveRecipe: (String, CraftEditRecipe) -> Unit = { _, _ -> },
    reviewingLaunch: Boolean = false,
    onAction: (WorkshopAction) -> Boolean,
) {
    fun tr(en: String, ar: String, zh: String) = language.workshopText(en, ar, zh)
    if (card is WorkshopCard.Workflow) {
        var vector by remember(card) { mutableStateOf<CraftEditRecipe?>(null) }
        vector?.let { recipe ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { vector = null },
                title = { Text(tr("Add an SVG layer?", "إضافة طبقة SVG؟", "添加 SVG 图层？")) },
                text = { Text(tr(
                    "Tracing adds a layer directly. If you configured an SVG server, the image will be sent there.",
                    "يضيف التتبع طبقة مباشرةً. إذا أعددت خادم SVG فستُرسل الصورة إليه.",
                    "描摹将直接添加图层。如已配置 SVG 服务器，图片将发送至该服务器。")) },
                confirmButton = {
                    HearthButton(tr("Add layer", "إضافة طبقة", "添加图层"), {
                        vector = null
                        onAction(WorkshopAction.Workflow(recipe, confirmVector = true))
                    }, enabled = nativeEnabled)
                },
                dismissButton = {
                    HearthButton(tr("Cancel", "إلغاء", "取消"), { vector = null }, variant = HearthButtonVariant.Quiet)
                },
                containerColor = HearthColors.surface2,
                titleContentColor = HearthColors.textPrimary,
                textContentColor = HearthColors.textSecondary,
            )
        }
        WorkshopRecipeEditor(
            card.title,
            if (card.photo) MediaProjectKind.PHOTO else MediaProjectKind.VIDEO,
            card.recipe,
            language,
            { onSaveRecipe(card.title, it) },
            onPreview = { recipe ->
                if (recipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }) {
                    vector = recipe
                    false
                } else onAction(WorkshopAction.Workflow(recipe))
            },
            preview = recipePreview,
            ready = nativeEnabled,
        )
        return
    }
    Column(
        Modifier.fillMaxWidth().background(HearthColors.surface2, HearthShapes.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(card.title, style = HearthType.title, color = HearthColors.textPrimary)
        val preview = tr("Preview", "معاينة", "预览")
        when (card) {
            is WorkshopCard.Playback -> {
                HearthButton(
                    if (card.play) tr("Play in timeline", "تشغيل في المخطط الزمني", "在时间线上播放")
                    else tr("Go to frame", "الانتقال إلى الإطار", "跳转到帧"),
                    { onAction(WorkshopAction.Playback) },
                    Modifier.hearthTag("workshop.playback.open"), enabled = nativeEnabled,
                )
            }
            is WorkshopCard.Export -> {
                Text(tr("Check the settings and choose where to save.",
                    "راجع الإعدادات واختر مكان الحفظ.", "检查设置并选择保存位置。"),
                    style = HearthType.body, color = HearthColors.textSecondary)
                HearthButton(
                    tr("Review export", "مراجعة التصدير", "检查导出设置"),
                    { onAction(WorkshopAction.Export) },
                    Modifier.hearthTag("workshop.export.open"), enabled = nativeEnabled,
                )
            }
            is WorkshopCard.TimelineOp -> {
                Text(
                    tr(
                        "Review the result before opening an editable copy. The original stays intact.",
                        "راجع النتيجة قبل فتح نسخة قابلة للتعديل. سيبقى المشروع الأصلي كما هو.",
                        "查看结果后再打开可编辑副本。原项目保持不变。",
                    ),
                    style = HearthType.body,
                    color = HearthColors.textSecondary,
                )
                if (!reviewingLaunch) HearthButton(
                    tr("Preview copy", "معاينة النسخة", "预览副本"),
                    { onAction(WorkshopAction.TimelineOp) },
                    Modifier.hearthTag("workshop.timeline.copy"), enabled = nativeEnabled,
                )
            }
            is WorkshopCard.Native -> {
                card.choices.forEach { choice ->
                    Text(listOfNotNull(choice.reviewLabel, choice.text).joinToString(" · "),
                        style = HearthType.body, color = HearthColors.textPrimary)
                }
                if (!reviewingLaunch) HearthButton(
                    preview, { onAction(WorkshopAction.Native) },
                    Modifier.hearthTag("workshop.native.preview"), enabled = nativeEnabled,
                )
            }
            is WorkshopCard.Photo -> {
                var mono by rememberSaveable(card.monochrome) { mutableStateOf(card.monochrome) }
                var crop by rememberSaveable(card.crop.name) { mutableStateOf(card.crop.name) }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HearthChoiceChip(
                        tr("Keep color", "ابقِ الألوان", "保留色彩"),
                        !mono,
                        { mono = false },
                    )
                    HearthChoiceChip(
                        tr("Black & white", "أسود وأبيض", "黑白"),
                        mono,
                        { mono = true },
                        Modifier.hearthTag("workshop.photo.mono"),
                    )
                }
                HearthDropdown(
                    tr("Crop", "قصّ", "裁剪"),
                    WorkshopCrop.entries.map {
                        HearthDropdownOption(it.name, cropLabel(it, language))
                    },
                    crop,
                    { crop = it },
                    modifier = Modifier.hearthTag("workshop.photo.crop"),
                )
                val framing = WorkshopCrop.entries.single { it.name == crop }
                HearthButton(
                    preview,
                    { onAction(WorkshopAction.Photo(mono, framing)) },
                    Modifier.hearthTag("workshop.recipe.preview"),
                    enabled = nativeEnabled && (mono || framing != WorkshopCrop.KEEP),
                    compact = true,
                )
            }
            is WorkshopCard.Timeline -> {
                var look by rememberSaveable(card.look.name) { mutableStateOf(card.look.name) }
                val selected = WorkshopLook.valueOf(look)
                var intensity by rememberSaveable(card.intensity) { mutableIntStateOf(card.intensity) }
                var from by rememberSaveable(card.from) { mutableStateOf(card.from.toString()) }
                var to by rememberSaveable(card.to) { mutableStateOf(card.to.toString()) }
                val start = workshopSeconds(from)
                val end = workshopSeconds(to)
                val numberError = tr("Enter seconds", "أدخل الثواني", "输入秒数")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WorkshopLook.entries.forEach { item ->
                        HearthChoiceChip(
                            when (item) {
                                WorkshopLook.BLACK_WHITE -> tr("Black & white", "أسود وأبيض", "黑白")
                                WorkshopLook.INVERT -> tr("Invert", "اعكس الألوان", "反相")
                                else -> requireNotNull(item.film).preset.label(language)
                            },
                            look == item.name,
                            { look = item.name },
                        )
                    }
                }
                if (selected.film != null) HearthRulerSlider(
                    intensity.toFloat(),
                    { intensity = it.roundToInt().coerceIn(1, 200) },
                    tr("Look strength", "قوة المظهر", "风格强度"),
                    "$intensity%",
                    Modifier.hearthTag("workshop.timeline.intensity"),
                    range = 1f..200f,
                    step = 1f,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthValueField(
                        from,
                        { from = it.take(12) },
                        tr("From (s)", "من (ث)", "起点（秒）"),
                        Modifier.weight(1f).hearthTag("workshop.timeline.from"),
                        error = numberError.takeIf { from.isNotBlank() && start == null },
                    )
                    HearthValueField(
                        to,
                        { to = it.take(12) },
                        tr("To (s)", "إلى (ث)", "终点（秒）"),
                        Modifier.weight(1f).hearthTag("workshop.timeline.to"),
                        error =
                            when {
                                to.isNotBlank() && end == null -> numberError
                                start != null && end != null && end <= start ->
                                    tr("Must be after From", "يجب أن يكون بعد البداية", "须晚于起点")
                                else -> null
                            },
                    )
                }
                HearthButton(
                    preview,
                    {
                        if (start != null && end != null)
                            onAction(
                                WorkshopAction.Timeline(selected, start, end, if (selected.film == null) 100 else intensity)
                            )
                    },
                    Modifier.hearthTag("workshop.recipe.preview"),
                    compact = true,
                    enabled =
                        nativeEnabled &&
                            start != null &&
                            end != null &&
                            WorkshopCards.validRange(start, end),
                )
            }
            is WorkshopCard.Choices -> {
                CraftStarterTemplate.entries
                    .find { it.id == card.starterIds.firstOrNull() }
                    ?.let { starter ->
                        WorkshopStarterTemplates(
                            starter.recipe.kind,
                            language,
                            { title, recipe -> onAction(WorkshopAction.Starter(title, recipe)) },
                            enabled = nativeEnabled,
                            offered = card.starterIds,
                        )
                    }
                card.options.forEachIndexed { index, option ->
                    HearthButton(
                        option.label,
                        { onAction(WorkshopAction.Reply(index)) },
                        Modifier.fillMaxWidth().hearthTag("workshop.reply.$index"),
                        variant = HearthButtonVariant.Secondary,
                        enabled = replyEnabled,
                        compact = true,
                    )
                }
            }
            is WorkshopCard.Launch -> WorkshopLaunchCard(
                card, language, nativeEnabled, modelEnabled, reviewingLaunch, onAction,
            )
            is WorkshopCard.Request -> {
                var words by rememberSaveable(card.instruction) { mutableStateOf(card.instruction) }
                HearthTextField(
                    words,
                    { words = it.take(WorkshopCards.MAX_PROMPT) },
                    tr("Edit request", "طلب التعديل", "编辑指令"),
                    Modifier.fillMaxWidth(),
                    singleLine = false,
                )
                HearthButton(
                    tr("Plan on device", "خطّط على الجهاز", "在设备上规划"),
                    { onAction(WorkshopAction.Request(words)) },
                    enabled = modelEnabled && words.isNotBlank(),
                    compact = true,
                )
            }
            is WorkshopCard.Workflow -> Unit
        }
    }
}

private fun workshopSeconds(value: String): Double? =
    buildString {
            value.trim().forEach { char ->
                when (char) {
                    ',',
                    '٫' -> append('.')
                    else -> append(char.digitToIntOrNull()?.digitToChar() ?: char)
                }
            }
        }
        .toDoubleOrNull()
        ?.takeIf { it.isFinite() && it >= 0 }

private fun cropLabel(crop: WorkshopCrop, language: AppLanguage): String =
    when (crop) {
        WorkshopCrop.KEEP -> language.workshopText("No crop", "بدون قص", "不裁剪")
        WorkshopCrop.SQUARE -> language.workshopText("Square · 1:1", "مربع · ١:١", "正方形 · 1:1")
        WorkshopCrop.LEFT -> language.workshopText("Left half", "النصف الأيسر", "左半边")
        WorkshopCrop.RIGHT -> language.workshopText("Right half", "النصف الأيمن", "右半边")
        WorkshopCrop.TOP -> language.workshopText("Top half", "النصف الأعلى", "上半边")
        WorkshopCrop.BOTTOM -> language.workshopText("Bottom half", "النصف الأسفل", "下半边")
    }
