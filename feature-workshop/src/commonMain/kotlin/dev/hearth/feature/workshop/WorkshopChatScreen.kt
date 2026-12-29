package dev.hearth.feature.workshop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.automation.*
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.ui.*
import kotlinx.coroutines.launch

/** Project chat with a stable, bottom-anchored transcript. Each card travels with its message. */
@Composable
fun WorkshopChatScreen(
    state: WorkshopUiState,
    editor: WorkshopEditorUi,
    onBack: () -> Unit,
    onSetup: () -> Unit,
    onPickModel: () -> Unit,
    onUseLocalImage: (Boolean) -> Unit,
    onSend: (String) -> Boolean,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onAddRecipe: () -> Unit,
    onLaunch: () -> Unit,
    onProductDemo: (String) -> Unit,
    onUseTemplate: (String, CraftEditRecipe) -> Unit,
    onOpenLibrary: () -> Unit,
    onSaveRecipe: (String, CraftEditRecipe) -> Unit,
    onCardAction: (Long, Int, WorkshopAction) -> Boolean,
    modifier: Modifier = Modifier,
    review: (@Composable () -> Unit)? = null,
    recipePreview: WorkshopRecipePreview? = null,
    onFilmLooks: (() -> Unit)? = null,
    onVideoEdits: (() -> Unit)? = null,
) {
    fun tr(en: String, ar: String, zh: String) = editor.language.workshopText(en, ar, zh)
    var draft by rememberSaveable(state.projectId) { mutableStateOf("") }
    val intro = state.messages.isEmpty() && !state.loading && review == null
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val newest = state.messages.lastOrNull()
    val appliedCards =
        remember(state.messages) {
            state.messages
                .mapNotNull { line ->
                    val applied = line.applied ?: return@mapNotNull null
                    val origin = applied.cardMessageId ?: return@mapNotNull null
                    val index = applied.cardIndex ?: return@mapNotNull null
                    (origin to index) to line.id
                }
                .toMap()
        }
    val atNewest by remember {
        derivedStateOf {
            list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= 48
        }
    }
    // A retried card can belong to an older turn. Keep its Apply and Discard actions in reach.
    LaunchedEffect(newest?.id, state.liveReviewId, state.liveCardIndex) {
        val anchor = state.liveReviewId
        val reviewIndex = if (anchor == null) -1 else state.messages.indexOfLast { it.id == anchor }
        if (reviewIndex >= 0) {
            list.scrollToItem(state.messages.lastIndex - reviewIndex)
        } else if (newest != null &&
            (atNewest || newest.author == WorkshopAuthor.USER ||
                newest.applied != null || newest.interactiveCards.isNotEmpty())
        ) {
            list.scrollToItem(0)
        }
    }
    val active = state.cloudWorking || editor.status != null || state.loading
    val cloudMode = state.provider.isCloud
    val ready = !active
    val cloudModel = state.cloudModel?.takeIf { cloudMode && it.provider == state.provider && editor.cloudConfigured }
    val prompts = remember(editor, cloudModel) {
        if (cloudModel?.genUi == false) emptyList()
        else editor.projectPrompts(cloudTools = cloudModel != null)
    }
    val status =
        when {
            state.cloudWorking -> state.cloudProgress(editor.language)
            state.loading -> tr("Opening chat", "جارٍ فتح المحادثة", "正在打开对话")
            else -> editor.status
        }
    HearthScaffold(
        modifier.hearthTag("screen.craft.workshop").imePadding(),
        topBar = {
            HearthTopBar(
                if (editor.photo) tr("Photo chat", "محادثة الصور", "照片对话")
                else tr("Timeline chat", "محادثة الخط الزمني", "时间线对话"),
                editor.targetLabel?.takeIf { it.isNotBlank() } ?: editor.name,
                onBack,
                tr("Back to editor", "العودة إلى المحرر", "返回编辑器"),
                actions =
                    listOf(
                        HearthAction(
                            "add-card",
                            tr("New edit card", "بطاقة تعديل جديدة", "新建编辑卡片"),
                            HearthIconName.Add,
                            onAddRecipe,
                            enabled = ready,
                        ),
                        HearthAction(
                            "recipes",
                            tr("Saved recipes", "الوصفات المحفوظة", "已保存的配方"),
                            HearthIconName.Library,
                            onOpenLibrary,
                            enabled = ready,
                        ),
                        HearthAction(
                            "ai-models",
                            tr("AI models", "نماذج الذكاء الاصطناعي", "AI 模型"),
                            HearthIconName.Settings,
                            onSetup,
                            enabled = ready,
                        ),
                    ),
            )
            if (!editor.photo && !active && !imeOpen && state.liveReviewId == null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onVideoEdits != null) HearthButton(
                        tr("Edit tools", "أدوات التحرير", "编辑工具"), onVideoEdits,
                        Modifier.hearthTag("workshop.video.tools"), enabled = ready,
                        icon = HearthIconName.Sparkles, compact = true, variant = HearthButtonVariant.Secondary,
                    )
                    if (onFilmLooks != null) HearthButton(
                        tr("Film looks", "مظاهر الفيلم", "胶片风格"), onFilmLooks,
                        Modifier.hearthTag("workshop.film.looks"), enabled = ready,
                        icon = HearthIconName.Filter, compact = true, variant = HearthButtonVariant.Secondary,
                    )
                    HearthButton(
                        tr("Product demo", "عرض المنتج", "产品演示"), { onProductDemo(draft) },
                        Modifier.hearthTag("workshop.demo"), enabled = ready,
                        icon = HearthIconName.Sparkles, compact = true, variant = HearthButtonVariant.Secondary,
                    )
                    HearthButton(
                        tr("Launch titles", "عناوين الإطلاق", "发布标题"), onLaunch,
                        Modifier.hearthTag("workshop.brag"), compact = true, variant = HearthButtonVariant.Quiet,
                    )
                }
            }
            AnimatedVisibility(
                visible = status != null,
                enter = expandVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                    fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
                exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) +
                    fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
            ) {
                status?.let {
                    HearthProgress(
                        it,
                        null,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            listOfNotNull(editor.error, state.storageError).forEach { problem ->
                Text(
                    problem,
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    style = HearthType.caption,
                    color = HearthColors.warning,
                )
            }
        },
        bottomBar = {
            state.cloudError
                ?.takeIf { cloudMode }
                ?.let { problem ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            problem,
                            Modifier.weight(1f),
                            style = HearthType.caption,
                            color = HearthColors.warning,
                        )
                        HearthButton(
                            tr("Retry", "أعِد المحاولة", "重试"),
                            onRetry,
                            variant = HearthButtonVariant.Quiet,
                            compact = true,
                            enabled = ready && editor.cloudConfigured,
                        )
                    }
                }
            WorkshopComposer(
                draft,
                { draft = it.take(WorkshopCards.MAX_PROMPT) },
                state.provider,
                state.cloudModel,
                onPickModel,
                onUseLocalImage,
                editor,
                ready,
                state.canSend(editor, draft),
                onSend = {
                    if (onSend(draft.trim())) {
                        draft = ""
                        focus.clearFocus()
                    }
                },
                onStop,
                onSetup,
                showPrompts = !imeOpen && state.liveReviewId == null && state.cloudError == null,
                onOpenLibrary = onOpenLibrary,
                projectPrompts = prompts,
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize().hearthTag("workshop.transcript"),
                state = list,
                // An empty chat is a long list of starters. It must open at the top.
                reverseLayout = !intro,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement =
                    Arrangement.spacedBy(
                        10.dp,
                        if (state.messages.isEmpty()) Alignment.Top else Alignment.Bottom,
                    ),
            ) {
                if (review != null && state.liveReviewId == null)
                    item(key = "restored-review") { review() }
                items(state.messages.asReversed(), key = { it.id }) { message ->
                    Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkshopMessageBubble(message, editor)
                        message.applied?.let {
                            WorkshopHistoryCard(it, editor.language, onSaveRecipe)
                        }
                        val target = message.id == state.liveReviewId
                        val followUp = message.followUp
                        val paired = followUp != null && state.canReviewPair(message)
                        val cards = message.interactiveCards
                        val workflow = cards.firstOrNull() as? WorkshopCard.Workflow
                        val changed = target && workflow != null && workflow.recipe != state.liveRecipe
                        if (followUp != null) {
                            Text(
                                when {
                                    target && (!paired || changed) -> tr(
                                        "Only this edit will apply. You can request the next step again.",
                                        "سيُطبَّق هذا التعديل فقط. يمكنك طلب الخطوة التالية مجددًا.",
                                        "只会应用本次编辑。可重新请求下一步操作。",
                                    )
                                    !paired -> cards.first().title + " · " + followUp.title
                                    else -> tr("After Apply", "بعد التطبيق", "应用后") + " · " + followUp.title
                                },
                                Modifier.hearthTag("workshop.followup"),
                                style = HearthType.label,
                                color = if (paired && !changed) HearthColors.ember else HearthColors.textSecondary,
                            )
                        }
                        // A stale or completed pair is history. A live pair has just one review.
                        val actionable = when {
                            followUp == null -> cards
                            paired -> cards.take(1)
                            else -> emptyList()
                        }
                        actionable.forEachIndexed { index, card ->
                            key(index) {
                                val editing = target && state.liveCardIndex == index
                                val committed = appliedCards[message.id to index]
                                var expanded by
                                    rememberSaveable(committed) { mutableStateOf(false) }
                                if (
                                    card is WorkshopCard.Workflow &&
                                        committed != null &&
                                        !editing &&
                                        !expanded
                                ) {
                                    HearthButton(
                                        card.title,
                                        { expanded = true },
                                        icon = HearthIconName.ChevronDown,
                                        variant = HearthButtonVariant.Quiet,
                                        compact = true,
                                    )
                                } else {
                                    val preview =
                                        if (
                                            card is WorkshopCard.Workflow &&
                                                (editing || message.id == newest?.id)
                                        )
                                            recipePreview?.copy(
                                                active = editing,
                                                edited = recipePreview.edited.takeIf { editing },
                                                rendered = state.liveRecipe.takeIf { editing },
                                                canApply = recipePreview.canApply && editing,
                                                applyLabel = followUp?.takeUnless { changed }?.applyLabel(editor.language),
                                            )
                                        else null
                                    WorkshopGeneratedCard(
                                        card,
                                        editor.language,
                                        ready && (editor.nativeReady || card is WorkshopCard.Launch),
                                        ready && (editor.nativeReady || card is WorkshopCard.Launch) && editor.localConfigured,
                                        ready && cloudMode && editor.cloudConfigured,
                                        preview,
                                        onSaveRecipe,
                                        reviewingLaunch = editing && review != null,
                                    ) {
                                        focus.clearFocus()
                                        onCardAction(message.id, index, it)
                                    }
                                }
                            }
                        }
                        // A follow-up question can retire the pair while its preview is still
                        // open. Keep the editor's Apply and Discard controls accessible.
                        if (target && actionable.getOrNull(state.liveCardIndex ?: -1) !is WorkshopCard.Workflow)
                            review?.invoke()
                    }
                }
                if (intro)
                    item(key = "intro") {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val questionOnly = cloudModel?.genUi == false
                            Text(
                                if (questionOnly) tr("Ask for advice", "اطلب نصيحة", "咨询编辑建议")
                                else tr("What would you like to change?", "ماذا تريد أن تعدّل؟", "想改些什么？"),
                                style = HearthType.headline,
                                color = HearthColors.textPrimary,
                            )
                            Text(
                                when {
                                    questionOnly -> tr(
                                        "This model answers questions. Choose a model with tools for edit previews.",
                                        "هذا النموذج يجيب عن الأسئلة. اختر نموذجًا يدعم الأدوات لمعاينة التعديلات.",
                                        "当前模型可以回答问题。请选择支持工具的模型以预览编辑。",
                                    )
                                    cloudModel != null -> tr(
                                        "Tell ${state.provider.label} what to change and what to do next. You review the edit before applying it.",
                                        "أخبر ${state.provider.label} بما تريد تغييره وبالخطوة التالية. راجع التعديل قبل تطبيقه.",
                                        "告诉 ${state.provider.label} 要修改的内容和下一步操作。应用前可预览编辑。",
                                    )
                                    !cloudMode && editor.localConfigured -> tr(
                                        "Describe an edit for the current selection. Review the preview before applying it.",
                                        "صِف التعديل المطلوب للتحديد الحالي. راجع المعاينة قبل التطبيق.",
                                        "描述如何编辑当前选择。应用前可预览。",
                                    )
                                    else -> tr(
                                        "Try a quick request in English, or choose DeepSeek or OpenRouter for a conversation.",
                                        "جرّب طلبًا سريعًا بالإنجليزية أو اختر DeepSeek أو OpenRouter للمحادثة.",
                                        "尝试用英语提出简单请求，或选择 DeepSeek 或 OpenRouter 进行对话。",
                                    )
                                },
                                style = HearthType.body,
                                color = HearthColors.textSecondary,
                            )
                            if (ready && draft.isBlank()) prompts.firstOrNull()?.let { example ->
                                HearthButton(
                                    example.text, { draft = example.text },
                                    Modifier.fillMaxWidth().hearthTag("workshop.example"),
                                    icon = HearthIconName.Sparkles,
                                    variant = HearthButtonVariant.Secondary,
                                )
                            }
                            Text(
                                tr("Local templates", "قوالب محلية", "本地模板"),
                                Modifier.padding(top = 10.dp),
                                style = HearthType.label,
                                color = HearthColors.textSecondary,
                            )
                            WorkshopStarterTemplates(
                                if (editor.photo) MediaProjectKind.PHOTO
                                else MediaProjectKind.VIDEO,
                                editor.language,
                                { title, recipe ->
                                    focus.clearFocus()
                                    onUseTemplate(title, recipe)
                                },
                                enabled = ready && editor.nativeReady,
                                // SVG tracing creates a layer directly. This list promises a preview.
                                offered = CraftStarterTemplate.entries.filter { template ->
                                    template.recipe.steps.none { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }
                                }.map { it.id },
                            )
                        }
                    }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = !intro && !atNewest,
                modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + scaleIn(hearthSnappySpring(), initialScale = 0.8f),
                exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.8f),
            ) {
                HearthIconButton(
                    HearthIconName.ChevronDown,
                    tr("Latest message", "آخر رسالة", "最新消息"),
                    { scope.launch { list.animateScrollToItem(0) } },
                    Modifier.hearthTag("workshop.latest"),
                )
            }
        }
    }
}

