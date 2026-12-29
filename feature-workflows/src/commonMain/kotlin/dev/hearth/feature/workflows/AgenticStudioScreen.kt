package dev.hearth.feature.workflows

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hearth.core.automation.WorkshopCards
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.HearthBottomNav
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthNavItem
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthSheet
import dev.hearth.core.ui.HearthSheetHeight
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthToggle
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.LocalHearthReducedMotion
import dev.hearth.core.ui.hearthConfirm
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthPressScale
import dev.hearth.core.ui.hearthSafeTag
import dev.hearth.core.ui.hearthSnappySpring
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.hearthTick
import kotlinx.coroutines.launch

@Composable
fun AgenticStudioScreen(
    state: AgenticStudioUiState,
    onProductDemo: () -> Unit,
    onAction: (AgenticStudioAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val language = state.language
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val haptic = LocalHapticFeedback.current
    var viewMode by rememberSaveable { mutableStateOf(AgenticViewMode.PIPELINE) }
    var mood by rememberSaveable { mutableStateOf(AgenticMood.EMBER) }
    var cinemaMode by rememberSaveable { mutableStateOf(false) }
    var liveMotionPref by rememberSaveable { mutableStateOf(false) }
    var pinnedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AgenticFilter.ALL) }
    var showViewSettings by rememberSaveable { mutableStateOf(false) }
    var inspectedCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var runCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var showChatPicker by rememberSaveable { mutableStateOf(false) }
    var choosingTarget by rememberSaveable { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var promptTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    // The library is newest first. Bind a draft to its project even if the library changes order.
    val promptTarget = if (promptTargetId == null) state.targetProjects.firstOrNull()
        else state.targetProjects.firstOrNull { it.id == promptTargetId }
    var showBuilder by rememberSaveable { mutableStateOf(false) }
    var builderCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSaved by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val liveMotion = liveMotionPref && !LocalHearthReducedMotion.current

    val allCards = remember(state.savedWorkflows, language, mood) {
        state.savedWorkflows.map { it.toAgenticCard(language, mood) } + flagshipAgenticWorkflows(language)
    }
    val visibleCards = remember(allCards, filter, query, pinnedIds, state.svgServerConfigured) {
        visibleWorkflows(allCards, filter, query, pinnedIds, state.svgServerConfigured)
    }

    fun togglePin(id: String) {
        if (id in pinnedIds) {
            haptic.hearthTick()
            pinnedIds = pinnedIds - id
        } else {
            haptic.hearthConfirm()
            pinnedIds = listOf(id) + pinnedIds
        }
    }

    fun build(card: AgenticWorkflowCardModel? = null, edit: Boolean = false) {
        inspectedCardId = null
        builderCardId = card?.id
        editingSaved = edit
        showBuilder = true
    }

    fun launch(card: AgenticWorkflowCardModel) {
        inspectedCardId = null
        when (card.launchMode(state.svgServerConfigured)) {
            WorkflowLaunch.REPAIR -> build(card, edit = card.isCustom)
            WorkflowLaunch.SETUP -> onAction(AgenticStudioAction.OpenAiModels)
            else -> runCardId = card.id
        }
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides if (language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        HearthScaffoldWithAtmosphere(mood, liveMotion, language, onAction, modifier) {
            val gridColumns = if (LocalDensity.current.fontScale > 1.35f) 1 else 2
            LazyColumn(
                modifier = Modifier.fillMaxSize().hearthTag("agentic.studio.list"),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "header") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("Agentic Studio", "استوديو الوكلاء", "智能体工作室"),
                            style = HearthType.title,
                            color = HearthColors.textPrimary,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        HearthIconButton(
                            HearthIconName.Adjust,
                            tr("Customize view", "تخصيص العرض", "自定义视图"),
                            { showViewSettings = true },
                            Modifier.hearthTag("agentic.header.view_settings"),
                        )
                        HearthIconButton(
                            HearthIconName.Settings,
                            tr("Settings", "الإعدادات", "设置"),
                            { onAction(AgenticStudioAction.Settings) },
                            Modifier.hearthTag("agentic.header.settings"),
                        )
                    }
                }
                item(key = "quick_actions") {
                    AgenticQuickActions(
                        state, mood, cinemaMode, promptTarget, prompt,
                        onPrompt = {
                            prompt = it.take(WorkshopCards.MAX_PROMPT * 2)
                            if (promptTargetId == null && it.isNotBlank()) promptTargetId = promptTarget?.id
                        },
                        onTarget = { choosingTarget = true },
                        onChat = { showChatPicker = true },
                        onModel = {
                            onAction(
                                if (state.cloudConfiguredCount > 0) AgenticStudioAction.ChooseChatModel
                                else AgenticStudioAction.OpenAiModels
                            )
                        },
                        onSend = { project, text ->
                            prompt = ""
                            promptTargetId = null
                            onAction(AgenticStudioAction.AskProject(project.id, text))
                        },
                        onBuild = { build() },
                        onProductDemo = onProductDemo,
                    )
                }
                item(key = "search") {
                    AgenticSearch(
                        query, { query = it }, language,
                        tr("Search workflows and tools", "ابحث في مسارات العمل والأدوات", "搜索工作流和工具"),
                        "agentic.search",
                    )
                }
                item(key = "categories") {
                    AgenticFilterStrip(filter, state.savedWorkflows.size, mood, language) {
                        filter = it
                        haptic.hearthTick()
                    }
                }
                if (visibleCards.isEmpty()) {
                    item(key = "empty") {
                        val noSaved = filter == AgenticFilter.SAVED && state.savedWorkflows.isEmpty()
                        Text(
                            if (noSaved) tr("No saved workflows yet.", "لا توجد مسارات محفوظة بعد.", "尚无已保存的工作流。")
                            else tr("No matching workflows.", "لا توجد مسارات مطابقة.", "没有匹配的工作流。"),
                            style = HearthType.body,
                            color = HearthColors.textSecondary,
                        )
                        HearthButton(
                            tr("Show all workflows", "عرض كل المسارات", "显示所有工作流"),
                            { filter = AgenticFilter.ALL; query = "" },
                            Modifier.fillMaxWidth().padding(top = 8.dp).hearthTag("agentic.reset"),
                            variant = HearthButtonVariant.Secondary,
                        )
                    }
                } else if (viewMode == AgenticViewMode.GRID) {
                    items(visibleCards.chunked(gridColumns), key = { "grid:" + it.first().id }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { card ->
                                AgenticGridTile(
                                    card, mood, card.id in pinnedIds, liveMotion, language,
                                    onTogglePin = { togglePin(card.id) },
                                    onClick = { inspectedCardId = card.id },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (row.size < gridColumns) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(visibleCards, key = { it.id }) { card ->
                        val label = card.launchMode(state.svgServerConfigured).label(language)
                        if (viewMode == AgenticViewMode.SHOWCASE) {
                            AgenticShowcaseCard(
                                card, mood, card.id in pinnedIds, liveMotion, language, label,
                                onTogglePin = { togglePin(card.id) },
                                onRun = { launch(card) },
                                onInspect = { inspectedCardId = card.id },
                            )
                        } else {
                            AgenticPipelineCard(
                                card, mood, card.id in pinnedIds, language, label,
                                onTogglePin = { togglePin(card.id) },
                                onRun = { launch(card) },
                                onInspect = { inspectedCardId = card.id },
                            )
                        }
                    }
                }
            }
        }

        if (showViewSettings) {
            AgenticViewSettingsSheet(
                language = language,
                viewMode = viewMode,
                mood = mood,
                cinemaMode = cinemaMode,
                liveMotion = liveMotionPref,
                svgServerConfigured = state.svgServerConfigured,
                svgServerLabel = state.svgServerLabel,
                layerGenConfigured = state.layerGenConfigured,
                layerGenLabel = state.layerGenLabel,
                onSelectViewMode = { viewMode = it },
                onSelectMood = { mood = it },
                onToggleCinema = { cinemaMode = it },
                onToggleLiveMotion = { liveMotionPref = it },
                onOpenAiModels = {
                    showViewSettings = false
                    onAction(AgenticStudioAction.OpenAiModels)
                },
                onDismiss = { showViewSettings = false },
            )
        }
        allCards.firstOrNull { it.id == inspectedCardId }?.let { card ->
            AgenticInspectSheet(
                card, mood, language, card.launchMode(state.svgServerConfigured),
                onRun = { launch(card) },
                onRemix = { build(card) },
                onEdit = { build(card, edit = true) },
                onDelete = {
                    card.savedRecipeId?.let { onAction(AgenticStudioAction.DeleteCustomWorkflow(it)) }
                    inspectedCardId = null
                },
                onDismiss = { inspectedCardId = null },
            )
        }

        val targetCard = allCards.firstOrNull { it.id == runCardId }
        if (choosingTarget || showChatPicker || targetCard != null) {
            fun dismissPicker() {
                choosingTarget = false
                showChatPicker = false
                runCardId = null
            }
            AgenticProjectPicker(
                state, targetCard,
                onSelect = if (choosingTarget) { id ->
                    promptTargetId = id
                    dismissPicker()
                } else null,
                onAction = { action ->
                    dismissPicker()
                    onAction(action)
                },
                onDismiss = ::dismissPicker,
            )
        }

        val initial = allCards.firstOrNull { it.id == builderCardId }
        if (showBuilder && (builderCardId == null || initial != null)) {
            val existingId = if (editingSaved) initial?.savedRecipeId else null
            val name = when {
                initial == null -> ""
                existingId == null && initial.isCustom -> tr("Copy of ", "نسخة من ", "副本 · ") + initial.title
                else -> initial.title
            }
            AgenticWorkflowBuilderSheet(
                language = language,
                initialName = name.take(100),
                initialRecipe = initial?.recipe,
                mood = mood,
                editingExisting = existingId != null,
                onDismiss = { showBuilder = false },
                onSave = { title, recipe ->
                    showBuilder = false
                    onAction(AgenticStudioAction.SaveCustomWorkflow(title, recipe, existingId))
                    query = ""
                    filter = AgenticFilter.SAVED
                    scope.launch { listState.scrollToItem(0) }
                },
            )
        }
    }
}

@Composable
private fun AgenticQuickActions(
    state: AgenticStudioUiState,
    mood: AgenticMood,
    hideTips: Boolean,
    target: AgenticTargetProject?,
    prompt: String,
    onPrompt: (String) -> Unit,
    onTarget: () -> Unit,
    onChat: () -> Unit,
    onModel: () -> Unit,
    onSend: (AgenticTargetProject, String) -> Unit,
    onBuild: () -> Unit,
    onProductDemo: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(state.language, en, ar, zh)
    val focus = LocalFocusManager.current
    val model = state.cloudModelLabel?.takeIf { it.isNotBlank() && state.cloudConfiguredCount > 0 }
    val hasProjects = state.targetProjects.isNotEmpty()
    val tooLong = prompt.length > WorkshopCards.MAX_PROMPT
    val local = remember(prompt, model) {
        WorkshopShortcut.recognizes(prompt) || (model == null && WorkshopShortcut.natural(prompt))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = HearthShapes.card,
            color = HearthColors.surface1,
            border = BorderStroke(1.dp, mood.accent.copy(alpha = .38f)),
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasProjects) {
                    AgenticPromptTarget(target, state.language) {
                        focus.clearFocus()
                        onTarget()
                    }
                    HearthTextField(
                        value = prompt,
                        onValueChange = onPrompt,
                        label = tr("What should I change?", "ما الذي تريد تعديله؟", "想修改什么？"),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).hearthTag("agentic.ask.prompt"),
                        singleLine = false,
                        error = if (tooLong) tr(
                            "Use up to ${WorkshopCards.MAX_PROMPT} characters.",
                            "اكتب ${WorkshopCards.MAX_PROMPT} حرفًا كحد أقصى.",
                            "最多输入 ${WorkshopCards.MAX_PROMPT} 个字符。",
                        ) else null,
                        supportingText = if (local) tr(
                            "Runs on this device. Review before continuing.",
                            "يعمل على هذا الجهاز. راجع الطلب قبل المتابعة.",
                            "在本机执行，继续前请先检查。",
                        ) else if (model == null && prompt.isNotBlank()) tr(
                            "Select a cloud model for this request.",
                            "اختر نموذجًا سحابيًا لهذا الطلب.",
                            "请选择云端模型处理此请求。",
                        ) else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    )
                    if (!hideTips && target != null && prompt.isBlank()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            agenticPromptExamples(target.photo, state.language, model != null).forEach { example ->
                                HearthButton(
                                    example.label,
                                    { onPrompt(example.request) },
                                    Modifier.hearthTag("agentic.ask.example.${example.id}"),
                                    variant = HearthButtonVariant.Quiet,
                                    compact = true,
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        tr(
                            "Import a photo or video to start a project chat.",
                            "استورد صورة أو فيديو لبدء محادثة حول مشروع.",
                            "导入照片或视频即可开始项目对话。",
                        ),
                        style = HearthType.body,
                        color = HearthColors.textPrimary,
                    )
                }
                Surface(
                    onClick = {
                        focus.clearFocus()
                        onModel()
                    },
                    color = if (model == null) mood.accent.copy(alpha = .12f) else Color.Transparent,
                    shape = HearthShapes.field,
                    modifier = Modifier.fillMaxWidth().hearthTag("agentic.models"),
                ) {
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = if (model == null) 10.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Globe, null, Modifier.size(18.dp), mood.accent)
                        Text(
                            when {
                                model != null -> model
                                state.cloudConfiguredCount > 0 -> tr("Choose a cloud model", "اختر نموذجًا سحابيًا", "选择云端模型")
                                else -> tr(
                                    "Connect DeepSeek or OpenRouter",
                                    "اربط DeepSeek أو OpenRouter",
                                    "连接 DeepSeek 或 OpenRouter",
                                )
                            },
                            Modifier.weight(1f),
                            color = HearthColors.textPrimary,
                            style = HearthType.label,
                        )
                        HearthIcon(
                            HearthIconName.ChevronDown,
                            if (model == null) null else tr("Change model", "تغيير النموذج", "更换模型"),
                            Modifier.size(18.dp), HearthColors.textSecondary,
                        )
                    }
                }
                if (hasProjects && model != null && !local) {
                    Text(
                        tr(
                            "This provider receives your message, recent chat and project details. Media stays on your device.",
                            "عند الإرسال، يُشارك طلبك ومحادثتك الأخيرة مع هذا المزوّد وتفاصيل المشروع، دون إرفاق الوسائط.",
                            "发送时将与该服务商分享你的消息、与其最近的对话和项目详情，不附带媒体。",
                        ),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val showSend = hasProjects && (local || model != null)
                    HearthButton(
                        if (hasProjects) tr("Project chats", "محادثات المشاريع", "项目对话")
                        else tr("Import and chat", "استيراد وبدء محادثة", "导入并对话"),
                        {
                            focus.clearFocus()
                            onChat()
                        },
                        Modifier.weight(1f).hearthTag("agentic.chat"),
                        variant = if (hasProjects) HearthButtonVariant.Secondary else HearthButtonVariant.Primary,
                    )
                    if (showSend) {
                        HearthButton(
                            if (local) tr("Run locally", "تنفيذ محلي", "在本机执行") else tr("Send", "إرسال", "发送"),
                            {
                                focus.clearFocus()
                                if (target != null && prompt.isNotBlank() && !tooLong) onSend(target, prompt.trim())
                            },
                            Modifier.weight(1f).hearthTag("agentic.ask.send"),
                            enabled = target != null && prompt.isNotBlank() && !tooLong,
                            icon = HearthIconName.Sparkles,
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                tr("New workflow", "مسار جديد", "新建工作流"),
                onBuild,
                Modifier.weight(1f).hearthTag("agentic.header.new"),
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
            HearthButton(
                tr("Product demo", "عرض منتج", "产品演示"),
                onProductDemo,
                Modifier.weight(1f).hearthTag("agentic.demo"),
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
    }
}

@Composable
private fun AgenticPromptTarget(target: AgenticTargetProject?, language: AppLanguage, onClick: () -> Unit) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        shape = HearthShapes.field,
        modifier = Modifier.fillMaxWidth().hearthTag("agentic.ask.target"),
    ) {
        Row(
            Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (target != null) {
                HearthIcon(
                    if (target.photo) HearthIconName.Photo else HearthIconName.Video,
                    null, Modifier.size(20.dp), if (target.photo) HearthColors.photo else HearthColors.video,
                )
                Column(Modifier.weight(1f)) {
                    Text(target.title, style = HearthType.label, color = HearthColors.textPrimary)
                    val kind = if (target.photo) tr("Photo", "صورة", "照片") else tr("Video", "فيديو", "视频")
                    Text(
                        listOf(kind, target.updatedLabel).filter(String::isNotBlank).joinToString(" · "),
                        style = HearthType.caption, color = HearthColors.textSecondary,
                    )
                }
            } else {
                Text(
                    tr("Choose a project", "اختر مشروعًا", "选择项目"),
                    modifier = Modifier.weight(1f),
                    style = HearthType.label, color = HearthColors.warning,
                )
            }
            HearthIcon(
                HearthIconName.ChevronDown,
                tr("Change project", "تغيير المشروع", "更换项目"),
                Modifier.size(18.dp), HearthColors.textSecondary,
            )
        }
    }
}

@Composable
private fun HearthScaffoldWithAtmosphere(
    mood: AgenticMood,
    liveMotion: Boolean,
    language: AppLanguage,
    onAction: (AgenticStudioAction) -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    dev.hearth.core.ui.HearthScaffold(
        modifier = modifier,
        bottomBar = { AgenticBottomBar(language, onAction) },
    ) {
        Box(Modifier.fillMaxSize()) {
            AgenticHeroAtmosphere(
                mood = mood,
                animate = liveMotion,
                modifier = Modifier.fillMaxSize(),
            )
            content()
        }
    }
}


@Composable
private fun AgenticSearch(
    query: String,
    onChange: (String) -> Unit,
    language: AppLanguage,
    label: String,
    tag: String,
) {
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        HearthTextField(
            query, { onChange(it.take(128)) }, label, Modifier.weight(1f).hearthTag(tag),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        if (query.isNotEmpty()) {
            HearthIconButton(
                HearthIconName.Close, agenticText(language, "Clear search", "مسح البحث", "清空搜索"),
                { onChange("") }, Modifier.hearthTag("$tag.clear"),
            )
        }
    }
}

@Composable
private fun AgenticFilterStrip(
    filter: AgenticFilter,
    savedCount: Int,
    mood: AgenticMood,
    language: AppLanguage,
    onSelect: (AgenticFilter) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).hearthTag("agentic.categories"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AgenticFilter.entries.forEach { choice ->
            val chosen = choice == filter
            val label = when (choice) {
                AgenticFilter.ALL -> tr("All", "الكل", "全部")
                AgenticFilter.PHOTO -> tr("Photo", "صور", "照片")
                AgenticFilter.VIDEO -> tr("Video", "فيديو", "视频")
                AgenticFilter.SAVED -> tr("Saved", "محفوظ", "已保存") + " ($savedCount)"
            }
            Surface(
                onClick = { onSelect(choice) },
                shape = HearthShapes.pill,
                color = if (chosen) mood.accent.copy(alpha = .16f) else HearthColors.surface1,
                border = BorderStroke(1.dp, if (chosen) mood.accent else HearthColors.line),
                modifier = Modifier.heightIn(min = 44.dp)
                    .hearthTag("agentic.category.${choice.name.lowercase()}").semantics { selected = chosen },
            ) {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(label, style = HearthType.label,
                        color = if (chosen) HearthColors.textPrimary else HearthColors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun AgenticPipelineCard(
    card: AgenticWorkflowCardModel,
    mood: AgenticMood,
    pinned: Boolean,
    language: AppLanguage,
    launchLabel: String,
    onTogglePin: () -> Unit,
    onRun: () -> Unit,
    onInspect: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val accent = cardEffectiveAccent(card, mood)
    Surface(
        shape = HearthShapes.card,
        color = HearthColors.surface1,
        border = BorderStroke(1.dp, if (pinned) accent else HearthColors.line),
        modifier = Modifier.fillMaxWidth().hearthTag(hearthSafeTag("agentic.pipeline", card.id)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).clickable(onClick = onInspect),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AgenticMediaKindPill(card.kind, language)
                    Text(card.title, style = HearthType.headline, color = HearthColors.textPrimary)
                    Text(
                        card.nodes.joinToString(" · ") { it.title },
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AgenticPinButton(
                    pinned, accent,
                    if (pinned) tr("Unpin workflow", "إلغاء التثبيت", "取消置顶")
                    else tr("Pin workflow", "تثبيت سير العمل", "置顶工作流"),
                    onTogglePin,
                )
            }
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthButton(
                    tr("Details", "تفاصيل", "详情"), onInspect,
                    Modifier.weight(1f).hearthTag(hearthSafeTag("agentic.inspect", card.id)),
                    variant = HearthButtonVariant.Quiet, compact = true,
                )
                HearthButton(
                    launchLabel, onRun, Modifier.weight(1f).hearthTag(hearthSafeTag("agentic.run", card.id)),
                    variant = HearthButtonVariant.Secondary, compact = true,
                )
            }
        }
    }
}

@Composable
private fun AgenticShowcaseCard(
    card: AgenticWorkflowCardModel,
    mood: AgenticMood,
    pinned: Boolean,
    liveMotion: Boolean,
    language: AppLanguage,
    launchLabel: String,
    onTogglePin: () -> Unit,
    onRun: () -> Unit,
    onInspect: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val effectiveAccent = cardEffectiveAccent(card, mood)
    val effectiveSecondary = cardEffectiveSecondary(card, mood)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.985f)
    val shape = HearthShapes.card

    Surface(
        onClick = onInspect,
        interactionSource = interaction,
        shape = shape,
        color = HearthColors.surface1.copy(alpha = 0.95f),
        border = BorderStroke(
            width = if (pinned) 1.5.dp else 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    effectiveAccent.copy(alpha = if (pinned) 0.78f else 0.48f),
                    effectiveSecondary.copy(alpha = 0.28f),
                    HearthColors.line.copy(alpha = 0.40f),
                )
            ),
        ),
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .hearthTag(hearthSafeTag("agentic.showcase", card.id)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Top 200.dp Live Visual Stage
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            ) {
                AgenticArtworkCanvas(
                    style = card.artwork,
                    accent = effectiveAccent,
                    secondaryAccent = effectiveSecondary,
                    animate = liveMotion,
                    modifier = Modifier.fillMaxSize(),
                )
                // Smooth bottom scrim
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to HearthColors.background.copy(alpha = 0.16f),
                                0.48f to Color.Transparent,
                                1f to HearthColors.surface1.copy(alpha = 0.96f),
                            )
                        )
                )

                // Top-left frosted highlight badge
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .background(HearthColors.background.copy(alpha = 0.76f), HearthShapes.pill)
                        .border(1.dp, effectiveAccent.copy(alpha = 0.46f), HearthShapes.pill)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).background(effectiveAccent, CircleShape))
                    Text(
                        card.highlightChip,
                        style = HearthType.clipLabel.copy(fontWeight = FontWeight.SemiBold),
                        color = HearthColors.textPrimary,
                    )
                }

                // Top-right Media badge + Pin star button
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgenticMediaKindPill(card.kind, language)
                    AgenticPinButton(
                        pinned = pinned,
                        accent = effectiveAccent,
                        label =
                            if (pinned) tr("Unpin workflow", "إلغاء التثبيت", "取消置顶")
                            else tr("Pin workflow", "تثبيت سير العمل", "置顶工作流"),
                        onClick = onTogglePin,
                    )
                }

                // Bottom-left mono engine badge over dark bottom scrim
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .background(HearthColors.background.copy(alpha = 0.72f), HearthShapes.pill)
                        .border(1.dp, HearthColors.line.copy(alpha = 0.55f), HearthShapes.pill)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        card.engineBadge,
                        style = HearthType.numeric.copy(fontSize = 11.sp),
                        color = HearthColors.textPrimary.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Card Body
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        card.title,
                        style = HearthType.title.copy(fontWeight = FontWeight.Bold),
                        color = HearthColors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        card.tagline,
                        style = HearthType.body.copy(fontSize = 14.sp, lineHeight = 20.sp),
                        color = HearthColors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Horizontal Step Flow Pills
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    card.nodes.forEachIndexed { idx, node ->
                        if (idx > 0) {
                            HearthIcon(
                                HearthIconName.Forward,
                                null,
                                Modifier.size(12.dp),
                                HearthColors.textTertiary,
                            )
                        }
                        Box(
                            Modifier
                                .background(effectiveAccent.copy(alpha = 0.12f), HearthShapes.pill)
                                .border(1.dp, effectiveAccent.copy(alpha = 0.30f), HearthShapes.pill)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                "${idx + 1}. ${node.title}",
                                style = HearthType.clipLabel,
                                color = HearthColors.textPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Clean Action Row: Glowing Run Workflow + Inspect Flow
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlowingAccentCta(
                        label = launchLabel,
                        icon = HearthIconName.Play,
                        accent = effectiveAccent,
                        secondaryAccent = effectiveSecondary,
                        onClick = onRun,
                        modifier = Modifier.weight(1.15f).hearthTag(hearthSafeTag("agentic.run", card.id)),
                    )
                    HearthButton(
                        label = tr("Details", "تفاصيل", "详情"),
                        onClick = onInspect,
                        modifier = Modifier.weight(0.95f).hearthTag(hearthSafeTag("agentic.inspect", card.id)),
                        icon = HearthIconName.Pipeline,
                        variant = HearthButtonVariant.Secondary,
                        compact = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgenticGridTile(
    card: AgenticWorkflowCardModel,
    mood: AgenticMood,
    pinned: Boolean,
    liveMotion: Boolean,
    language: AppLanguage,
    onTogglePin: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val effectiveAccent = cardEffectiveAccent(card, mood)
    val effectiveSecondary = cardEffectiveSecondary(card, mood)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.97f)
    val shape = RoundedCornerShape(20.dp)

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = HearthColors.surface1.copy(alpha = 0.94f),
        border = BorderStroke(
            width = if (pinned) 1.5.dp else 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    effectiveAccent.copy(alpha = if (pinned) 0.78f else 0.45f),
                    effectiveSecondary.copy(alpha = 0.25f),
                    HearthColors.line.copy(alpha = 0.35f),
                )
            ),
        ),
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .hearthTag(hearthSafeTag("agentic.grid", card.id)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(116.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            ) {
                AgenticArtworkCanvas(
                    style = card.artwork,
                    accent = effectiveAccent,
                    secondaryAccent = effectiveSecondary,
                    animate = liveMotion,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.55f to Color.Transparent,
                                1f to HearthColors.surface1.copy(alpha = 0.95f),
                            )
                        )
                )

                // Top-left media icon pill
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(HearthColors.background.copy(alpha = 0.74f), CircleShape)
                        .padding(6.dp)
                ) {
                    HearthIcon(
                        if (card.kind == MediaProjectKind.PHOTO) HearthIconName.Photo else HearthIconName.Video,
                        null,
                        Modifier.size(13.dp),
                        if (card.kind == MediaProjectKind.PHOTO) HearthColors.photo else HearthColors.video,
                    )
                }

                // Top-right floating Pin star
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    AgenticPinButton(
                        pinned = pinned,
                        accent = effectiveAccent,
                        label =
                            if (pinned) tr("Unpin workflow", "إلغاء التثبيت", "取消置顶")
                            else tr("Pin workflow", "تثبيت سير العمل", "置顶工作流"),
                        onClick = onTogglePin,
                    )
                }

                // Bottom-left step count pill
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(HearthColors.background.copy(alpha = 0.78f), HearthShapes.pill)
                        .border(1.dp, effectiveAccent.copy(alpha = 0.45f), HearthShapes.pill)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        tr("${card.recipe.steps.size} steps", "${card.recipe.steps.size} خطوات", "${card.recipe.steps.size} 步"),
                        style = HearthType.numeric.copy(fontSize = 10.5.sp),
                        color = effectiveAccent,
                    )
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    card.title,
                    style = HearthType.label.copy(fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
                    color = HearthColors.textPrimary,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    card.highlightChip,
                    style = HearthType.clipLabel,
                    color = effectiveAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AgenticViewSettingsSheet(
    language: AppLanguage,
    viewMode: AgenticViewMode,
    mood: AgenticMood,
    cinemaMode: Boolean,
    liveMotion: Boolean,
    svgServerConfigured: Boolean,
    svgServerLabel: String,
    layerGenConfigured: Boolean,
    layerGenLabel: String,
    onSelectViewMode: (AgenticViewMode) -> Unit,
    onSelectMood: (AgenticMood) -> Unit,
    onToggleCinema: (Boolean) -> Unit,
    onToggleLiveMotion: (Boolean) -> Unit,
    onOpenAiModels: () -> Unit,
    onDismiss: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val haptic = LocalHapticFeedback.current
    HearthSheet(
        title = tr("Studio View & Mood", "مظهر ومزاج الاستوديو", "工作室视图与氛围"),
        onDismissRequest = onDismiss,
        closeLabel = tr("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).hearthTag("agentic.settings.sheet"),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Layout View selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("Layout View", "تخطيط العرض", "布局视图"),
                    style = HearthType.label,
                    color = HearthColors.textSecondary,
                )
                val modes = listOf(
                    Triple(AgenticViewMode.SHOWCASE, tr("Showcase", "عرض البطاقات", "展台大图"), HearthIconName.Sparkles),
                    Triple(AgenticViewMode.PIPELINE, tr("List", "قائمة", "列表"), HearthIconName.Pipeline),
                    Triple(AgenticViewMode.GRID, tr("Grid", "شبكة بينتو", "便当网格"), HearthIconName.Grid),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    modes.forEach { (mode, label, icon) ->
                        val chosen = mode == viewMode
                        Surface(
                            onClick = {
                                haptic.hearthTick()
                                onSelectViewMode(mode)
                            },
                            shape = HearthShapes.field,
                            color = if (chosen) mood.accent.copy(alpha = 0.18f) else HearthColors.surface1,
                            border = BorderStroke(1.dp, if (chosen) mood.accent else HearthColors.line.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                HearthIcon(
                                    icon,
                                    null,
                                    Modifier.size(20.dp),
                                    if (chosen) mood.accent else HearthColors.textSecondary,
                                )
                                Text(
                                    label,
                                    style = HearthType.clipLabel.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (chosen) HearthColors.textPrimary else HearthColors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Accent color selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("Accent color", "لون التمييز", "强调色"),
                    style = HearthType.label,
                    color = HearthColors.textSecondary,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgenticMood.entries.chunked(2).forEach { pair ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { candidate ->
                                val chosen = candidate == mood
                                Surface(
                                    onClick = {
                                        haptic.hearthTick()
                                        onSelectMood(candidate)
                                    },
                                    shape = HearthShapes.field,
                                    color = if (chosen) candidate.accent.copy(alpha = 0.16f) else HearthColors.surface1,
                                    border = BorderStroke(
                                        if (chosen) 1.5.dp else 1.dp,
                                        if (chosen) candidate.accent else HearthColors.line.copy(alpha = 0.6f),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier
                                                .size(20.dp)
                                                .background(
                                                    Brush.linearGradient(listOf(candidate.accent, candidate.secondary)),
                                                    CircleShape,
                                                )
                                        )
                                        Text(
                                            moodDisplayName(candidate, language),
                                            style = HearthType.label,
                                            color = if (chosen) HearthColors.textPrimary else HearthColors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Toggles panel
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface1)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.6f), HearthShapes.field)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthToggle(
                    label = tr("Hide tips", "إخفاء التلميحات", "隐藏提示"),
                    checked = cinemaMode,
                    onCheckedChange = {
                        haptic.hearthTick()
                        onToggleCinema(it)
                    },
                )
                Text(
                    tr(
                        "Hide suggested messages below the text box.",
                        "إخفاء الرسائل المقترحة أسفل حقل الكتابة.",
                        "隐藏输入框下方的建议消息。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textTertiary,
                )
                Spacer(Modifier.height(4.dp))
                HearthToggle(
                    label = tr("Live Card Motion", "الحركة الحية للبطاقات", "卡片实时动效"),
                    checked = liveMotion,
                    onCheckedChange = {
                        haptic.hearthTick()
                        onToggleLiveMotion(it)
                    },
                )
            }

            // Shortcut to AI Models & Unlimited-SVG Server
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.surface1)
                    .border(1.dp, mood.accent.copy(alpha = 0.35f), HearthShapes.field)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(
                                if (svgServerConfigured) HearthColors.success else HearthColors.warning,
                                CircleShape,
                            )
                    )
                    Text(
                        if (svgServerConfigured) {
                            tr(
                                "Unlimited-SVG Ready${if (svgServerLabel.isNotBlank()) " · $svgServerLabel" else ""}",
                                "Unlimited-SVG جاهز${if (svgServerLabel.isNotBlank()) " · $svgServerLabel" else ""}",
                                "Unlimited-SVG 已就绪${if (svgServerLabel.isNotBlank()) " · $svgServerLabel" else ""}",
                            )
                        } else {
                            tr("Unlimited-SVG needs setup", "نموذج Unlimited-SVG (JNI) غير مثبّت بعد", "尚未安装 Unlimited-SVG（端侧 JNI）")
                        },
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(
                                if (layerGenConfigured) HearthColors.success else HearthColors.textTertiary,
                                CircleShape,
                            )
                    )
                    Text(
                        if (layerGenConfigured) {
                            tr(
                                "LayerGen Ready${if (layerGenLabel.isNotBlank()) " · $layerGenLabel" else ""}",
                                "LayerGen جاهز${if (layerGenLabel.isNotBlank()) " · $layerGenLabel" else ""}",
                                "LayerGen 已就绪${if (layerGenLabel.isNotBlank()) " · $layerGenLabel" else ""}",
                            )
                        } else {
                            tr("LayerGen Server · Not Connected", "خادم LayerGen · غير متصل", "LayerGen 服务器 · 未连接")
                        },
                        style = HearthType.caption,
                        color = if (layerGenConfigured) HearthColors.textPrimary else HearthColors.textSecondary,
                    )
                }
                HearthButton(
                    label = tr("AI models", "نماذج الذكاء و Unlimited-SVG (JNI)", "AI 模型与 Unlimited-SVG（JNI）"),
                    onClick = onOpenAiModels,
                    modifier = Modifier.fillMaxWidth().hearthTag("agentic.settings.ai_models"),
                    icon = HearthIconName.Vectorize,
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun AgenticInspectSheet(
    card: AgenticWorkflowCardModel,
    mood: AgenticMood,
    language: AppLanguage,
    mode: WorkflowLaunch,
    onRun: () -> Unit,
    onRemix: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    var confirmDelete by rememberSaveable(card.id) { mutableStateOf(false) }
    HearthSheet(
        title = tr("Workflow details", "تفاصيل سير العمل", "工作流详情"),
        onDismissRequest = onDismiss,
        closeLabel = tr("Close", "إغلاق", "关闭"),
        height = HearthSheetHeight.Full,
        footer = {
            HearthButton(
                mode.label(language), onRun, Modifier.fillMaxWidth().hearthTag("agentic.inspect.run"),
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).hearthTag("agentic.inspect.sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(card.title, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(card.tagline, style = HearthType.body, color = HearthColors.textSecondary)
            if (mode == WorkflowLaunch.REPAIR) {
                Text(
                    tr(
                        "Use SVG on its own or with one compatible layer effect. Edit this workflow to remove incompatible steps.",
                        "استخدم SVG بمفرده أو مع تأثير طبقة متوافق واحد. عدّل مسار العمل لإزالة الخطوات غير المتوافقة.",
                        "SVG 可单独使用或搭配一种兼容的图层效果。请编辑工作流，移除不兼容的步骤。",
                    ),
                    style = HearthType.body, color = HearthColors.warning,
                )
            }
            card.nodes.forEachIndexed { index, node ->
                Row(
                    Modifier.fillMaxWidth().background(HearthColors.surface1, HearthShapes.field).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HearthIcon(node.icon, null, Modifier.size(20.dp), cardEffectiveAccent(card, mood))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${index + 1}. ${node.title}", style = HearthType.label, color = HearthColors.textPrimary)
                        Text(node.subtitle, style = HearthType.caption, color = HearthColors.textSecondary)
                    }
                }
            }
            if (card.savedRecipeId != null && mode != WorkflowLaunch.REPAIR) {
                HearthButton(
                    tr("Edit workflow", "تعديل سير العمل", "编辑工作流"), onEdit,
                    Modifier.fillMaxWidth().hearthTag("agentic.inspect.edit"),
                    icon = HearthIconName.Adjust, variant = HearthButtonVariant.Secondary,
                )
            }
            HearthButton(
                if (card.isCustom) tr("Make a copy", "إنشاء نسخة", "创建副本")
                else tr("Customize", "تخصيص", "自定义"),
                onRemix, Modifier.fillMaxWidth().hearthTag("agentic.inspect.remix"),
                icon = HearthIconName.Copy, variant = HearthButtonVariant.Secondary,
            )
            if (card.savedRecipeId != null) {
                HearthButton(
                    tr("Delete workflow", "حذف سير العمل", "删除工作流"), { confirmDelete = true },
                    Modifier.fillMaxWidth().hearthTag("agentic.inspect.delete"),
                    icon = HearthIconName.Delete, variant = HearthButtonVariant.Danger,
                )
            }
        }
    }
    if (confirmDelete && card.savedRecipeId != null) {
        StudioDeleteDialog(card.title, StudioStrings(language), language, onDelete, { confirmDelete = false })
    }
}

@Composable
private fun AgenticProjectPicker(
    state: AgenticStudioUiState,
    card: AgenticWorkflowCardModel?,
    onSelect: ((String) -> Unit)?,
    onAction: (AgenticStudioAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val language = state.language
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    var query by rememberSaveable(card?.id) { mutableStateOf("") }
    val compatible = remember(state.targetProjects, card?.kind) {
        state.targetProjects.projectChoices(card?.kind, "")
    }
    val projects = remember(compatible, query) { compatible.projectChoices(null, query) }
    val mode = card?.launchMode(state.svgServerConfigured)
    val vector = mode == WorkflowLaunch.VECTOR
    val tag = when {
        onSelect != null -> "agentic.ask"
        card == null -> "agentic.chat"
        else -> "agentic.run"
    }
    HearthSheet(
        title = if (card == null && onSelect == null) tr("Project chat", "محادثة المشروع", "项目对话")
            else tr("Choose a project", "اختر مشروعًا", "选择项目"),
        onDismissRequest = onDismiss,
        closeLabel = tr("Close", "إغلاق", "关闭"),
        height = if (compatible.isEmpty()) HearthSheetHeight.Half else HearthSheetHeight.Full,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).hearthTag("$tag.sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (card != null) Text(card.title, style = HearthType.headline, color = HearthColors.textPrimary)
            if (mode == WorkflowLaunch.REPAIR) {
                Text(
                    tr("Edit this workflow to fix incompatible steps.", "عدّل المسار لتصحيح الخطوات غير المتوافقة.", "请编辑工作流以修正不兼容的步骤。"),
                    color = HearthColors.warning,
                )
                return@Column
            }
            if (mode == WorkflowLaunch.SETUP) {
                HearthButton(mode.label(language), { onAction(AgenticStudioAction.OpenAiModels) })
                return@Column
            }
            if (vector && state.svgServerLabel.isNotBlank()) {
                Text(
                    "Unlimited-SVG · ${state.svgServerLabel}",
                    style = HearthType.label, color = HearthColors.textPrimary,
                )
            }
            Text(
                when {
                    onSelect != null -> tr(
                        "Select a project for your message.",
                        "اختر مشروعًا لرسالتك.",
                        "选择此消息对应的项目。",
                    )
                    card == null -> tr(
                        "Import media or choose an existing project to open its chat.",
                        "استورد وسائط أو اختر مشروعًا لفتح محادثته.",
                        "导入媒体或选择已有项目，打开项目对话。",
                    )
                    vector -> tr(
                        "Choosing a project starts tracing with Unlimited-SVG and saves a new layer automatically.",
                        "عند اختيار مشروع يبدأ التحويل باستخدام Unlimited-SVG وتُحفظ طبقة جديدة تلقائيًا.",
                        "选择项目后，Unlimited-SVG 将开始描摹并自动保存新图层。",
                    )
                    else -> tr(
                        "Review the edits in chat before applying them.",
                        "راجع التعديلات في المحادثة قبل تطبيقها.",
                        "先在对话中检查编辑效果，再决定是否应用。",
                    )
                },
                style = HearthType.body, color = if (vector) HearthColors.warning else HearthColors.textSecondary,
            )
            for (kind in MediaProjectKind.entries) {
                if (onSelect != null || (card != null && kind != card.kind)) continue
                val photo = kind == MediaProjectKind.PHOTO
                val importTag = if (card == null) "$tag.import_${kind.name.lowercase()}" else "$tag.import_new"
                HearthButton(
                    when {
                        vector -> tr("Import photo and add layer", "استيراد صورة وإضافة طبقة", "导入照片并添加图层")
                        photo -> tr("Import photo", "استيراد صورة", "导入照片")
                        else -> tr("Import video", "استيراد فيديو", "导入视频")
                    },
                    {
                        onAction(
                            if (card == null) AgenticStudioAction.ImportChat(photo)
                            else AgenticStudioAction.ImportAndRun(photo, card.title, card.recipe)
                        )
                    },
                    Modifier.fillMaxWidth().hearthTag(importTag),
                    icon = if (photo) HearthIconName.Photo else HearthIconName.Video,
                    variant = HearthButtonVariant.Secondary,
                )
            }
            if (compatible.isNotEmpty()) {
                AgenticSearch(
                    query, { query = it }, language,
                    tr("Find a project", "البحث عن مشروع", "搜索项目"), "$tag.search",
                )
            }
            if (projects.isEmpty()) {
                Text(
                    if (compatible.isEmpty()) tr(
                        "No matching projects yet. Import media to get started.",
                        "لا توجد مشاريع مطابقة بعد. استورد الوسائط للبدء.",
                        "暂无匹配项目，请先导入媒体。",
                    ) else tr("No matching projects.", "لا توجد مشاريع مطابقة.", "没有匹配的项目。"),
                    style = HearthType.caption, color = HearthColors.textSecondary,
                )
            }
            projects.forEach { project ->
                Surface(
                    onClick = {
                        if (onSelect != null) onSelect(project.id)
                        else onAction(
                            if (card == null) AgenticStudioAction.OpenChat(project.id)
                            else AgenticStudioAction.RunOnProject(project.id, card.title, card.recipe)
                        )
                    },
                    shape = HearthShapes.field,
                    color = HearthColors.surface1,
                    border = BorderStroke(1.dp, HearthColors.line),
                    modifier = Modifier.fillMaxWidth().hearthTag(hearthSafeTag("$tag.project", project.id)),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(
                            if (project.photo) HearthIconName.Photo else HearthIconName.Video,
                            if (project.photo) tr("Photo", "صورة", "照片") else tr("Video", "فيديو", "视频"),
                            Modifier.size(20.dp),
                            if (project.photo) HearthColors.photo else HearthColors.video,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(project.title, style = HearthType.label, color = HearthColors.textPrimary)
                            if (project.updatedLabel.isNotBlank()) {
                                Text(project.updatedLabel, style = HearthType.caption, color = HearthColors.textSecondary)
                            }
                        }
                        Text(
                            when {
                                onSelect != null -> tr("Select", "اختيار", "选择")
                                card == null -> tr("Chat", "محادثة", "对话")
                                vector -> tr("Add layer", "إضافة طبقة", "添加图层")
                                else -> tr("Preview", "معاينة", "预览")
                            },
                            style = HearthType.label, color = HearthColors.ember,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlowingAccentCta(
    label: String,
    icon: HearthIconName,
    accent: Color,
    secondaryAccent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed, pressedScale = 0.965f)

    Surface(
        onClick = {
            haptic.hearthConfirm()
            onClick()
        },
        interactionSource = interaction,
        shape = HearthShapes.pill,
        color = Color.Transparent,
        border = BorderStroke(1.dp, HearthColors.textPrimary.copy(alpha = 0.18f)),
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .heightIn(min = 44.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(listOf(accent, secondaryAccent)),
                    HearthShapes.pill,
                )
                .padding(horizontal = 16.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthIcon(icon, null, Modifier.size(17.dp), HearthColors.onEmber)
            Text(
                label,
                style = HearthType.label.copy(fontWeight = FontWeight.Bold),
                color = HearthColors.onEmber,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AgenticMediaKindPill(kind: MediaProjectKind, language: AppLanguage) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val isPhoto = kind == MediaProjectKind.PHOTO
    val tint = if (isPhoto) HearthColors.photo else HearthColors.video
    Row(
        Modifier
            .background(HearthColors.background.copy(alpha = 0.78f), HearthShapes.pill)
            .border(1.dp, tint.copy(alpha = 0.42f), HearthShapes.pill)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIcon(
            if (isPhoto) HearthIconName.Photo else HearthIconName.Video,
            null,
            Modifier.size(13.dp),
            tint,
        )
        Text(
            if (isPhoto) tr("Photo", "صورة", "照片") else tr("Video", "فيديو", "视频"),
            style = HearthType.clipLabel.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
        )
    }
}

@Composable
private fun AgenticPinButton(
    pinned: Boolean,
    accent: Color,
    label: String,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        if (pinned) 1.12f else 1f,
        animationSpec = hearthSnappySpring(),
        label = "pin star scale",
    )
    val bg by animateColorAsState(
        if (pinned) accent.copy(alpha = 0.28f) else HearthColors.background.copy(alpha = 0.72f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "pin bg",
    )
    val tint by animateColorAsState(
        if (pinned) Color(0xFFF5C451) else HearthColors.textPrimary.copy(alpha = 0.85f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "pin tint",
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, if (pinned) Color(0xFFF5C451).copy(alpha = 0.75f) else HearthColors.line.copy(alpha = 0.5f)),
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Box(
            Modifier.size(36.dp),
            contentAlignment = Alignment.Center,
        ) {
            HearthIcon(
                HearthIconName.Pin,
                label,
                Modifier
                    .size(17.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                tint,
            )
        }
    }
}

@Composable
private fun AgenticBottomBar(
    language: AppLanguage,
    onAction: (AgenticStudioAction) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    val items = listOf(
        HearthNavItem("home", tr("Home", "الرئيسية", "首页"), HearthIconName.Home),
        HearthNavItem("agents", tr("Agents", "الوكلاء", "智能体"), HearthIconName.Sparkles),
        HearthNavItem("library", tr("Library", "المكتبة", "媒体库"), HearthIconName.Library),
        HearthNavItem("jobs", tr("Jobs", "المهام", "任务"), HearthIconName.Jobs),
    )
    HearthBottomNav(
        items = items,
        selectedId = "agents",
        onSelect = { id ->
            when (id) {
                "home" -> onAction(AgenticStudioAction.Home)
                "library" -> onAction(AgenticStudioAction.Library)
                "jobs" -> onAction(AgenticStudioAction.Jobs)
                else -> Unit
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun cardEffectiveAccent(card: AgenticWorkflowCardModel, mood: AgenticMood): Color =
    if (mood == AgenticMood.EMBER && !card.isCustom) card.accent
    else lerp(card.accent, mood.accent, 0.72f)

private fun cardEffectiveSecondary(card: AgenticWorkflowCardModel, mood: AgenticMood): Color =
    if (mood == AgenticMood.EMBER && !card.isCustom) card.secondaryAccent
    else lerp(card.secondaryAccent, mood.secondary, 0.72f)

private fun moodDisplayName(mood: AgenticMood, language: AppLanguage): String {
    fun tr(en: String, ar: String, zh: String) = agenticText(language, en, ar, zh)
    return when (mood) {
        AgenticMood.EMBER -> tr("Ember Studio", "استوديو الجمر", "熔岩工作室")
        AgenticMood.GOLD -> tr("Obsidian Gold", "الذهب الداكن", "黑曜鎏金")
        AgenticMood.CYAN -> tr("Electric Cyan", "سيان كهربائي", "电光青蓝")
        AgenticMood.AMETHYST -> tr("Royal Amethyst", "جمشت ملكي", "皇家紫晶")
    }
}
