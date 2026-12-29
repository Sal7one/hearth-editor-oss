package dev.hearth.feature.workshop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.ui.*

@Composable
internal fun WorkshopComposer(
    text: String,
    onText: (String) -> Unit,
    provider: WorkshopProvider,
    cloudModel: WorkshopCloudModel?,
    onPickModel: () -> Unit,
    onUseLocalImage: (Boolean) -> Unit,
    editor: WorkshopEditorUi,
    ready: Boolean,
    sendEnabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onSetup: () -> Unit,
    showPrompts: Boolean,
    onOpenLibrary: () -> Unit,
    projectPrompts: List<WorkshopPrompt>,
    modifier: Modifier = Modifier,
) {
    fun tr(en: String, ar: String, zh: String) = editor.language.workshopText(en, ar, zh)
    val cloud = provider.isCloud
    val configured = if (cloud) editor.cloudConfigured && cloudModel?.provider == provider else editor.localConfigured
    val cloudTools = configured && cloud && cloudModel?.genUi == true
    val textOnly = configured && cloud && !cloudTools
    var details by rememberSaveable(provider.name, cloudModel?.id) { mutableStateOf(false) }
    if (details && configured) {
        HearthSheet(
            if (cloud) "${provider.label} · ${cloudModel?.name}" else editor.localName,
            { details = false },
            tr("Close", "إغلاق", "关闭"),
        ) {
            Text(
                when {
                    cloudTools -> tr(
                        "Ask for an edit and the next step in one message. You review the preview first. Export opens settings so you can choose a destination.",
                        "اطلب التعديل والخطوة التالية في رسالة واحدة. راجع المعاينة أولاً. يفتح التصدير الإعدادات لتختار مكان الحفظ.",
                        "一条消息即可提出编辑和后续请求。先预览编辑，导出时会打开设置供您选择保存位置。",
                    )
                    textOnly -> tr(
                        "This model answers questions. For edit previews choose a model with tools, or open Templates.",
                        "يجيب هذا النموذج عن الأسئلة. لمعاينة التعديلات، اختر نموذجًا يدعم الأدوات أو افتح القوالب.",
                        "此模型可以回答问题。要预览编辑，请选择支持工具的模型或打开模板。",
                    )
                    else -> tr(
                        "Describe one edit for the current selection. You can review the result before applying.",
                        "صِف تعديلاً للتحديد الحالي، ثم راجع النتيجة قبل التطبيق.",
                        "描述对当前选择的一项编辑。您可以在应用前预览结果。",
                    )
                },
                style = HearthType.body,
                color = HearthColors.textPrimary,
            )
            Text(
                if (cloud) tr(
                    "Text chat sends your request, recent messages with ${provider.label} and editor details such as size, timing and available tools. It does not attach media by default.",
                    "ترسل المحادثة النصية طلبك ورسائلك الأخيرة مع ${provider.label} وتفاصيل مثل المقاس والتوقيت والأدوات المتاحة. لا تُرفق الوسائط تلقائيًا.",
                    "文字对话会发送您的请求、最近与 ${provider.label} 的对话，以及尺寸、时间和可用工具等编辑信息。默认不附带媒体。",
                ) else tr(
                    "Requests run on this device. The camera button includes a photo or a single video frame for local analysis.",
                    "تُعالج الطلبات على هذا الجهاز. يضيف زر الكاميرا صورة أو إطار فيديو واحدًا للتحليل المحلي.",
                    "请求在本机运行。点击相机按钮，可附上照片或一帧视频以供本机分析。",
                ),
                Modifier.padding(vertical = 14.dp),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            HearthButton(
                tr("Templates and workflows", "القوالب وسير العمل", "模板与工作流"),
                { details = false; onOpenLibrary() },
                icon = HearthIconName.Library,
                enabled = ready,
            )
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(HearthColors.surface1)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onPickModel,
                modifier = Modifier.weight(1f).hearthTag("workshop.model"),
                color = HearthColors.surface3,
                shape = HearthShapes.field,
                enabled = ready,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                cloud -> cloudModel?.name ?: provider.label
                                configured -> editor.localName
                                else -> tr("Choose a model", "اختر نموذجًا", "选择模型")
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                        Text(
                            when {
                                cloud && !editor.cloudConfigured ->
                                    "${provider.label} · " + tr("API key needed", "يلزم مفتاح API", "需要 API 密钥")
                                !configured -> tr("Offline tools", "أدوات محلية", "离线工具")
                                cloudTools -> "${provider.label} · " + tr("Edit tools", "أدوات التحرير", "编辑工具")
                                textOnly -> "${provider.label} · " + tr("Text only", "نص فقط", "仅文字")
                                else -> tr("On device", "على الجهاز", "本机")
                            },
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    }
                    HearthIcon(HearthIconName.ChevronDown, null, Modifier.size(18.dp), HearthColors.textSecondary)
                }
            }
            if (configured)
                HearthIconButton(
                    HearthIconName.Info,
                    tr("Chat tools and data", "أدوات المحادثة والبيانات", "对话工具和数据"),
                    { details = true },
                    Modifier.hearthTag("workshop.model.info"),
                )
            if (!cloud && editor.allowLocalImage && configured)
                HearthIconButton(
                    HearthIconName.Camera,
                    if (editor.photo)
                        tr(
                            "Include photo in local request",
                            "أرفق الصورة بالطلب المحلي",
                            "在本地请求中包含照片",
                        )
                    else
                        tr(
                            "Include one frame in local request",
                            "أرفق إطارًا بالطلب المحلي",
                            "在本地请求中包含一帧",
                        ),
                    { onUseLocalImage(!editor.useLocalImage) },
                    enabled = ready && editor.nativeReady,
                    selected = editor.useLocalImage,
                )
            if (!configured) HearthButton(
                if (cloud && !editor.cloudConfigured) tr("Add API key", "أضف مفتاح API", "添加 API 密钥")
                else tr("Set up chat", "أعدّ المحادثة", "设置对话"),
                onSetup, Modifier.hearthTag("workshop.setup"),
                variant = HearthButtonVariant.Quiet, enabled = ready, compact = true,
            )
        }
        if (!configured && ready && text.isNotBlank() && editor.nativeReady) {
            Text(
                if (sendEnabled) tr(
                    "Hearth will handle this request on your device.",
                    "سينفّذ Hearth هذا الطلب على جهازك.",
                    "Hearth 将在本机处理此请求。",
                ) else tr(
                    "Choose DeepSeek or OpenRouter for a conversation.",
                    "اختر DeepSeek أو OpenRouter لبدء محادثة.",
                    "选择 DeepSeek 或 OpenRouter 开始对话。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        if (ready && showPrompts && text.isBlank() &&
            (projectPrompts.isNotEmpty() || (configured && (cloud || editor.nativeReady)))) {
            val quickPrompts = if (!configured || (cloudTools && !editor.nativeReady)) emptyList() else if (textOnly) listOf(
                tr("Editing advice", "نصائح التعديل", "编辑建议") to if (editor.photo)
                    tr("How can I brighten shadows without losing highlights?", "كيف أفتح الظلال مع الحفاظ على التفاصيل الساطعة؟", "如何提亮阴影并保留高光细节？")
                else tr("How can I make the cut between two clips feel smoother?", "كيف أجعل الانتقال بين مقطعين أكثر سلاسة؟", "如何让两个片段间的剪辑更流畅？")
            ) else if (editor.photo) listOf(
                tr("Film look", "مظهر سينمائي", "胶片风格") to tr("Apply a teal and orange color lookup", "طبّق تدرج التركواز والبرتقالي", "应用青橙色查找表"),
                tr("Reduce noise", "تقليل التشويش", "降噪") to tr("Reduce image noise gently", "خفّف تشويش الصورة قليلاً", "轻微降低图像噪点"),
                tr("Remove BG", "إزالة الخلفية", "移除背景") to tr("Remove the background", "أزل الخلفية", "移除背景"),
                tr("Blur BG", "تمويه الخلفية", "虚化背景") to tr("Blur the background for a portrait bokeh look", "موّه الخلفية بأسلوب بورتريه", "虚化背景打造人像景深"),
                tr("Auto enhance", "تحسين تلقائي", "自动增强") to tr("Auto enhance tone, vibrance and sharpness", "حسّن الإضاءة والألوان والحدة تلقائياً", "自动优化色调、自然饱和度和锐度"),
                tr("Cinematic", "سينمائي", "电影感") to tr("Give it a moody cinematic look with clarity, vignette and subtle grain", "امنحها طابعاً سينمائياً بوضوح وتعتيم أطراف وتحبّب خفيف", "打造电影氛围感，增加清晰度、暗角和微颗粒"),
                tr("Arabic title", "عنوان عربي", "阿拉伯书法") to tr("Add \"جمال التفاصيل\" in Amiri calligraphy with a drop shadow", "أضف \"جمال التفاصيل\" بخط أميري مع ظل", "用 Amiri 书法和阴影添加 \"جمال التفاصيل\""),
                tr("Instagram 4:5", "إنستغرام 4:5", "Instagram 4:5") to tr("Fit to Instagram 4:5 portrait size", "اضبط المقاس لإنستغرام 4:5", "适配 Instagram 4:5 竖版尺寸"),
            ) else listOf(
                tr("Slow zoom", "تقريب بطيء", "缓慢推近") to tr("Slowly zoom in on the selected clip", "قرّب الصورة ببطء في المقطع المحدد", "缓慢推近选中片段的画面"),
                tr("Transition", "انتقال", "转场") to tr("Add a dip to white at the cut between the clips", "أضف انتقالًا إلى الأبيض بين المقطعين", "在两个片段间添加闪白转场"),
                tr("Fade sound", "تلاشي الصوت", "声音淡出") to tr("Gently fade out the selected audio clip", "أضف تلاشيًا تدريجيًا لنهاية المقطع الصوتي المحدد", "让选中的音频片段轻柔淡出"),
                tr("Cinematic", "سينمائي", "电影调色") to tr("Give the clip a warm cinematic look with contrast, vintage fade and subtle grain", "امنح المقطع طابعاً سينمائياً دافئاً مع تباين وتحبّب خفيف", "为片段打造暖调电影感，增加对比度、复古褪色和微颗粒"),
                tr("Slow-Mo 0.5×", "بطيء 0.5×", "慢动作 0.5×") to tr("Slow motion at half speed", "حركة بطيئة بنصف السرعة", "半速慢动作"),
                tr("Vivid pop", "ألوان حيوية", "鲜艳增强") to tr("Boost saturation, contrast and sharpen the video", "عزّز التشبّع والتباين والحدة في الفيديو", "增强视频饱和度、对比度和锐度"),
                tr("Black & white", "أبيض وأسود", "黑白") to tr("Make the clip black and white", "اجعل المقطع بالأبيض والأسود", "将片段转为黑白"),
                tr("Fade in/out", "تلاشي", "淡入淡出") to tr("Add a smooth fade in and fade out", "أضف تلاشياً ناعماً في البداية والنهاية", "添加平滑的淡入和淡出"),
                tr("Add title", "إضافة عنوان", "添加标题") to tr("Add title \"Hearth Studio\" at the bottom", "أضف عنوان \"جمال التفاصيل\" في الأسفل", "在底部添加标题 \"Hearth Studio\""),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                projectPrompts.forEach { prompt ->
                    HearthChoiceChip(
                        prompt.label,
                        selected = false,
                        onClick = { onText(prompt.text) },
                        modifier = Modifier.hearthTag("workshop.${prompt.id}"),
                    )
                }
                if (cloudTools) HearthChoiceChip(
                    tr("Check selection", "فحص التحديد", "检查当前选择"),
                    selected = false,
                    onClick = {
                        onText(tr(
                            "Check what is selected and show me three available edits. Wait for me to choose.",
                            "افحص التحديد واعرض ثلاثة تعديلات متاحة، وانتظر اختياري.",
                            "检查当前选择并列出三项可用编辑，等我选择。",
                        ))
                    },
                    modifier = Modifier.hearthTag("workshop.prompt.inspect"),
                )
                quickPrompts.forEachIndexed { index, (chipLabel, promptText) ->
                    HearthChoiceChip(
                        chipLabel,
                        selected = false,
                        onClick = { onText(promptText) },
                        modifier = Modifier.hearthTag("workshop.prompt.$index"),
                        enabled = ready,
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when {
                !configured && editor.photo -> tr("Try “Export as PNG”", "جرّب “Export as PNG”", "试试 “Export as PNG”")
                !configured -> tr("Try “Play from start”", "جرّب “Play from start”", "试试 “Play from start”")
                textOnly -> tr("Ask a question", "اطرح سؤالًا", "提问")
                cloudTools -> tr("Message ${provider.label}", "راسل ${provider.label}", "给 ${provider.label} 发消息")
                else -> tr("Describe an edit", "صِف التعديل", "描述编辑")
            }
            BasicTextField(
                text,
                onText,
                modifier =
                    Modifier.weight(1f).hearthTag("workshop.composer").semantics {
                        contentDescription = label
                    },
                textStyle = HearthType.body.copy(color = HearthColors.textPrimary),
                maxLines = 4,
                cursorBrush = SolidColor(HearthColors.ember),
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send,
                    ),
                keyboardActions = KeyboardActions(onSend = { if (sendEnabled) onSend() }),
                decorationBox = { field ->
                    Box(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .background(HearthColors.background, HearthShapes.field)
                            .border(1.dp, HearthColors.line, HearthShapes.field)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty())
                            Text(label, style = HearthType.body, color = HearthColors.textSecondary)
                        field()
                    }
                },
            )
            if (editor.canStop)
                HearthIconButton(
                    HearthIconName.Close,
                    tr("Stop reply", "أوقف الرد", "停止回复"),
                    onStop,
                    Modifier.hearthTag("workshop.stop"),
                )
            else
                HearthIconButton(
                    HearthIconName.Forward,
                    tr("Send message", "أرسل الرسالة", "发送消息"),
                    onSend,
                    Modifier.hearthTag("workshop.send"),
                    enabled = sendEnabled,
                    selected = sendEnabled,
                )
        }
    }
}