@Composable
private fun WorkshopMessageBubble(message: WorkshopMessage, editor: WorkshopEditorUi) {
    val mine = message.author == WorkshopAuthor.USER
    if (message.text.isBlank()) {
        message.modelName
            ?.takeIf { message.interactiveCards.isNotEmpty() }
            ?.let {
                Text(it, style = HearthType.caption, color = HearthColors.textSecondary)
            }
        return
    }
    fun tr(en: String, ar: String, zh: String) = editor.language.workshopText(en, ar, zh)
    val source =
        when (message.author) {
            WorkshopAuthor.USER -> tr("You", "أنت", "你")
            WorkshopAuthor.HEARTH -> "Hearth"
            WorkshopAuthor.LOCAL_MODEL -> message.modelName ?: tr("On device", "على الجهاز", "本机")
            WorkshopAuthor.DEEPSEEK -> message.modelName ?: "DeepSeek"
            WorkshopAuthor.OPENROUTER -> message.modelName ?: "OpenRouter"
        }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp)
                .fillMaxWidth(if (mine) .87f else .95f)
                .background(
                    if (mine) HearthColors.ember.copy(alpha = .14f) else HearthColors.surface1,
                    HearthShapes.card,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                source,
                style = HearthType.caption,
                color = if (mine) HearthColors.ember else HearthColors.textSecondary,
            )
            if (message.text.isNotBlank())
                SelectionContainer {
                    Text(message.text, style = HearthType.body, color = HearthColors.textPrimary)
                }
        }
    }
}
