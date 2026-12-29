package com.sal7one.heartheditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.CraftVideoAgentSpan
import dev.hearth.core.automation.CraftFilmLook
import dev.hearth.core.automation.CraftFilmLookChoice
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.feature.craft.CraftPhotoBlackWhiteChoices
import dev.hearth.feature.craft.CraftPhotoReviewCrop
import dev.hearth.feature.craft.CraftTimelineReviewRange
import dev.hearth.feature.craft.PhotoCropAspect
import dev.hearth.feature.craft.PhotoCropFrame

/** Native review controls rendered as a message in the project conversation. */
@Composable
internal fun CraftAssistantReviewCard(
    state: CraftAssistantUiState,
    cloudWorking: Boolean,
    onSelect: (String) -> Unit,
    onTarget: (String) -> Unit,
    onToggleStep: (Int, Boolean) -> Unit,
    onPhotoCropAspect: (PhotoCropAspect) -> Unit,
    onPhotoCropFrame: (PhotoCropFrame) -> Unit,
    onFilmLook: (Int, CraftFilmLookChoice, CraftFilmLookChoice) -> Unit,
    onTimelineRange: (Int, Long, Long) -> Unit,
    onPreview: () -> Unit,
    onApply: () -> Unit,
    onDiscard: () -> Unit,
    audioReview: @Composable () -> Unit,
    applyLabel: String? = null,
) {
    fun t(en: String, ar: String, zh: String) = aiText(state.language, en, ar, zh)
    val idle = state.operation == CraftAssistantOperation.IDLE && !cloudWorking
    val selected = state.candidates.firstOrNull { it.id == state.selectedId }
    val ready =
        selected != null &&
            state.previewCandidateId == selected.id &&
            state.before != null &&
            state.after != null &&
            state.contextCurrent &&
            state.steps.any { it.enabled }
    Column(
        Modifier.fillMaxWidth().hearthTag("workshop.native.review"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.planNotes.forEachIndexed { index, note ->
            Text(
                note,
                Modifier.hearthTag("craft.assistant.note.$index"),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
        }
        if (selected != null && state.steps.isNotEmpty()) {
            AssistantReview(
                state,
                selected,
                idle,
                onToggleStep,
                onPhotoCropAspect,
                onPhotoCropFrame,
                onFilmLook,
                onTimelineRange,
                onPreview,
            )
            if (!state.photo && ready && idle) audioReview()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthButton(
                    t("Discard", "تجاهل", "舍弃"),
                    onDiscard,
                    Modifier.weight(1f),
                    variant = HearthButtonVariant.Quiet,
                    enabled = idle,
                )
                HearthButton(
                    applyLabel ?: t("Apply enabled steps", "طبّق الخطوات المفعّلة", "应用已启用步骤"),
                    onApply,
                    Modifier.weight(1.4f).hearthTag("craft.assistant.apply"),
                    enabled = idle && ready,
                )
            }
        }
        if (
            !state.photo && state.launch == null &&
                state.backend == CraftAssistantBackend.EMBEDDING_GEMMA &&
                state.videoTarget == null
        )
            AssistantVideoTarget(state, idle, onTarget)
        if (state.abstained && state.candidates.isNotEmpty())
            AssistantOptions(state, idle, onSelect)
        if (state.staleDraft.isNotEmpty()) {
            Text(
                t(
                    "Saved review needs a fresh preview.",
                    "تحتاج المراجعة المحفوظة إلى معاينة جديدة.",
                    "已保存的审核需要重新预览。",
                ),
                style = HearthType.label,
                color = HearthColors.warning,
            )
            AssistantSavedSteps(state.staleDraft, state.language)
            HearthButton(
                t("Discard saved review", "تجاهل المراجعة المحفوظة", "舍弃已保存的审核"),
                onDiscard,
                variant = HearthButtonVariant.Quiet,
                enabled = idle,
                compact = true,
            )
        }
        if (state.lastApplied.isNotEmpty() && selected == null) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            HearthButton(
                t("Last applied review", "آخر مراجعة مطبّقة", "上次应用的审核"),
                { expanded = !expanded },
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
            if (expanded) AssistantSavedSteps(state.lastApplied, state.language)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantVideoTarget(
    state: CraftAssistantUiState,
    idle: Boolean,
    onTarget: (String) -> Unit,
) {
    fun t(en: String, ar: String, zh: String) = aiText(state.language, en, ar, zh)
    if (state.videoTargets.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            t("Target clip", "المقطع المستهدف", "目标片段"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.videoTargets.forEach { clip ->
                HearthChoiceChip(
                    clip.description,
                    state.videoTarget == clip.id,
                    { onTarget(clip.id) },
                    enabled = idle,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantOptions(
    state: CraftAssistantUiState,
    idle: Boolean,
    onSelect: (String) -> Unit,
) {
    fun t(en: String, ar: String, zh: String) = aiText(state.language, en, ar, zh)
    // After an abstention the list opens by itself, closest matches first.
    var expanded by
        rememberSaveable(state.photo, state.videoTarget, state.abstained) {
            mutableStateOf(state.abstained)
        }
    HearthButton(
        if (expanded) t("Hide other edits", "أخفِ التعديلات الأخرى", "隐藏其他编辑")
        else
            t(
                "Choose an edit · ${state.candidates.size}",
                "اختر تعديلاً · ${state.candidates.size}",
                "选择编辑 · ${state.candidates.size}",
            ),
        { expanded = !expanded },
        variant = HearthButtonVariant.Quiet,
    )
    if (expanded)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.candidates.forEach { option ->
                HearthChoiceChip(
                    craftAssistantCandidateLabel(option, state.language),
                    state.selectedId == option.id,
                    { onSelect(option.id) },
                    enabled = idle && state.contextCurrent,
                )
            }
        }
}

@Composable
private fun AssistantReview(
    state: CraftAssistantUiState,
    selected: CraftAssistantOption,
    idle: Boolean,
    onToggle: (Int, Boolean) -> Unit,
    onPhotoCropAspect: (PhotoCropAspect) -> Unit,
    onPhotoCropFrame: (PhotoCropFrame) -> Unit,
    onFilmLook: (Int, CraftFilmLookChoice, CraftFilmLookChoice) -> Unit,
    onTimelineRange: (index: Int, fromTicks: Long, toExclusiveTicks: Long) -> Unit,
    onPreview: () -> Unit,
) {
    fun t(en: String, ar: String, zh: String) = aiText(state.language, en, ar, zh)
    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface3, HearthShapes.field)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            craftAssistantCandidateLabel(selected, state.language),
            style = HearthType.title,
            color = HearthColors.textPrimary,
        )
        if (state.suggestedId == selected.id)
            Text(
                t("Model suggestion", "اقتراح النموذج", "模型建议"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        if (state.photo) {
            AssistantFrames(state, 220)
        } else {
            state.timelineReview?.takeIf { it.proposed != listOf(it.before) }?.let { impact ->
                AssistantTimelineSpans(impact.before, impact.proposed)
                Text(
                    videoAssistantTimelineReview(impact),
                    style = HearthType.numeric,
                    color = HearthColors.textPrimary,
                )
            }
            if (state.launch == null) AssistantFrames(state, 132)
            else {
                var before by remember(state.launch) { mutableStateOf(false) }
                val image = if (before) state.before else state.after
                if (image != null) {
                    Box(Modifier.fillMaxWidth().height(if (image.height > image.width) 328.dp else 208.dp)) {
                        AssistantImage(if (before) t("Before", "قبل", "之前") else t("Preview", "معاينة", "预览"),
                            image, Modifier.fillMaxWidth())
                    }
                    HearthChoiceChip(t("Compare original", "مقارنة مع الأصل", "对比原始画面"),
                        before, { before = !before }, enabled = idle)
                }
            }
            val frame = state.timelinePreviewTick?.let(::videoAssistantFrameTime)
            Text(
                if (CraftFilmLook.candidate(selected.id) != null) t("Full clip · picture only", "المقطع بالكامل · الصورة فقط", "整段剪辑 · 仅画面")
                else if (frame != null) t("Frame at $frame", "الإطار عند $frame", "$frame 的画面")
                else
                    t(
                        "Review clip timing and one frame.",
                        "راجع توقيت المقطع وإطاراً واحداً.",
                        "审核片段时间与一帧图像。",
                    ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        val photo = state.photoReview
        val editable = idle && state.contextCurrent
        var expandedRange by rememberSaveable(selected.id) { mutableStateOf<Int?>(null) }
        state.steps.forEach { step ->
            val tag = Modifier.fillMaxWidth().hearthTag("craft.assistant.step.${step.index}")
            if (photo?.monochromeStep == step.index) {
                Column(tag, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${step.index + 1}. ${step.label}",
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                    CraftPhotoBlackWhiteChoices(
                        state.language,
                        step.enabled,
                        editable,
                        { onToggle(step.index, it) },
                    )
                }
            } else {
                HearthToggle(
                    "${step.index + 1}. ${step.label}",
                    step.enabled,
                    { onToggle(step.index, it) },
                    tag,
                    enabled = editable,
                )
                if (photo != null && photo.canCrop && photo.cropStep == step.index) {
                    AssistantPhotoCrop(
                        state,
                        photo,
                        editable && step.enabled,
                        onPhotoCropAspect,
                        onPhotoCropFrame,
                    )
                }
                step.film?.let { film ->
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (look in CraftFilmLook.entries) {
                            HearthChoiceChip(look.localizedLabel(state.language), film.look == look,
                                { onFilmLook(step.index, film, film.copy(look = look)) },
                                Modifier.hearthTag("film.review.${look.wireId}"), enabled = editable && step.enabled)
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (strength in listOf(25, 50, 75, 100, 125, 150, 175, 200)) {
                            HearthChoiceChip("$strength%", film.strength == strength,
                                { onFilmLook(step.index, film, film.copy(strength = strength)) },
                                Modifier.hearthTag("film.review.strength.$strength"), enabled = editable && step.enabled)
                        }
                    }
                }
                state.timelineRanges[step.index]?.let { range ->
                    val expanded = state.timelineRanges.size == 1 || expandedRange == step.index
                    if (state.timelineRanges.size > 1)
                        HearthButton(
                            if (expanded) t("Hide range", "أخفِ النطاق", "隐藏范围")
                            else t("Adjust range", "اضبط النطاق", "调整范围"),
                            { expandedRange = if (expanded) null else step.index },
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                        )
                    if (expanded)
                        CraftTimelineReviewRange(
                            clipLabel = range.clipLabel,
                            clipStartTicks = range.clipStartTicks,
                            clipEndExclusiveTicks = range.clipEndExclusiveTicks,
                            ticksPerFrame = range.ticksPerFrame,
                            fromTicks = range.fromTicks,
                            toExclusiveTicks = range.toExclusiveTicks,
                            language = state.language,
                            enabled = editable && step.enabled,
                            onRange = { from, to -> onTimelineRange(step.index, from, to) },
                            modifier =
                                Modifier.hearthTag("craft.assistant.timeline.step.${step.index}"),
                            gestureKey = range.clipId to range.revision,
                            minimumFrames = range.minimumFrames.toLong(),
                        )
                }
            }
        }
        photo
            ?.takeIf { it.canCrop && it.cropStep == null && state.contextCurrent }
            ?.let { review ->
                var showCrop by rememberSaveable(selected.id) { mutableStateOf(false) }
                if (showCrop)
                    AssistantPhotoCrop(state, review, editable, onPhotoCropAspect, onPhotoCropFrame)
                else
                    HearthButton(
                        t("Add crop", "إضافة قص", "添加裁剪"),
                        { showCrop = true },
                        Modifier.hearthTag("craft.assistant.add_crop"),
                        variant = HearthButtonVariant.Quiet,
                        enabled = editable,
                        compact = true,
                    )
            }
        if (
            idle &&
                state.contextCurrent &&
                state.previewCandidateId == null &&
                state.steps.any { it.enabled }
        ) {
            HearthButton(
                t("Retry preview", "أعد المعاينة", "重试预览"),
                onPreview,
                variant = HearthButtonVariant.Secondary,
            )
        }
    }
}

@Composable
private fun AssistantPhotoCrop(
    state: CraftAssistantUiState,
    review: CraftAssistantPhotoReview,
    enabled: Boolean,
    onAspect: (PhotoCropAspect) -> Unit,
    onFrame: (PhotoCropFrame) -> Unit,
) {
    CraftPhotoReviewCrop(
        image = state.before,
        width = review.width,
        height = review.height,
        aspect = review.aspect,
        frame = review.frame,
        language = state.language,
        enabled = enabled,
        onAspect = onAspect,
        onFrame = onFrame,
        gestureKey = state.selectedId,
    )
}

@Composable
private fun AssistantSavedSteps(steps: List<CraftAssistantStep>, language: AppLanguage) {
    steps.forEach { step ->
        val status =
            if (step.enabled) aiText(language, "Enabled", "مفعّلة", "已启用")
            else aiText(language, "Disabled", "معطّلة", "已禁用")
        Text(
            "${step.index + 1}. ${step.label} · $status",
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}

@Composable
private fun AssistantFrames(state: CraftAssistantUiState, height: Int) {
    val before = state.before ?: return
    Row(
        Modifier.fillMaxWidth().height(height.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AssistantImage(aiText(state.language, "Before", "قبل", "之前"), before, Modifier.weight(1f))
        val after = state.after
        if (after != null) {
            val label =
                if (state.previewCandidateId != null)
                    aiText(state.language, "Preview", "معاينة", "预览")
                else aiText(state.language, "Previous preview", "المعاينة السابقة", "上次预览")
            AssistantImage(label, after, Modifier.weight(1f))
        } else if (state.photo) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AssistantImage(label: String, bitmap: ImageBitmap, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = HearthType.caption, color = HearthColors.textSecondary)
        Image(
            bitmap,
            label,
            Modifier.fillMaxWidth()
                .weight(1f)
                .background(HearthColors.surface2, HearthShapes.field),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun AssistantTimelineSpans(before: CraftVideoAgentSpan, after: List<CraftVideoAgentSpan>) {
    val widest = (after + before).maxOf { it.start + it.duration } - before.start
    val committedColor = HearthColors.surface4
    val previewColor = HearthColors.ember
    Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        val height = size.height / 3f
        fun draw(span: CraftVideoAgentSpan, y: Float, color: androidx.compose.ui.graphics.Color) {
            val left = ((span.start - before.start).toDouble() / widest).toFloat() * size.width
            val width = (span.duration.toDouble() / widest).toFloat() * size.width
            drawRect(color, Offset(left, y), Size((width - 2.dp.toPx()).coerceAtLeast(1f), height))
        }
        draw(before, 0f, committedColor)
        after.forEach { draw(it, height * 2, previewColor) }
    }
}

private fun craftAssistantCandidateLabel(
    option: CraftAssistantOption,
    language: AppLanguage,
): String {
    fun pick(en: String, ar: String, zh: String) =
        when (language) {
            AppLanguage.EN -> en
            AppLanguage.AR -> ar
            AppLanguage.ZH -> zh
        }
    CraftFilmLook.candidate(option.id)?.let { return it.localizedLabel(language) }
    if (option.id == "photo.mono") return pick("Black and white", "أبيض وأسود", "黑白")
    when (option.id) {
        "photo.adjust.brighter" -> return pick("Brightness +15", "السطوع +15", "亮度 +15")
        "photo.adjust.darker" -> return pick("Brightness −15", "السطوع −15", "亮度 −15")
        "photo.adjust.more_contrast" -> return pick("Contrast +15", "التباين +15", "对比度 +15")
        "photo.adjust.less_contrast" -> return pick("Contrast −15", "التباين −15", "对比度 −15")
    }
    // Rotation descriptions include the resulting dimensions; preserve them in every locale.
    if (option.id.startsWith("photo.rotate.") || option.id.startsWith("photo.mono.rotate."))
        return option.description
    when (option.id) {
        "video.split.playhead" ->
            return pick("Split at playhead", "تقسيم عند مؤشر التشغيل", "在播放头处分割")
        "video.trim.start.one_frame" ->
            return pick("Trim one frame from start", "قص إطار من البداية", "从开头裁剪一帧")
        "video.trim.end.one_frame" ->
            return pick("Trim one frame from end", "قص إطار من النهاية", "从结尾裁剪一帧")
        "video.speed.half" -> return pick("Play at 0.5× speed", "تشغيل بنصف السرعة", "以 0.5× 速度播放")
        "video.speed.double" -> return pick("Play at 2× speed", "تشغيل بضعف السرعة", "以 2× 速度播放")
        "video.effect.black_white" ->
            return pick("Black and white video clip", "مقطع فيديو بالأبيض والأسود", "黑白视频片段")
        "video.effect.invert" ->
            return pick("Invert video clip colors", "عكس ألوان مقطع الفيديو", "反转视频片段颜色")
        "video.effect_split.black_white" ->
            return pick(
                "Black and white, then split · effect on both clips",
                "أبيض وأسود ثم تقسيم · المؤثر على المقطعين",
                "黑白后分割 · 效果应用于两个片段",
            )
        "video.effect_split.invert" ->
            return pick(
                "Invert colors, then split · effect on both clips",
                "عكس الألوان ثم تقسيم · المؤثر على المقطعين",
                "反转颜色后分割 · 效果应用于两个片段",
            )
    }
    val combined = option.id.startsWith("photo.mono.half.")
    if (!combined && !option.id.startsWith("photo.half.")) return option.description
    val side =
        when (option.id.substringAfterLast('.')) {
            "left" -> pick("left", "الأيسر", "左半部分")
            "right" -> pick("right", "الأيمن", "右半部分")
            "top" -> pick("top", "العلوي", "上半部分")
            "bottom" -> pick("bottom", "السفلي", "下半部分")
            else -> return option.description
        }
    return if (combined)
        pick(
            "Black and white · keep $side half",
            "أبيض وأسود · الاحتفاظ بالنصف $side",
            "黑白 · 保留$side",
        )
    else pick("Crop · keep $side half", "قص · الاحتفاظ بالنصف $side", "裁剪 · 保留$side")
}
