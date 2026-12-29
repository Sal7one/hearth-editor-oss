package com.sal7one.heartheditor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.hearth.core.automation.BragDemo
import dev.hearth.core.automation.BragStory
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProductDemoDialog(craft: CraftViewModel, language: AppLanguage) {
    val director = craft.demoDirector
    val current by director.screen.collectAsState()
    val state = current ?: return
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    var product by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf(director.initialBrief) }
    var files by rememberSaveable { mutableStateOf(arrayListOf<Uri>()) }
    var vertical by rememberSaveable { mutableStateOf(true) }
    var sound by rememberSaveable { mutableStateOf(true) }
    var music by rememberSaveable { mutableStateOf<Uri?>(null) }
    var daybreak by rememberSaveable { mutableStateOf(true) }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) music = it }
    val musicName by produceState<String?>(null, music) {
        value = music?.let { uri -> withContext(Dispatchers.IO) { runCatching { craft.store.title(uri) }.getOrNull() } }
    }
    var limit by remember { mutableStateOf(false) }
    val local = remember { craft.demoModel() }
    val cloud = remember { craft.workshopCredentials.selectedModel()?.takeIf {
        it.provider == WorkshopProvider.OPENROUTER && it.provider in craft.workshopCredentials.configured.value
    } }
    var mode by remember { mutableStateOf(if (local == null) "offline" else "local") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { added ->
        val all = (files + added).distinct()
        limit = all.size > 8
        if (!limit) files = ArrayList(all)
    }
    val names by produceState<List<String>>(emptyList(), files) {
        val selected = files
        value = withContext(Dispatchers.IO) {
            selected.map { uri -> runCatching { craft.store.title(uri) }.getOrDefault("Media") }
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(state.review != null, state.progress != null) { scroll.scrollTo(0) }
    Dialog(
        onDismissRequest = { director.cancel(true) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
            dismissOnBackPress = !state.saving),
    ) {
        Column(Modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().imePadding()
            .padding(horizontal = 18.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("BRAG · Product demo", "BRAG · عرض المنتج", "BRAG · 产品演示"),
                    style = HearthType.title, color = HearthColors.textPrimary, modifier = Modifier.weight(1f))
                HearthButton(tr("Cancel", "إلغاء", "取消"), { director.cancel(true) },
                    variant = HearthButtonVariant.Quiet, compact = true, enabled = !state.saving)
            }
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.problem?.let { Text(it, style = HearthType.body, color = HearthColors.danger) }
                if (state.progress != null) {
                    CircularProgressIndicator(color = HearthColors.ember)
                    Text(state.progress, style = HearthType.body, color = HearthColors.textPrimary)
                } else if (state.review != null) {
                    DemoStoryboard(state.review, names, language, director)
                } else {
                    Text(tr("What should someone be able to do with your product?",
                        "ما الذي يمكن للمستخدم فعله بمنتجك؟", "用户可以用你的产品完成什么任务？"),
                        style = HearthType.title, color = HearthColors.textPrimary)
                    HearthTextField(product, { product = it.take(80) }, tr("Product name", "اسم المنتج", "产品名称"),
                        Modifier.fillMaxWidth().hearthTag("demo.product"))
                    HearthTextField(notes, { notes = it.take(3000) }, tr("Paste notes, features or a walkthrough",
                        "ألصق ملاحظات أو مزايا أو خطوات الاستخدام", "粘贴笔记、功能或操作步骤"),
                        Modifier.fillMaxWidth().heightIn(min = 110.dp).hearthTag("demo.notes"), singleLine = false,
                        supportingText = tr("Include the goal, starting screen, key action and result. Short lines work best offline.",
                            "اذكر الهدف وشاشة البداية والإجراء والنتيجة. استخدم سطورًا قصيرة محليًا.",
                            "提供目标、起始界面、关键操作和结果。离线时宜用短句。"))
                    HearthButton(tr("Add screenshots & recordings", "أضف صورًا وتسجيلات شاشة", "添加截图和录屏") + "  ${files.size}/8",
                        { picker.launch(arrayOf("image/*","video/*")) }, Modifier.fillMaxWidth().hearthTag("demo.media"),
                        enabled = files.size < 8, variant = HearthButtonVariant.Secondary)
                    if (limit) Text(tr("Select up to eight files.", "اختر ثمانية ملفات كحد أقصى.", "最多选择八个文件。"),
                        color = HearthColors.danger)
                    files.forEachIndexed { index, _ ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${index+1}   " + names.getOrNull(index).orEmpty(), Modifier.weight(1f),
                                color = HearthColors.textPrimary, style = HearthType.body, maxLines = 2)
                            HearthButton(tr("Remove", "إزالة", "移除"), {
                                files = ArrayList(files).apply { removeAt(index) }; limit = false
                            }, compact = true, variant = HearthButtonVariant.Quiet)
                        }
                    }
                    if (music == null) {
                        HearthChoiceChip(tr("Music · Daybreak", "موسيقى · Daybreak", "配乐 · Daybreak"),
                            daybreak, { daybreak = !daybreak })
                    }
                    HearthButton(
                        if (music == null) tr("Use your own music", "استخدم موسيقاك", "使用自己的音乐")
                        else tr("Remove soundtrack", "إزالة الموسيقى", "移除配乐") + " · " + musicName.orEmpty().take(38),
                        { if (music == null) pickMusic.launch(arrayOf("audio/*")) else music = null },
                        Modifier.fillMaxWidth(), variant = HearthButtonVariant.Quiet,
                    )
                    Text(tr("Choose a director", "اختر المخرج", "选择导演"), style = HearthType.label, color = HearthColors.ember)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        local?.let { HearthChoiceChip(it.label, mode == "local", { mode = "local" }) }
                        HearthChoiceChip(tr("Offline outline","مخطط دون اتصال","离线提纲"), mode == "offline", { mode = "offline" })
                        cloud?.let { HearthChoiceChip(it.name, mode == "cloud", { mode = "cloud" }) }
                    }
                    Text(when(mode) {
                        "cloud" -> tr("Preview sends your text and sampled screen images to OpenRouter and the selected model provider. Check for private data first. Choose a vision model.",
                            "ترسل المعاينة النص وعينات من الشاشة إلى OpenRouter ومزود النموذج. تحقق من الخصوصية واختر نموذج رؤية.",
                            "预览会把文字与抽样画面发送至 OpenRouter 和模型提供方。请先检查隐私并选择视觉模型。")
                        "local" -> tr("On-device AI matches screens and lines from your notes to each step. Check the picks before saving.",
                            "يطابق الذكاء المحلي الشاشات وعباراتك مع الخطوات. راجعها قبل الحفظ.",
                            "本地 AI 将界面和笔记匹配到各步骤。保存前请核对。")
                        else -> tr("Uses your first four lines and file order. Put the result last. No AI or network. Select a vision model in Workshop for automatic scriptwriting.",
                            "يستخدم أول أربعة أسطر وترتيب الملفات. ضع النتيجة أخيرًا. لا يستخدم الشبكة. اختر نموذج رؤية في الورشة لكتابة النص.",
                            "按前四行和文件顺序编排，结果放最后。无需网络。在工作室选择视觉模型可自动编写文案。")
                    }, color = HearthColors.textSecondary, style = HearthType.caption)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HearthChoiceChip("9:16", vertical, { vertical = true })
                        HearthChoiceChip("16:9", !vertical, { vertical = false })
                        HearthChoiceChip(tr("Recording audio","صوت التسجيل","录屏原声"), sound, { sound = !sound })
                    }
                    Text(tr("Creates a separate project after Apply. Up to 2 GiB total. Recordings need 1.6 seconds or more.",
                        "ينشئ مشروعًا منفصلًا بعد التطبيق. حتى ٢ غيغابايت، والتسجيل ١٫٦ ثانية على الأقل.",
                        "应用后创建独立项目。总计最多 2 GiB，每段录屏至少 1.6 秒。"),
                        style = HearthType.caption, color = HearthColors.textSecondary)
                }
            }
            if (state.progress == null && state.review == null) {
                HearthButton(if (mode == "cloud") tr("Send samples & preview","إرسال العينات والمعاينة","发送样本并预览")
                    else tr("Preview product demo","معاينة عرض المنتج","预览产品演示"),
                    { director.start(DemoInput(product, notes, files.toList(), vertical, sound, music, daybreak,
                        local.takeIf { mode == "local" }, cloud.takeIf { mode == "cloud" })) },
                    Modifier.fillMaxWidth().hearthTag("demo.preview"), icon = HearthIconName.Sparkles,
                    enabled = files.isNotEmpty() && notes.isNotBlank() && product.isNotBlank())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoStoryboard(review: DemoReview, names: List<String>, language: AppLanguage, director: ProductDemoDirector) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    var scene by rememberSaveable { mutableIntStateOf(0) }
    var plan by remember(review) { mutableStateOf(review.plan) }
    val roles = listOf(tr("Hook","البداية","开场"), tr("Setup","التهيئة","准备"), tr("Action","الإجراء","操作"),
        tr("Result","النتيجة","结果"), tr("Close","الختام","收尾"))
    val source = plan.sources[scene]
    val changed = plan != review.plan
    Text(review.credit + " · " + videoAssistantFrameTime(review.cues.last().end) + " · " +
        tr("Still previews", "معاينات ثابتة", "静帧预览"), color = HearthColors.textSecondary, style = HearthType.caption)
    Image(review.frames[scene], roles[scene], Modifier.fillMaxWidth().height(264.dp).clip(RoundedCornerShape(12.dp)))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        roles.forEachIndexed { index, role ->
            HearthChoiceChip(role, scene == index, { scene = index }, Modifier.hearthTag("demo.scene.$index"))
        }
    }
    HearthTextField(plan.beats[scene], { line ->
        if (line.length <= 48) plan = plan.copy(beats = plan.beats.toMutableList().apply { set(scene, line) })
    }, roles[scene] + " · " + videoAssistantFrameTime(review.cues[scene].start),
        Modifier.fillMaxWidth(), supportingText = tr("Up to four words", "أربع كلمات كحد أقصى", "最多四个词"))
    Text("${source}  " + names.getOrNull(source-1).orEmpty(), color = HearthColors.textPrimary, style = HearthType.label)
    var showSheet by rememberSaveable { mutableStateOf(false) }
    HearthButton(
        if (showSheet) tr("Hide sources", "إخفاء الملفات", "隐藏素材") else tr("Compare source frames", "قارن لقطات الملفات", "对比素材画面"),
        { showSheet = !showSheet }, compact = true, variant = HearthButtonVariant.Quiet,
    )
    if (showSheet) {
        Text(tr("Rows follow file order. Each row shows the beginning, middle and end.",
            "الصفوف بترتيب الملفات وتعرض البداية والمنتصف والنهاية.", "每行对应一个文件，按顺序显示开头、中间、结尾。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        Image(review.sheet, tr("Source frames","لقطات الملفات","素材画面"),
            Modifier.fillMaxWidth().aspectRatio(review.sheet.width.toFloat() / review.sheet.height))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        review.movies.forEachIndexed { index, movie ->
            HearthChoiceChip((if (movie) "▶ " else "▧ ") + (index + 1), source == index+1, {
                plan = plan.copy(sources = plan.sources.toMutableList().apply { set(scene,index+1) },
                    tap = plan.tap.takeUnless { scene == 2 })
            })
        }
    }
    if (review.movies[source-1]) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(tr("Early","البداية","开头"), tr("Middle","المنتصف","中间"), tr("Late","النهاية","结尾")).forEachIndexed { i, label ->
                HearthChoiceChip(label, plan.moments[scene] == i, {
                    plan = plan.copy(moments = plan.moments.toMutableList().apply { set(scene,i) })
                })
            }
        }
    }
    if (scene == 2) {
        Text(tr("Focus on a control · choose its position on the original screen",
            "ركّز على عنصر تحكم · حدد موقعه في الشاشة الأصلية", "聚焦控件 · 选择它在原画面中的位置"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        val markers = listOf("↖", "↑", "↗", "←", "◎", "→", "↙", "↓", "↘")
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
        ) {
            repeat(3) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) { col ->
                        val point = listOf(200 + col * 300, 200 + row * 300)
                        HearthChoiceChip(markers[row*3+col], plan.tap == point, { plan = plan.copy(tap = point) })
                    }
                }
            }
        }
    }
    if (scene == 2 && plan.tap != null) HearthButton(tr("Remove focus","إزالة التركيز","移除聚焦"),
        { plan = plan.copy(tap = null) }, variant = HearthButtonVariant.Quiet)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        BragStory.styles.forEach { style ->
            HearthChoiceChip(style, plan.style == style, { plan = plan.copy(style = style) })
        }
    }
    Text(tr("Share copy","نص المشاركة","分享文案"), color = HearthColors.ember, style = HearthType.label)
    SelectionContainer { Text(plan.share, color = HearthColors.textPrimary, style = HearthType.body) }
    if (changed) {
        Text(tr("Still showing the last render. Refresh your changes to enable Apply.",
            "المعاينة السابقة ظاهرة. حدّثها لتفعيل التطبيق.", "当前显示上一次的画面。更新后方可应用。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        HearthButton(tr("Update preview","تحديث المعاينة","更新预览"), { director.revise(plan) }, Modifier.fillMaxWidth(),
            enabled = plan.valid(review.movies.size))
    } else {
        HearthButton(tr("Apply & open in Video","تطبيق وفتح في الفيديو","应用并打开视频编辑器"), director::apply,
            Modifier.fillMaxWidth().hearthTag("demo.apply"))
    }
    HearthButton(tr("Change brief or media", "تغيير الوصف أو الملفات","更改说明或素材"), { director.cancel(false) },
        Modifier.fillMaxWidth(), variant = HearthButtonVariant.Quiet)
}
