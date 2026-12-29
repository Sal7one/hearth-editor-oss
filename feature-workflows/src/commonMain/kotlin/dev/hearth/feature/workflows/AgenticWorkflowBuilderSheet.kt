package dev.hearth.feature.workflows

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.*
import dev.hearth.core.model.CraftRecipeTool.*
import dev.hearth.core.ui.*
import kotlin.math.roundToInt
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val draftSaver = Saver<List<AgenticDraftStep>, String>(
    save = { Json.encodeToString(it) },
    restore = { Json.decodeFromString<List<AgenticDraftStep>>(it) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgenticWorkflowBuilderSheet(
    language: AppLanguage,
    initialName: String = "",
    initialRecipe: CraftEditRecipe? = null,
    mood: AgenticMood,
    editingExisting: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String, CraftEditRecipe) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    var workflowName by rememberSaveable(initialName, initialRecipe) { mutableStateOf(initialName) }
    var photo by rememberSaveable(initialRecipe) { mutableStateOf(initialRecipe?.kind != MediaProjectKind.VIDEO) }
    var photoSteps by rememberSaveable(initialRecipe, stateSaver = draftSaver) {
        mutableStateOf(initialRecipe?.takeIf { photo }?.steps.orEmpty().map(::AgenticDraftStep))
    }
    var videoSteps by rememberSaveable(initialRecipe, stateSaver = draftSaver) {
        mutableStateOf(initialRecipe?.takeUnless { photo }?.steps.orEmpty().map(::AgenticDraftStep))
    }
    val kind = if (photo) MediaProjectKind.PHOTO else MediaProjectKind.VIDEO
    val steps = if (photo) photoSteps else videoSteps
    var focus by rememberSaveable(kind, initialRecipe) {
        mutableStateOf(steps.firstOrNull { it.text != null }?.tool?.name)
    }
    val activeIndex = steps.indexOfFirst { it.tool.name == focus }.coerceAtLeast(0)
    fun update(newSteps: List<AgenticDraftStep>, selected: CraftRecipeTool?) {
        if (photo) photoSteps = newSteps else videoSteps = newSteps
        focus = selected?.name
    }

    val recipe = remember(steps) { steps.buildAgenticRecipe() }
    val autoName = steps.take(3).joinToString(" + ") {
        when (it.tool) {
            VIDEO_FILM_LOOK, PHOTO_FORMAT -> it.tool.agenticOptionLabel(it.option.orEmpty(), language)
            else -> it.tool.agenticStepTitle(language)
        }
    }.take(100)
    val name = workflowName.trim().ifBlank { autoName }
    val vector = steps.any { it.tool == PHOTO_VECTORIZE }
    val invalid = steps.firstOrNull { it.error(language) != null }
    val error = when {
        steps.hasVectorConflict() -> tr(
            "Place SVG first. Keep only one optional effect after it. Bevel is unavailable for SVG.",
            "ضع SVG أولًا ثم تأثيرًا واحدًا اختياريًا فقط. البروز غير متاح مع SVG.",
            "请先放置 SVG，之后最多添加一个可选效果。SVG 不支持立体斜面。",
        )
        invalid != null -> "${invalid.tool.agenticStepTitle(language)} · ${invalid.error(language)}"
        recipe == null && steps.isNotEmpty() -> tr("Check the steps and order.", "تحقّق من الخطوات وترتيبها.", "请检查步骤及顺序。")
        else -> null
    }

    HearthSheet(
        title = if (editingExisting) tr("Edit workflow", "تعديل سير العمل", "编辑工作流")
                else tr("Create workflow", "إنشاء سير عمل", "新建工作流"),
        onDismissRequest = onDismiss,
        closeLabel = tr("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full,
        dismissOnDrag = false,
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (error != null) Text(error, style = HearthType.caption, color = HearthColors.warning)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthButton(
                        tr("Cancel", "إلغاء", "取消"), onDismiss,
                        variant = HearthButtonVariant.Quiet, compact = true,
                    )
                    HearthButton(
                        if (editingExisting) tr("Save changes", "حفظ التغييرات", "保存更改")
                        else tr("Save workflow", "حفظ سير العمل", "保存工作流"),
                        onClick = { recipe?.let { onSave(name, it) } },
                        modifier = Modifier.weight(1f).hearthTag("agentic.builder.save"),
                        enabled = recipe != null && error == null && name.isNotBlank(),
                        compact = true,
                    )
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp).hearthTag("agentic.builder.content"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!editingExisting) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthChoiceChip(
                    tr("Photo", "صورة", "照片"), photo, { photo = true },
                    Modifier.weight(1f).hearthTag("agentic.builder.kind.photo"),
                )
                HearthChoiceChip(
                    tr("Video", "فيديو", "视频"), !photo, { photo = false },
                    Modifier.weight(1f).hearthTag("agentic.builder.kind.video"),
                )
            }
            HearthTextField(
                value = workflowName,
                onValueChange = { workflowName = it.cleanInput(100) },
                label = tr("Workflow name", "اسم سير العمل", "工作流名称"),
                supportingText = if (workflowName.isBlank() && autoName.isNotEmpty()) autoName else null,
                modifier = Modifier.fillMaxWidth().hearthTag("agentic.builder.name"),
            )

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr("Steps", "الخطوات", "步骤"),
                    modifier = Modifier.weight(1f), style = HearthType.label, color = HearthColors.textPrimary,
                )
                Text("${steps.size} / ${CraftEditRecipe.MAX_STEPS}", style = HearthType.numeric, color = mood.accent)
            }
            if (steps.isNotEmpty()) FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                steps.forEachIndexed { index, step ->
                    val warn = if (step.error(language) == null) "" else " ⚠"
                    HearthChoiceChip(
                        "${index + 1}. ${step.tool.agenticStepTitle(language)}$warn",
                        selected = index == activeIndex,
                        onClick = { focus = step.tool.name },
                        modifier = Modifier.hearthTag("agentic.builder.step.${step.tool.wireId}"),
                    )
                }
            }
            StepMenu(kind, steps, language) { tool ->
                steps.adding(tool)?.let { update(it, tool) }
            }

            val guidance = when {
                vector -> tr(
                    "Unlimited-SVG creates a smart layer. You can add one layer effect.",
                    "ينشئ Unlimited-SVG طبقة ذكية. يمكنك إضافة تأثير طبقة واحد.",
                    "Unlimited-SVG 将创建智能图层。可添加一个图层效果。",
                )
                steps.any { it.tool == PHOTO_FORMAT } -> tr(
                    "Format crops and resizes last. Remove it to use a separate crop or rotation.",
                    "المقاس يطبّق القص وتغيير الحجم أخيرًا. احذفه للقص أو التدوير بشكل منفصل.",
                    "社媒尺寸在最后裁剪和缩放。请先移除它再单独裁剪或旋转。",
                )
                steps.any { it.tool == PHOTO_CROP || it.tool == PHOTO_ROTATE } -> tr(
                    "Crop comes before rotate or flip. Remove crop and rotation to choose a social format.",
                    "القص يسبق التدوير والقلب. احذف القص والتدوير لاختيار مقاس النشر.",
                    "先裁剪后旋转或翻转。移除裁剪和旋转后可选社媒尺寸。",
                )
                steps.isEmpty() -> tr(
                    "Choose a tool, adjust its settings, then add another step. Save to reuse on projects.",
                    "اختر أداة واضبط إعداداتها ثم أضف خطوة أخرى. احفظها لإعادة استخدامها في المشاريع.",
                    "选择工具，调整参数，然后添加下一步。保存后即可在项目中复用。",
                )
                else -> null
            }
            if (guidance != null) Text(guidance, style = HearthType.caption, color = HearthColors.textSecondary)

            steps.getOrNull(activeIndex)?.let { step ->
                key(step.tool) {
                    val up = steps.moving(activeIndex, activeIndex - 1)
                    val down = steps.moving(activeIndex, activeIndex + 1)
                    Column(
                        Modifier.fillMaxWidth().background(HearthColors.surface1, HearthShapes.field).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                step.tool.agenticStepTitle(language),
                                Modifier.weight(1f), style = HearthType.label, color = HearthColors.textPrimary,
                            )
                            if (steps.size > 1) {
                                HearthIconButton(
                                    HearthIconName.NudgeUp, tr("Move earlier", "تقديم الخطوة", "前移"),
                                    { up?.let { update(it, step.tool) } },
                                    Modifier.hearthTag("agentic.builder.up"), enabled = up != null,
                                )
                                HearthIconButton(
                                    HearthIconName.NudgeDown, tr("Move later", "تأخير الخطوة", "后移"),
                                    { down?.let { update(it, step.tool) } },
                                    Modifier.hearthTag("agentic.builder.down"), enabled = down != null,
                                )
                            }
                            HearthIconButton(
                                HearthIconName.Delete, tr("Remove step", "حذف الخطوة", "移除步骤"),
                                onClick = {
                                    val remaining = steps - step
                                    update(remaining, remaining.getOrNull(activeIndex.coerceAtMost(remaining.lastIndex))?.tool)
                                },
                                modifier = Modifier.hearthTag("agentic.builder.remove"),
                            )
                        }
                        StepSettings(step, steps.availableOptions(step.tool), language) { changed ->
                            update(steps.map { if (it.tool == step.tool) changed else it }, step.tool)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepMenu(
    kind: MediaProjectKind,
    steps: List<AgenticDraftStep>,
    language: AppLanguage,
    onAdd: (CraftRecipeTool) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    var expanded by remember(kind) { mutableStateOf(false) }
    // Settings edits cannot change available tools except for a layer effect on SVG.
    val choices = remember(kind, steps.map { it.tool to it.option }) {
        CraftRecipeTool.entries.filter { it.kind == kind && steps.adding(it) != null }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        HearthButton(
            if (choices.isEmpty()) tr("All available steps added", "تمت إضافة كل الخطوات المتاحة", "已添加所有可用步骤")
            else tr("Add step", "إضافة خطوة", "添加步骤"),
            { expanded = true },
            modifier = Modifier.fillMaxWidth().hearthTag("agentic.builder.add"),
            icon = HearthIconName.Add,
            variant = HearthButtonVariant.Secondary,
            enabled = choices.isNotEmpty(), compact = true,
        )
        DropdownMenu(
            expanded, { expanded = false },
            Modifier.width(maxWidth).heightIn(max = 360.dp),
            containerColor = HearthColors.surface2,
        ) {
            choices.forEach { tool ->
                DropdownMenuItem(
                    text = { Text(tool.agenticStepTitle(language), color = HearthColors.textPrimary) },
                    onClick = { expanded = false; onAdd(tool) },
                    modifier = Modifier.hearthTag("agentic.builder.add.${tool.wireId}"),
                )
            }
        }
    }
}

@Composable
private fun StepSettings(
    step: AgenticDraftStep,
    options: List<String>,
    language: AppLanguage,
    change: (AgenticDraftStep) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val tool = step.tool
    val video = tool.kind == MediaProjectKind.VIDEO
    val film = tool == VIDEO_FILM_LOOK
    step.text?.let {
        HearthTextField(
            value = it,
            onValueChange = { value -> change(step.copy(text = value.cleanInput(160))) },
            label = tr("Text", "النص", "文字"),
            modifier = Modifier.fillMaxWidth().hearthTag(
                if (video) "agentic.builder.video_title" else "agentic.builder.photo_text"
            ),
        )
    }
    if (options.isNotEmpty()) {
        HearthDropdown(
            label = when (tool) {
                PHOTO_TEXT -> tr("Font", "الخط", "字体")
                VIDEO_TITLE -> tr("Position", "الموضع", "位置")
                else -> tr("Option", "الخيار", "选项")
            },
            options = options.map { HearthDropdownOption(it, tool.agenticOptionLabel(it, language)) },
            selectedId = step.option,
            onSelect = { change(step.copy(option = it)) },
            modifier = Modifier.hearthTag(if (film) "agentic.builder.film_look" else "agentic.builder.option"),
        )
    }
    val bounds = tool.amountRange
    val amount = step.amount
    if (bounds != null && amount != null) {
        val increment = when (tool) {
            PHOTO_EXPOSURE -> 0.05f
            PHOTO_BLUR, PHOTO_BLUR_BG, PHOTO_DENOISE, PHOTO_GRAIN -> 0.1f
            VIDEO_VOLUME -> 0.5f
            else -> 1f
        }
        HearthRulerSlider(
            value = amount.toFloat(),
            onValueChange = { change(step.copy(amount = (it * 100).roundToInt() / 100.0)) },
            label = tr("Amount", "المقدار", "数值"),
            valueText = tool.agenticAmountLabel(amount),
            modifier = Modifier.hearthTag(if (film) "agentic.builder.film_strength" else "agentic.builder.amount"),
            range = bounds.start.toFloat()..bounds.endInclusive.toFloat(),
            step = increment,
        )
    }
    if (video) {
        if (tool == VIDEO_VOLUME || tool == VIDEO_MUTE) Text(
            tr("Requires linked audio.", "يتطلب صوتًا مرتبطًا.", "需要关联音频。"),
            style = HearthType.caption, color = HearthColors.textSecondary,
        )
        Text(
            tr(
                "Seconds from the clip start. Leave the end blank for the rest of the clip.",
                "الثواني من بداية المقطع. اترك النهاية فارغة حتى نهاية المقطع.",
                "从片段开头开始计秒。结束时间留空表示直到片尾。",
            ),
            style = HearthType.caption, color = HearthColors.textSecondary,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            HearthTextField(
                step.from, { if (it.length <= 24) change(step.copy(from = it)) },
                tr("Start", "البداية", "开始"), Modifier.weight(1f).hearthTag("agentic.builder.from"),
                numeric = true, keyboardOptions = keyboard,
            )
            HearthTextField(
                step.to, { if (it.length <= 24) change(step.copy(to = it)) },
                tr("End", "النهاية", "结束"), Modifier.weight(1f).hearthTag("agentic.builder.to"),
                numeric = true, keyboardOptions = keyboard,
            )
        }
    }
}

private fun String.cleanInput(limit: Int) =
    filterNot { it.isISOControl() }.take(limit).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
