package com.sal7one.heartheditor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.craft.videoClipLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class VideoEditMenu(
    val project: String, val session: String, val palette: CraftVideoPalette, val tick: Long,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoEditSheet(
    craft: CraftViewModel, project: CraftWorkspaceState, assistant: CraftAssistantUiState,
    language: AppLanguage, close: () -> Unit, setup: () -> Unit,
    initialGroup: VideoEditGroup? = null,
) {
    fun t(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    fun name(group: VideoEditGroup) = when (group) {
        VideoEditGroup.MOTION -> t("Motion", "الحركة", "运动")
        VideoEditGroup.TRANSITIONS -> t("Transitions", "الانتقالات", "转场")
        VideoEditGroup.DIRECTIONAL -> t("Directional cuts", "انتقالات موجّهة", "方向转场")
        VideoEditGroup.FADES -> t("Fades", "التلاشي", "淡入淡出")
        VideoEditGroup.SPEED -> t("Speed", "السرعة", "速度")
        VideoEditGroup.TRIM -> t("Trim", "تشذيب", "修剪")
        VideoEditGroup.TIMELINE -> t("Timeline", "المخطط الزمني", "时间线")
        VideoEditGroup.TITLES -> t("Titles", "العناوين", "标题")
        VideoEditGroup.AUDIO -> t("Audio", "الصوت", "音频")
        VideoEditGroup.EFFECTS -> t("Effects", "المؤثرات", "特效")
        VideoEditGroup.STACKS -> t("Effect stacks", "حزم التأثيرات", "特效组合")
        VideoEditGroup.FILTERS -> t("Filters", "المرشحات", "滤镜")
        VideoEditGroup.COLOR -> t("Color", "اللون", "颜色")
    }
    val targets = project.clips.filter { (it.track.startsWith("V") || it.track.startsWith("A")) &&
        it.enabled == true && it.trackLocked == false && it.trackEnabled == true }
    val selected = targets.singleOrNull { it.selected && it.track.startsWith("V") }
        ?: targets.singleOrNull { it.selected }
    val idle = assistant.operation == CraftAssistantOperation.IDLE
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var source by remember(selected?.id, project.revision, idle) { mutableStateOf<VideoEditMenu?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf(initialGroup ?: VideoEditGroup.MOTION) }
    var prompt by remember(group) { mutableStateOf("") }
    var words by remember { mutableStateOf("") }
    var useFrame by remember(group) { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    val installation by AiModelDownloads.state.collectAsState()
    val available = CraftAssistantBackend.entries.filter {
        installation.status(it) != CraftAssistantModelStatus.MISSING && craft.canRankLooks(it)
    }
    var model by remember(available, installation.preferred) {
        mutableStateOf(installation.preferred?.takeIf { it in available } ?: available.firstOrNull())
    }
    var result by remember(group, model, prompt, useFrame, source) { mutableStateOf<DecisionResult?>(null) }
    LaunchedEffect(craft, selected?.id, project.revision, idle) {
        if (!idle) return@LaunchedEffect
        error = null
        try {
            val menu = craft.videoEditMenu()
            source = menu
            if (initialGroup == null && menu.palette.options(group).isEmpty())
                group = VideoEditGroup.entries.firstOrNull { menu.palette.options(it).isNotEmpty() } ?: group
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = t("Select an unlocked picture clip in Cut, then try again.", "اختر مقطع فيديو غير مقفل ثم أعد المحاولة.", "请在剪辑中选择未锁定的视频片段。")
        }
    }
    HearthSheet(t("Edit tools", "أدوات التحرير", "编辑工具"), close, t("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (targets.size > 1) HearthDropdown(
                label = t("Target clip", "المقطع المستهدف", "目标片段"),
                options = targets.map {
                    HearthDropdownOption(it.id, "${it.track} · ${project.videoClipLabel(it)} · ${videoAssistantFrameTime(it.start)}")
                },
                selectedId = selected?.id,
                onSelect = { if (it != selected?.id) craft.selectVideoEditTarget(it) },
                modifier = Modifier.hearthTag("film.tools.target"),
                enabled = !pending && idle,
            )
            val menu = source
            if (menu == null) {
                Text(error ?: t("Reading timeline…", "جارٍ قراءة الخط الزمني…", "正在读取时间线…"),
                    style = HearthType.body, color = HearthColors.textPrimary)
                return@Column
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (section in VideoEditGroup.entries) {
                    HearthChoiceChip(name(section), section == group, { group = section; error = null },
                        Modifier.hearthTag("film.tools.${section.name.lowercase()}"), enabled = !pending)
                }
            }
            val options = menu.palette.options(group)
            if (options.isEmpty()) {
                val reason = when (group) {
                    VideoEditGroup.SPEED -> t("Select a 1× movie without transitions. For ramps, choose a final unlinked clip of at least 40 frames without animation.",
                        "اختر فيديو بسرعته الأصلية بلا انتقالات. للتدرج، اختر مقطعًا أخيرًا غير مرتبط من 40 إطارًا على الأقل بلا حركة مضافة.",
                        "选择无转场的原速视频。分段变速需要至少 40 帧、无关联且没有动画的末尾片段。")
                    VideoEditGroup.TRANSITIONS, VideoEditGroup.DIRECTIONAL -> t("Select a cut between adjacent clips without a transition.", "اختر قطعًا بين مقطعين متجاورين بلا انتقال.", "选择两个相邻片段间未设置转场的剪辑点。")
                    VideoEditGroup.FADES -> t("Choose a clip with an exposed start or end.", "اختر مقطعًا ذا بداية أو نهاية مكشوفة.", "请选择开头或结尾可用的片段。")
                    VideoEditGroup.AUDIO -> t("Select a clip with editable audio.", "اختر مقطعاً له صوت قابل للتحرير.", "请选择带可编辑音频的片段。")
                    VideoEditGroup.MOTION -> t("Select a movie without existing motion keys or transitions.", "اختر فيديو بلا حركة سابقة أو انتقالات.", "选择没有运动关键帧或转场的视频。")
                    VideoEditGroup.TIMELINE -> t("Select a 1× movie without transitions and place the playhead inside it.",
                        "اختر فيديو بسرعته الأصلية بلا انتقالات وضع مؤشر التشغيل داخله.",
                        "选择无转场的原速视频，将播放头移到片段内。")
                    VideoEditGroup.TRIM -> t("Select one 1× movie on a track without transitions. Linked audio must be in sync.",
                        "اختر فيديو واحدًا بسرعته الأصلية على مسار بلا انتقالات. يجب أن يتزامن الصوت المرتبط معه.",
                        "请选择无转场轨道上的一段原速视频，关联音频须同步。")
                    else -> t("Select a compatible, unlocked clip in Cut.", "اختر مقطعًا متوافقًا وغير مقفل.", "选择兼容且未锁定的片段。")
                }
                Text(reason, style = HearthType.body, color = HearthColors.textSecondary)
                return@Column
            }
            if (group == VideoEditGroup.SPEED) {
                val note = if (options.any { it.id.startsWith("speed_ramp.") })
                    t("Each stepped ramp splits this clip into five sections. Rounding can change its length by a frame.",
                        "يقسم التدرج المقطع إلى خمسة أجزاء. قد تتغير مدته بمقدار إطار عند التقريب.",
                        "分段变速会将片段切成五段，取整可能使总时长相差一帧。")
                else t("Ramps need an unlinked movie of at least 40 frames without animation, transitions or later edits on any track.",
                    "يتطلب التدرج فيديو غير مرتبط من 40 إطارًا على الأقل بلا حركة مضافة أو انتقالات أو تعديلات لاحقة على أي مسار.",
                    "分段变速需要至少 40 帧的无关联视频，且无动画、无转场，所有轨道后方均无其他编辑。")
                Text(note, style = HearthType.caption, color = HearthColors.textSecondary)
            }
            if (group == VideoEditGroup.TIMELINE) {
                Text(t("Split adds a cut. Slip changes the source frames in place. Move shifts the clip into free space.",
                    "يقسم القص المقطع. يغيّر الانزلاق إطارات المصدر دون تحريك المقطع. ينقل التحريك المقطع إلى مساحة فارغة.",
                    "分割会添加剪切点。滑移只改变源画面。移动会将片段移至空闲区域。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
            if (group == VideoEditGroup.TRIM) {
                Text(t("Compare the old and new edge frames. Other clips stay in place, so trimming can leave a gap.",
                    "قارن الإطارين قبل التشذيب وبعده. تبقى المقاطع الأخرى في مكانها، لذا قد تظهر فجوة.",
                    "对比修剪前后的边缘帧。其他片段位置不变，因此可能留下空隙。"),
                    style = HearthType.caption, color = HearthColors.textSecondary)
            }
            if (group == VideoEditGroup.TITLES) HearthTextField(words, {
                if (it.length <= 100 && it.none { c -> c.isISOControl() }) words = it
            }, t("Title text", "نص العنوان", "标题文字"), Modifier.fillMaxWidth().hearthTag("film.tools.title"), enabled = !pending)
            val backend = model
            if (backend != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (choice in available) HearthChoiceChip(choice.label, choice == backend,
                        { model = choice; error = null }, enabled = !pending)
                    if (group != VideoEditGroup.AUDIO) HearthChoiceChip(t("Use frame", "استخدام الإطار", "使用画面"),
                        useFrame, { useFrame = !useFrame }, enabled = !pending)
                }
                HearthTextField(prompt, { if (it.length <= 160) { prompt = it; error = null } },
                    t("Describe the edit", "صِف التعديل", "描述编辑"), Modifier.fillMaxWidth().hearthTag("film.tools.request"), enabled = !pending)
                HearthButton(if (pending) t("Ranking…", "جارٍ الترتيب…", "排序中…")
                    else t("Rank on device", "رتّب على الجهاز", "在设备上推荐"), {
                        focus.clearFocus()
                        result = null
                        error = null
                        pending = true
                        scope.launch {
                            try {
                                result = craft.rankVideoEdits(menu, group, prompt, backend, useFrame)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = t("Couldn’t rank these edits. Choose a preview below.", "تعذر الترتيب. اختر معاينة أدناه.", "无法排序。请选择下方预览。")
                            } finally {
                                pending = false
                            }
                        }
                    }, Modifier.fillMaxWidth().hearthTag("film.tools.rank"), icon = HearthIconName.Sparkles,
                    enabled = !pending && (prompt.isNotBlank() || useFrame), compact = true)
            } else HearthButton(t("Set up local models", "إعداد النماذج المحلية", "设置本地模型"), setup,
                variant = HearthButtonVariant.Secondary, compact = true)
            error?.let { Text(it, style = HearthType.caption, color = HearthColors.warning) }
            val scores = result?.ranked?.associate { it.candidateId to it.score }.orEmpty()
            val pick = result?.selectedCandidateId
            val noPick = result != null && options.none { it.id == pick }
            Text(if (noPick) t("No clear match. Choose an edit to preview.", "لا تطابق واضح. اختر تعديلاً للمعاينة.", "没有明确匹配。选择编辑进行预览。")
                else t("Tap an edit to preview", "اضغط لمعاينة التعديل", "点按编辑预览") + " · ${options.size}",
                style = HearthType.caption, color = HearthColors.textSecondary)
            val ranked = options.sortedWith(compareByDescending<VideoEditOption> { it.id == pick }
                .thenByDescending { scores[it.id] })
            for (option in ranked) {
                val best = pick == option.id
                HearthButton(option.label, {
                    if (runCatching { craft.previewVideoEdit(menu, group, option.id, words) }.getOrDefault(false)) close()
                    else error = t("Open the edit tools again to refresh this selection.", "أعد فتح الأدوات لتحديث التحديد.", "请重新打开编辑工具以刷新选择。")
                }, Modifier.fillMaxWidth().hearthTag("film.edit.${option.id}"),
                    icon = if (best) HearthIconName.Sparkles else null,
                    variant = if (best) HearthButtonVariant.Primary else HearthButtonVariant.Secondary,
                    enabled = !pending && (group != VideoEditGroup.TITLES || words.isNotBlank()), compact = true)
            }
        }
    }
}
