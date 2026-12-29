package com.sal7one.heartheditor

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.hearth.core.automation.VideoEditGroup
import dev.hearth.core.data.RecordRepository
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.feature.craft.CraftWorkspaceState
import dev.hearth.feature.craft.videoClipLabel
import dev.hearth.feature.craft.LocalFilmLookBrowser
import dev.hearth.core.automation.CraftFilmLook
import dev.hearth.feature.workshop.WorkshopChatScreen
import dev.hearth.feature.workshop.WorkshopEditorUi
import dev.hearth.feature.workshop.WorkshopRecipePreview
import dev.hearth.feature.workshop.applyLabel
import kotlinx.serialization.json.JsonObject

@Composable
internal fun CraftWorkshopChat(
    craft: CraftViewModel,
    project: CraftWorkspaceState,
    onSetup: () -> Unit,
    modifier: Modifier,
    recipes: RecordRepository<SavedCraftRecipe>?,
    onNotice: (String) -> Unit,
    openSpeedTools: Boolean = false,
) {
    val assistant by craft.assistant.collectAsState()
    val session by craft.workshopUi.collectAsState()
    val configured by craft.workshopCredentials.configured.collectAsState()
    var modelPicker by rememberSaveable { mutableStateOf(false) }
    var library by rememberSaveable { mutableStateOf(false) }
    // A shortcut from Cut enters the same reviewed tool flow as a chat edit.
    var videoEdits by remember(project.projectId) { mutableStateOf(openSpeedTools) }
    var initialGroup by remember(project.projectId) { mutableStateOf(if (openSpeedTools) VideoEditGroup.SPEED else null) }
    var saving by remember { mutableStateOf<RecipeSaveEntry?>(null) }
    fun tr(en: String, ar: String, zh: String) = aiText(assistant.language, en, ar, zh)
    val operation = assistant.operation
    val status =
        when (operation) {
            CraftAssistantOperation.PREPARING ->
                tr("Preparing the editor", "جارٍ إعداد المحرر", "正在准备编辑器")
            CraftAssistantOperation.RANKING ->
                if (assistant.reviewingResult)
                    tr("Comparing previews", "جارٍ مقارنة المعاينتين", "正在比较预览")
                else tr("Waiting for the local model", "في انتظار النموذج المحلي", "正在等待本地模型")
            CraftAssistantOperation.PREVIEWING ->
                tr("Rendering preview", "جارٍ عرض المعاينة", "正在渲染预览")
            CraftAssistantOperation.APPLYING ->
                tr("Saving enabled edits", "جارٍ حفظ التعديلات المفعّلة", "正在保存已启用编辑")
            CraftAssistantOperation.IDLE -> null
        }
    val reviewState =
        assistant.copy(
            lastApplied =
                assistant.lastApplied
                    .takeUnless { session.messages.any { it.applied != null } }
                    .orEmpty()
        )
    val hasReview =
        (assistant.selectedId != null && assistant.steps.isNotEmpty()) ||
            assistant.staleDraft.isNotEmpty() ||
            reviewState.lastApplied.isNotEmpty() ||
            assistant.planNotes.isNotEmpty() ||
            (assistant.abstained && assistant.candidates.isNotEmpty()) ||
            (!assistant.photo &&
                assistant.backend == CraftAssistantBackend.EMBEDDING_GEMMA &&
                assistant.videoTarget == null &&
                assistant.videoTargets.isNotEmpty())
    val vision = session.cloudModel?.takeIf { it.supportsVisualReview && it.provider in configured }
    val before = assistant.before
    val after = assistant.after
    val localConfigured =
        assistant.model != CraftAssistantModelStatus.MISSING && craft.canRankLooks(assistant.backend)
    val report = assistant.visualReview?.takeIf { it.backend == assistant.backend }
    val compare: (@Composable () -> Unit)? =
        when {
            before == null || after == null || !assistant.contextCurrent ||
                operation != CraftAssistantOperation.IDLE || session.cloudWorking || project.busy ||
                assistant.selectedId == null || assistant.previewCandidateId != assistant.selectedId ||
                assistant.steps.none { it.enabled } -> null
            !session.provider.isCloud && localConfigured && assistant.hasVisualTarget && !session.loading &&
                session.projectId == project.projectId && assistant.instruction.isNotBlank() &&
                (assistant.selectedId == assistant.suggestedId || report != null) -> {
                {
                    LocalPreviewReview(
                        report = report,
                        language = assistant.language,
                        photo = assistant.photo,
                        onCompare = { craft.reviewLocalPreview() },
                        onRefine = { stronger -> craft.reviewLocalPreview(stronger = stronger) },
                    )
                }
            }
            session.provider.isCloud && vision != null -> {
                {
                    key(vision, before, after) {
                        WorkshopVisualReview(craft.cloudWorkshop, vision, before, after, assistant.language, project.photo)
                    }
                }
            }
            else -> null
        }
    WorkshopChatScreen(
        state = session,
        editor =
            WorkshopEditorUi(
                name = project.title,
                targetLabel = if (project.photo) project.layers.singleOrNull { it.selected }?.name
                    else project.clips.singleOrNull { it.selected }?.let { "${it.track} · ${project.videoClipLabel(it)}" },
                photo = assistant.photo,
                canRamp = !assistant.photo && project.chatCurveEligible(),
                // “Move effect 2 to 1” needs two adjacent editable effects. Fixed slots stay put.
                effectCount = if (assistant.photo) 0 else project.chatEffects()
                    .dropWhile { it !is JsonObject }.takeWhile { it is JsonObject }.size,
                language = assistant.language,
                localName = assistant.backend.label,
                localConfigured = localConfigured,
                nativeReady = assistant.contextCurrent && !project.busy,
                cloudConfigured = session.provider in configured,
                status = status,
                error = assistant.error.takeIf { operation == CraftAssistantOperation.IDLE },
                canStop =
                    session.cloudWorking ||
                        operation == CraftAssistantOperation.RANKING ||
                        operation == CraftAssistantOperation.PREVIEWING,
                allowLocalImage = true,
                useLocalImage = assistant.useImage,
            ),
        onBack = craft::closeAssistant,
        onSetup = onSetup,
        onPickModel = { modelPicker = true },
        onUseLocalImage = craft::assistantUseImage,
        onSend = craft::sendWorkshopMessage,
        onStop = craft::stopWorkshopReply,
        onRetry = craft::retryWorkshopReply,
        onAddRecipe = craft::addWorkshopRecipe,
        onLaunch = { craft.addLaunchVideo() },
        onVideoEdits = if (!assistant.photo && assistant.contextCurrent && assistant.selectedId == null)
            ({ initialGroup = null; videoEdits = true }) else null,
        onFilmLooks = LocalFilmLookBrowser.current?.takeIf {
            !assistant.photo && assistant.contextCurrent && assistant.selectedId == null &&
                !session.cloudWorking && operation == CraftAssistantOperation.IDLE && craft.filmTarget() != null &&
                assistant.candidates.any { option -> CraftFilmLook.candidate(option.id) != null }
        },
        onProductDemo = craft.demoDirector::open,
        onUseTemplate = craft::useWorkshopRecipe,
        onOpenLibrary = {
            if (recipes == null) onNotice("Recipe library is opening.") else library = true
        },
        onSaveRecipe = { name, recipe ->
            if (recipes == null) onNotice("Recipe library is opening.")
            else saving = RecipeSaveEntry(name, kind = recipe.kind, recipe = recipe)
        },
        onCardAction = craft::runWorkshopCard,
        modifier = modifier,
        recipePreview =
            WorkshopRecipePreview(
                active = false,
                original = assistant.before,
                edited = assistant.after,
                rendered = session.liveRecipe,
                canApply =
                    operation == CraftAssistantOperation.IDLE &&
                        assistant.contextCurrent &&
                        assistant.after != null &&
                        assistant.previewCandidateId != null &&
                        assistant.previewCandidateId == assistant.selectedId &&
                        assistant.steps.any { it.enabled },
                onApply = craft::assistantApply,
                onDiscard = craft::assistantDiscard,
                compare = compare,
            ),
        review =
            if (hasReview) {
                {
                    reviewState.launch?.let { launch ->
                        LaunchSceneChooser(launch, assistant.language,
                            operation == CraftAssistantOperation.IDLE && !session.cloudWorking &&
                                assistant.steps.singleOrNull()?.enabled == true, craft::reviewLaunchScene)
                    }
                    compare?.invoke()
                    CraftAssistantReviewCard(
                        reviewState,
                        session.cloudWorking,
                        craft::assistantSelect,
                        craft::assistantVideoTarget,
                        craft::assistantToggleStep,
                        craft::assistantPhotoCropAspect,
                        craft::assistantPhotoCropFrame,
                        craft::assistantFilmLook,
                        craft::assistantTimelineRange,
                        craft::assistantPreview,
                        craft::assistantApply,
                        craft::assistantDiscard,
                        { ChatAudioReview(craft, project) },
                        applyLabel = session.liveHandoff()?.applyLabel(assistant.language),
                    )
                }
            } else null,
    )
    if (videoEdits && assistant.selectedId != null) {
        // A restored review has priority over a new shortcut.
        LaunchedEffect(assistant.selectedId) { videoEdits = false }
    } else if (videoEdits && !session.loading && session.projectId == project.projectId) {
        VideoEditSheet(craft, project, assistant, assistant.language, { videoEdits = false }, {
            videoEdits = false
            onSetup()
        }, initialGroup = initialGroup)
    }
    if (modelPicker)
        WorkshopModelPicker(
            craft,
            session.cloudModel,
            assistant.backend,
            assistant.language,
            { modelPicker = false },
            onSetup,
        )
    if (library && recipes != null)
        WorkshopRecipeLibrary(
            recipes,
            assistant.language,
            null,
            if (project.photo) MediaProjectKind.PHOTO else MediaProjectKind.VIDEO,
            { library = false },
        ) { title, recipe ->
            library = false
            craft.useWorkshopRecipe(title, recipe)
        }
    saving?.let { entry ->
        if (recipes != null)
            WorkshopSaveRecipeSheet(
                recipes,
                entry,
                assistant.language,
                onClose = { saving = null },
                onSaved = { onNotice("Recipe saved") },
                editSteps = false,
            )
    }
}
