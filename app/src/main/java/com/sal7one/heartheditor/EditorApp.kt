package com.sal7one.heartheditor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.*
import dev.hearth.core.navigation.*
import dev.hearth.core.ui.*
import dev.hearth.feature.craft.CraftAction
import dev.hearth.feature.craft.CraftDraftExitConfirmation
import dev.hearth.feature.export.*
import dev.hearth.feature.settings.*
import dev.hearth.feature.workflows.*
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun EditorApp(
    model: EditorViewModel,
    craft: CraftViewModel,
    intakeCoordinator: IntakeCoordinator,
    aiModelsRequest: StateFlow<String?>,
    onAiModelsRequestConsumed: (String) -> Unit,
) {
    var filmTarget by remember { mutableStateOf<FilmLookTarget?>(null) }
    val session by model.session.collectAsState()
    val navigation by model.navigation.collectAsState()
    val repositories by model.repositories.collectAsState()
    val repositoryError by model.repositoryOpenError.collectAsState()
    val pendingExit by model.pendingExit.collectAsState()
    val intakeUrl by model.intakeUrl.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var intakeJobId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(intakeJobId, repositories) {
        if (repositories != null) intakeJobId?.let(intakeCoordinator::restore)
    }
    val systemReduced = rememberSystemReducedMotion()
    val reduced = session.preferences.reducedMotion || systemReduced
    val copy =
        remember(session.preferences.language) { AppChromeCopy(session.preferences.language) }
    val currentCopy by rememberUpdatedState(copy)
    val screenState = rememberSaveableStateHolder()
    val pickerRequest by model.pickerRequest.collectAsState()
    val craftState by craft.state.collectAsState()
    val craftProjects by craft.projects.collectAsState()
    val craftIncidents by craft.incidents.collectAsState()
    val craftExit by craft.exit.collectAsState()
    val craftAssistantVisible by craft.assistantVisible.collectAsState()
    var openSpeedTools by remember(craftState?.projectId) { mutableStateOf(false) }
    val photoPanelRanking by craft.photoPanelRanking.collectAsState()
    val timelinePanelRanking by craft.timelinePanelRanking.collectAsState()
    val aiModelSetup by AiModelDownloads.state.collectAsState()
    val showPanelSuggestions = !craftAssistantVisible && !craftExit
    val rankPanels = showPanelSuggestions && craft.canRankPanels(aiModelSetup)
    val aiModelsToken by aiModelsRequest.collectAsState()
    var aiModelsVisible by rememberSaveable { mutableStateOf(false) }
    var engineBenchVisible by rememberSaveable { mutableStateOf(false) }
    val openAiModels: () -> Unit = { aiModelsVisible = true }
    LaunchedEffect(context) { AiModelDownloads.discover(context.applicationContext) }
    LaunchedEffect(aiModelsToken) {
        aiModelsToken?.let {
            aiModelsVisible = true
            onAiModelsRequestConsumed(it)
        }
    }
    CraftPickerLauncher(craft,model)
    LaunchedEffect(repositories) { craft.attachRecipeRepository(repositories?.craftRecipes) }
    LaunchedEffect(session.preferences.language) { craft.language(session.preferences.language) }
    LaunchedEffect(craft) { craft.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(craft) { craft.openAiModelsEvents.collect { aiModelsVisible = true } }
    OsPickerLauncher(pickerRequest, model)
    LaunchedEffect(pickerRequest, session.busy, repositories, pendingExit) {
        model.drainPickerResult()
    }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(model, context) {
        model.shares.collect { prepared ->
            try {
                OutgoingShare.launch(context, prepared)
            } catch (error: Exception) {
                prepared.discard()
                model.message(error.message ?: currentCopy.shareUnavailable)
            }
        }
    }
    val shellHandlesBack = aiModelsVisible || engineBenchVisible || craftAssistantVisible || craftExit ||
        (craftState == null && (navigation.canGoBack || session.busy))
    BackHandler(shellHandlesBack) {
        if (engineBenchVisible) engineBenchVisible = false
        else if (aiModelsVisible) aiModelsVisible = false
        else if (craftAssistantVisible) craft.closeAssistant()
        else if (craftExit) craft.keepEditing()
        else model.back()
    }
    dev.hearth.core.ui.HearthTheme(
        reducedMotion = reduced,
        fonts = hearthFontFamilies(session.preferences.language.code),
    ) {
        CompositionLocalProvider(
            dev.hearth.feature.craft.LocalFilmLookBrowser provides { filmTarget = craft.filmTarget() },
            dev.hearth.feature.craft.LocalFilmSpeedCurve provides craft::reviewCurve,
            dev.hearth.feature.craft.LocalFilmSpeedTools provides {
                craft.openAssistant()
                openSpeedTools = craft.assistantVisible.value
            },
            LocalLayoutDirection provides
                if (session.preferences.language == AppLanguage.AR) LayoutDirection.Rtl
                else LayoutDirection.Ltr
        ) {
            Box(
                Modifier.fillMaxSize().background(HearthColors.background).semantics {
                    testTagsAsResourceId = true
                }
            ) {
                val projectReview by craft.projectEditReview.collectAsState()
                projectReview?.let { review ->
                    CraftProjectEditReviewDialog(review, craft::applyProjectEdit, craft::discardProjectEdit,
                        session.preferences.language, craft)
                }
                ProductDemoDialog(craft, session.preferences.language)
                filmTarget?.let { target ->
                    if (craft.filmTarget() == target) {
                        FilmLookBrowser(craft, target, session.preferences.language,
                            close = { filmTarget = null },
                            setup = { filmTarget = null; openAiModels() })
                    } else LaunchedEffect(target) { filmTarget = null }
                }
                val destination = navigation.current
                if (engineBenchVisible) {
                    EngineBenchScreen(session.preferences.language) { engineBenchVisible = false }
                } else if (aiModelsVisible) {
                    AiModelSettingsScreen(
                        session.preferences.language,
                        craft.workshopCredentials,
                        craft.cloudWorkshop,
                        craft.unlimitedSvgClient,
                        craft.layerGenClient,
                    ) { aiModelsVisible = false }
                } else if (craftState != null && craftAssistantVisible) {
                    val project = requireNotNull(craftState)
                    screenState.SaveableStateProvider("workshop:${project.projectId}") {
                        CraftWorkshopChat(craft, project, openAiModels, Modifier.safeDrawingPadding(),
                            repositories?.craftRecipes, model::message, openSpeedTools)
                        LaunchedEffect(project.projectId) { openSpeedTools = false }
                    }
                } else if (craftState != null) {
                    val project = requireNotNull(craftState)
                    screenState.SaveableStateProvider("craft:${project.projectId}") {
                        dev.hearth.feature.craft.CraftWorkspaceScreen(
                            project, craft::action, Modifier.safeDrawingPadding(),
                            onAssistant = craft::openAssistant,
                            handleBack = { back -> BackHandler(!shellHandlesBack, back) },
                            photoPanelRanking = photoPanelRanking.takeIf { showPanelSuggestions },
                            photoPanelSuggestionsEnabled = showPanelSuggestions,
                            onRankPhotoPanels = if (rankPanels) craft::rankPhotoPanels else null,
                            onPhotoPanelContextChanged = { basis ->
                                craft.photoPanelContext(basis.takeIf { showPanelSuggestions })
                            },
                            timelinePanelRanking = timelinePanelRanking.takeIf { showPanelSuggestions },
                            timelinePanelSuggestionsEnabled = showPanelSuggestions,
                            onRankTimelinePanels = if (rankPanels) craft::rankTimelinePanels else null,
                            onTimelinePanelContextChanged = { basis ->
                                craft.timelinePanelContext(basis.takeIf { showPanelSuggestions })
                            },
                        )
                    }
                    if (craftExit) CraftDraftExitConfirmation(
                        requireNotNull(craftState),
                        onApplyAndLeave = { craft.action(CraftAction.ApplyAndLeave) },
                        onDiscardAndLeave = craft::discardAndLeave,
                        onClose = craft::keepEditing,
                    )
                } else {
                val workspaceKey = destination.projectId ?: destination.screen.name
                key(workspaceKey) {
                    val project = session.project
                    screenState.SaveableStateProvider(workspaceKey) {
                        Box(
                            Modifier.fillMaxSize()
                                .hearthTag("screen.${destination.screen.name.lowercase()}")
                        ) {
                            when (destination.screen) {
                                Screen.HOME,
                                Screen.LIBRARY ->
                                    AppHomeRoute(
                                        session,
                                        destination.screen,
                                        onPhoto = {
                                            craft.import(true)
                                        },
                                        onVideo = {
                                            craft.import(false)
                                        },
                                        onBrowseFiles = {
                                            craft.import(null)
                                        },
                                        model = model,
                                        craft = craft,
                                        craftProjects = craftProjects,
                                        craftIncidents = craftIncidents,
                                    )
                                Screen.AGENTIC_STUDIO ->
                                    AppAgenticStudioRoute(
                                        repositories = repositories,
                                        language = session.preferences.language,
                                        model = model,
                                        craft = craft,
                                        craftProjects = craftProjects,
                                        onOpenAiModels = openAiModels,
                                    )
                                Screen.SETTINGS ->
                                    SettingsScreen(
                                        session.preferences,
                                        { action ->
                                            when (action) {
                                                SettingsAction.Back -> model.back()
                                                is SettingsAction.Preferences ->
                                                    model.savePreferences(action.change)
                                                SettingsAction.Templates ->
                                                    model.navigate(Screen.TEMPLATES)
                                                SettingsAction.Workflows ->
                                                    model.navigate(Screen.WORKFLOWS)
                                                SettingsAction.Automation ->
                                                    model.navigate(Screen.AUTOMATION_REVIEW)
                                                SettingsAction.AiModels -> openAiModels()
                                                SettingsAction.EngineBench -> engineBenchVisible = true
                                            }
                                        },
                                    )
                                Screen.TEMPLATES,
                                Screen.WORKFLOWS,
                                Screen.WORKFLOW_DETAIL,
                                Screen.AUTOMATION_REVIEW ->
                                    AppStudioRoute(
                                        destination.screen,
                                        repositories,
                                        session.preferences.language,
                                        model::studio,
                                        workflowId = destination.workflowId,
                                        error = repositoryError,
                                        projects = session.projects,
                                        templateApply = model.templateApply,
                                        onApplyTemplate = model::applyTemplate,
                                        craftProjects = craftProjects,
                                        onUseRecipe = craft::openWithWorkshopRecipe,
                                    )
                                Screen.JOBS ->
                                    AppJobsRoute(repositories, session.preferences.language, model)
                                Screen.LINK_INTAKE,
                                Screen.EXISTING_COPY,
                                Screen.DOWNLOAD,
                                Screen.READY,
                                Screen.LINK_ERROR ->
                                    AppIntakeRoute(
                                        destination.screen,
                                        session.preferences.language,
                                        { model.back() },
                                        { model.navigate(Screen.LINK_INTAKE) },
                                        {
                                            model.prepareImportPicker(OsPickerKind.PHOTO_IMPORT)
                                        },
                                        {
                                            model.prepareImportPicker(OsPickerKind.VIDEO_IMPORT)
                                        },
                                        intakeUrl,
                                        model::editIntakeUrl,
                                        intakeCoordinator,
                                        { model.navigate(it) },
                                        model::openProject,
                                        { model.root(Screen.LIBRARY) },
                                        { model.root(Screen.JOBS) },
                                        { intakeJobId = it },
                                    )
                                Screen.PHOTO,
                                Screen.PHOTO_CROP,
                                Screen.PHOTO_LAYERS,
                                Screen.PHOTO_EXPORT,
                                Screen.PHOTO_TO_VIDEO ->
                                    if (
                                        project != null &&
                                            project.id == destination.projectId &&
                                            session.image != null
                                    )
                                        Column(Modifier.fillMaxSize()) {
                                            if (destination.screen == Screen.PHOTO)
                                                EditorAssistantEntry(model, session, openAiModels)
                                            Box(Modifier.weight(1f)) {
                                                AppPhotoRoute(session, destination.screen, model) {
                                                    model.preparePhotoExportPicker(project)
                                                }
                                            }
                                        }
                                Screen.PHOTO_COMPARE ->
                                    if (
                                        project != null &&
                                            project.id == destination.projectId &&
                                            session.image != null
                                    )
                                        AppCompareRoute(session, model::back, model::message)
                                Screen.VIDEO,
                                Screen.AUDIO_SELECTED,
                                Screen.OVERLAY_SELECTED,
                                Screen.TEXT_SELECTED,
                                Screen.ADD_MEDIA,
                                Screen.VIDEO_CLIP_AUDIO,
                                Screen.EXPORT ->
                                    if (project != null && project.id == destination.projectId)
                                        Column(Modifier.fillMaxSize()) {
                                            if (destination.screen == Screen.VIDEO)
                                                EditorAssistantEntry(model, session, openAiModels)
                                            Box(Modifier.weight(1f)) {
                                                VideoTrimScreen(
                                                    project,
                                                    model.projectStore,
                                                    onBack = model::back,
                                                    onProjectSaved = model::videoSaved,
                                                    onShareReady = model::offerShare,
                                                    language = session.preferences.language,
                                                    page = destination.screen.videoPage(),
                                                    onPageChange = {
                                                        model.navigate(it.screen(), project.id)
                                                    },
                                                    showGrid = session.preferences.showGrid,
                                                    onDraftChanged = model::draftChanged,
                                                    onBusyChanged = model::adapterBusyChanged,
                                                    draftGeneration = session.draftGeneration,
                                                    onAddAudioFile =
                                                        model::prepareAudioImportPicker,
                                                    onAddVideoFile =
                                                        model::prepareVideoClipImportPicker,
                                                )
                                            }
                                        }
                                Screen.RECOVERY ->
                                    RecoveryScreen(
                                        RecoveryState(
                                            language = session.preferences.language,
                                            projectTitle = project?.title ?: copy.projectRecovery,
                                            error = session.projectError,
                                            projectIssues =
                                                session.recoveryIssues.map {
                                                    ProjectRecoveryIssue(it.id, it.message)
                                                },
                                            preservedVersions =
                                                session.preservedVersions.map {
                                                    PreservedVersion(
                                                        id = "${it.projectId}:${it.fileName}",
                                                        projectId = it.projectId,
                                                        title = it.title,
                                                        savedRevision = it.savedRevision,
                                                        currentRevision = it.currentRevision,
                                                        savedEdits = it.savedEdits,
                                                        currentEdits = it.currentEdits,
                                                    )
                                                },
                                            canRestorePreserved = true,
                                            canOpenProject = project != null,
                                        ),
                                        { action ->
                                            when (action) {
                                                RecoveryAction.Back -> model.back()
                                                RecoveryAction.OpenProject ->
                                                    project?.let { model.openProject(it.id) }
                                                RecoveryAction.Library -> model.root(Screen.LIBRARY)
                                                is RecoveryAction.RestorePreserved ->
                                                    session.preservedVersions
                                                        .firstOrNull {
                                                            "${it.projectId}:${it.fileName}" ==
                                                                action.id
                                                        }
                                                        ?.let(model::restorePreservedVersion)
                                                else -> Unit
                                            }
                                        },
                                        Modifier.safeDrawingPadding(),
                                    )
                            }
                        }
                    }
                }
                session.projectError
                    ?.takeIf { destination.screen in Destination.documentScreens }
                    ?.let { error ->
                        RecoveryScreen(
                            RecoveryState(
                                language = session.preferences.language,
                                projectTitle = session.project?.title ?: copy.projectUnavailable,
                                error = error,
                                canOpenProject = false,
                            ),
                            {
                                if (it == RecoveryAction.Back) model.root(Screen.HOME)
                                else if (it == RecoveryAction.Library) model.root(Screen.LIBRARY)
                            },
                            Modifier.fillMaxSize()
                                .background(HearthColors.background)
                                .safeDrawingPadding(),
                        )
                    }
                }
                SnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                )
                pickerRequest
                    ?.takeIf { !session.busy }
                    ?.let { request ->
                        OsPickerNotice(
                            request,
                            session.preferences.language,
                            { model.dismissPicker(request.id) },
                            Modifier.align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        )
                    }
                repositoryError
                    ?.takeIf {
                        pickerRequest == null &&
                            destination.screen in
                                setOf(Screen.HOME, Screen.LIBRARY, Screen.SETTINGS)
                    }
                    ?.let { detail ->
                        AppStorageNotice(
                            detail,
                            session.preferences.language,
                            model::retryRepositoryOpen,
                            Modifier.align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        )
                    }
                if (session.busy) BusyCurtain(session.working ?: copy.openingLibrary)
                if (pendingExit != null)
                    AlertDialog(
                        onDismissRequest = model::keepEditing,
                        title = { Text(copy.discardTitle) },
                        text = {
                            Text(copy.discardDetail)
                        },
                        confirmButton = {
                            HearthButton(
                                copy.discard,
                                model::discardAndNavigate,
                                variant = HearthButtonVariant.Danger,
                            )
                        },
                        dismissButton = {
                            HearthButton(
                                copy.keepEditing,
                                model::keepEditing,
                                variant = HearthButtonVariant.Secondary,
                            )
                        },
                    )
            }
        }
    }
}
