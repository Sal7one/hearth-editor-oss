package com.sal7one.heartheditor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.feature.craft.CraftVideoGradeContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Stable across recomposition, invalidated by changing the clip, project, playhead or session. */
internal data class FilmLookTarget(
    val project: String, val session: String, val sequence: String,
    val clip: CraftVideoGradeContext, val time: Long, val chat: Boolean,
)

internal fun filmLookRequest(
    target: FilmLookTarget, instruction: String, requestId: String, useFrame: Boolean,
): DecisionRequest {
    val text = instruction.trim()
    require(text.length <= 160 && (text.isNotEmpty() || useFrame))
    return DecisionRequest(
        requestId = requestId, projectId = target.project, baseRevision = target.clip.revision,
        instruction = text.ifEmpty { "Choose the most suitable film look for this frame's lighting and colors." },
        context = buildJsonObject {
            put("editor", "FilmCraft")
            put("target", "selected video clip")
        },
        candidates = CraftFilmLook.entries.map {
            DecisionCandidate(it.wireId, "${it.label}. ${it.description}")
        } + DecisionCandidate("keep_current", "Keep the current colors, no film look or no matching style"),
    ).validate()
}

internal data class FilmRanking(val pick: CraftFilmLook?, val ordered: List<CraftFilmLook>)

internal fun filmRanking(answer: DecisionResult): FilmRanking {
    val looks = CraftFilmLook.entries.associateBy { it.wireId }
    val pick = looks[answer.selectedCandidateId]
    val ranked = answer.ranked.sortedByDescending { it.score }.mapNotNull { looks[it.candidateId] }
    return FilmRanking(pick, (listOfNotNull(pick) + ranked + CraftFilmLook.entries).distinct())
}

internal fun CraftFilmLook.localizedLabel(language: AppLanguage) = preset.label(language)

@Composable
internal fun FilmLookBrowser(
    craft: CraftViewModel,
    target: FilmLookTarget,
    language: AppLanguage,
    close: () -> Unit,
    setup: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val installation by AiModelDownloads.state.collectAsState()
    val available = CraftAssistantBackend.entries.filter {
        installation.status(it) != CraftAssistantModelStatus.MISSING && craft.canRankLooks(it)
    }
    var backend by remember(available, installation.preferred) {
        mutableStateOf(installation.preferred?.takeIf { it in available } ?: available.firstOrNull())
    }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val previews = remember(target) { mutableStateMapOf<CraftFilmLook, ImageBitmap?>() }
    var instruction by remember(target) { mutableStateOf("") }
    var frame by remember(target) { mutableStateOf(true) }
    var ranking by remember(target, backend) { mutableStateOf<FilmRanking?>(null) }
    var failed by remember(target, backend) { mutableStateOf(false) }
    var pending by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        for (look in CraftFilmLook.entries) {
            previews[look] = try {
                craft.filmThumbnail(target, look)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    HearthSheet(
        tr("Film presets", "قوالب الفيلم", "胶片预设"), close, tr("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            val model = backend
            if (model != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (choice in available) HearthChoiceChip(choice.label, model == choice, { backend = choice }, enabled = !pending)
                    HearthChoiceChip(tr("Use frame", "استخدام الإطار", "使用画面"), frame, {
                        frame = !frame
                        ranking = null
                        failed = false
                    }, enabled = !pending)
                }
                HearthTextField(instruction, {
                    if (it.length <= 160) { instruction = it; ranking = null; failed = false }
                }, tr("Describe the look", "صِف المظهر المطلوب", "描述想要的风格"),
                    Modifier.fillMaxWidth().hearthTag("film.rank.prompt"), enabled = !pending)
                HearthButton(
                    if (pending) tr("Ranking…", "جارٍ الترتيب…", "排序中…")
                    else tr("Rank looks on device", "رتّب المظاهر على الجهاز", "在设备上推荐风格"),
                    {
                        focus.clearFocus()
                        pending = true
                        failed = false
                        ranking = null
                        scope.launch {
                            try {
                                ranking = craft.rankFilmLooks(target, instruction, model, frame)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                pending = false
                            }
                        }
                    }, Modifier.fillMaxWidth().hearthTag("film.rank.start"), icon = HearthIconName.Sparkles,
                    enabled = !pending && (frame || instruction.isNotBlank()), compact = true,
                )
                if (failed) Text(tr("Ranking failed. Check the model in Settings or pick a preview.",
                    "تعذّر الترتيب. تحقق من النموذج في الإعدادات أو اختر معاينة.", "排序失败。请在设置中检查模型，或手动选择预览。"),
                    style = HearthType.caption, color = HearthColors.warning)
                if (ranking != null && ranking?.pick == null)
                    Text(tr("No clear match. You can still preview any look.", "لا توجد مطابقة واضحة. يمكنك معاينة أي مظهر.", "没有明确的匹配。仍可预览任一风格。"),
                        style = HearthType.caption, color = HearthColors.textSecondary)
            } else {
                HearthButton(tr("Set up local recommendations", "إعداد الاقتراحات المحلية", "设置本地推荐"),
                    setup, variant = HearthButtonVariant.Secondary, icon = HearthIconName.Sparkles, compact = true)
            }
            Text("${target.clip.track} · ${videoAssistantFrameTime(target.time)} · " +
                tr("Tap a look to preview", "اضغط لمعاينة المظهر", "点按风格预览"),
                style = HearthType.caption, color = HearthColors.textSecondary)
            for (row in (ranking?.ordered ?: CraftFilmLook.entries).chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (look in row) {
                        val name = look.localizedLabel(language)
                        val bitmap = previews[look]
                        val pick = ranking?.pick == look
                        Column(Modifier.weight(1f).clip(HearthShapes.field).background(HearthColors.surface2)
                            .then(if (pick) Modifier.border(2.dp, HearthColors.ember, HearthShapes.field) else Modifier)
                            .hearthTag("film.look.${look.wireId}")
                            .clickable(role = Role.Button, enabled = bitmap != null && !pending) {
                                close()
                                craft.chooseFilmLook(target, look)
                            }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(HearthColors.background),
                                contentAlignment = Alignment.Center) {
                                if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                else Text(if (look in previews) tr("Unavailable", "غير متاح", "不可用") else "…",
                                    style = HearthType.caption, color = HearthColors.textSecondary)
                            }
                            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (pick) HearthIcon(HearthIconName.Sparkles, tr("Model pick", "اختيار النموذج", "模型推荐"),
                                    Modifier.size(16.dp), HearthColors.ember)
                                Text(name, style = HearthType.label, color = if (pick) HearthColors.ember else HearthColors.textPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}
