package com.sal7one.heartheditor

import android.app.Application
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.hearth.core.ai.models.UnlimitedSvgLocalRuntime
import dev.hearth.core.automation.BragStory
import dev.hearth.core.automation.CraftTracePhase
import dev.hearth.core.automation.CraftTraceOrigin
import dev.hearth.core.automation.CraftAgentToolbox
import dev.hearth.core.automation.CraftCandidate
import dev.hearth.core.automation.CraftFilmLook
import dev.hearth.core.automation.CraftFilmLookChoice
import dev.hearth.core.automation.CraftTimeline
import dev.hearth.core.automation.CraftTimelineReviewRangeEdit
import dev.hearth.core.automation.CraftVideoTools
import dev.hearth.core.automation.CraftVideoPalette
import dev.hearth.core.automation.VideoEditGroup
import dev.hearth.core.automation.DecisionResult
import dev.hearth.core.automation.CraftOffer
import dev.hearth.core.automation.CraftPhotoAgent
import dev.hearth.core.automation.CraftPhotoAgentInspection
import dev.hearth.core.automation.CraftPhotoAgentPlan
import dev.hearth.core.automation.CraftPhotoAgentToolbox
import dev.hearth.core.automation.CraftPhotoTools
import dev.hearth.core.automation.CraftPreviewReceipt
import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.core.automation.CraftAutomationPolicy
import dev.hearth.core.automation.WorkshopAction
import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopCards
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.core.automation.WorkshopCrop
import dev.hearth.core.automation.WorkshopLook
import dev.hearth.core.automation.WorkshopNativeMenu
import dev.hearth.core.automation.WorkshopNativeRecipes
import dev.hearth.core.automation.WorkshopProvider
import dev.hearth.core.automation.WorkshopCloudModel
import dev.hearth.core.automation.WorkshopAppliedEdit
import dev.hearth.core.automation.WorkshopAppliedStep
import dev.hearth.core.automation.CraftAgentStep
import dev.hearth.core.automation.CraftRecipeCompiler
import dev.hearth.core.data.DataResult
import dev.hearth.core.data.RecordRepository
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeCollection
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.CraftRecipeRange
import dev.hearth.core.model.CraftRecipeStep
import dev.hearth.core.model.CraftStarterTemplate
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.craft.*
import dev.hearth.feature.craft.*
import dev.hearth.feature.workflows.hasUnsupportedVectorSteps
import dev.hearth.feature.home.PhotoNewCanvasSpec
import dev.hearth.feature.home.buildPhotoNewCanvasJson
import dev.hearth.feature.workshop.label as recipeToolLabel
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

private val craftTraceIncidentScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val craftDraftPersistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private val craftPhotoFontsRegistered = AtomicBoolean(false)
// Experimental availability is not a claim of device or decoded-output verification.
private const val CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE = true

internal enum class CraftAuxiliaryImport { FONT, BRUSH_IMAGE, BRUSH_ABR, SVG }

internal data class CraftAuxiliaryRequest(
    val kind: CraftAuxiliaryImport,
    val launchId: String = UUID.randomUUID().toString(),
)

internal data class CraftPicker(
    val token: String = UUID.randomUUID().toString(),
    val photo: Boolean?,
    val kind: CraftPendingPickerKind,
    val launchId: String = UUID.randomUUID().toString(),
)

internal data class CraftPickerText(val en: String, val ar: String, val zh: String) {
    fun resolve(language: AppLanguage): String = when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }
}

internal data class CraftPickerRecoveryUi(
    val title: CraftPickerText,
    val message: CraftPickerText,
    val record: CraftPendingPickerRecord? = null,
    val canResume: Boolean = false,
    val canClear: Boolean = false,
    val canChooseAgain: Boolean = false,
)

internal data class CraftPublication(
    val token: String = UUID.randomUUID().toString(),
    val file: File,
    val mime: String,
    val name: String,
    val record: CraftPublicationRecord,
)

/** Android lifecycle and provider adapter. Editing state, history and rendering belong to Craft. */
internal class CraftViewModel(application: Application, private val saved: SavedStateHandle) :
    AndroidViewModel(application) {
    val store = CraftProjectStore(application)
    private val _projects = MutableStateFlow<List<CraftProject>>(emptyList())
    val projects = _projects.asStateFlow()
    private val _incidents = MutableStateFlow<List<CraftProjectIncident>>(emptyList())
    val incidents = _incidents.asStateFlow()
    private val _state = MutableStateFlow<CraftWorkspaceState?>(null)
    val state = _state.asStateFlow()
    private val _picker = MutableStateFlow<CraftPicker?>(null)
    val picker = _picker.asStateFlow()
    private val _pickerRecovery = MutableStateFlow<CraftPickerRecoveryUi?>(null)
    val pickerRecovery = _pickerRecovery.asStateFlow()
    private val _pickerLanguage = MutableStateFlow(AppLanguage.EN)
    val pickerLanguage = _pickerLanguage.asStateFlow()
    private val pickerJournal by lazy {
        CraftPendingPickerJournal(File(application.filesDir, "craft-pending-picker.json"), CraftPublicationAtomicFileWriter)
    }
    private var pickerStartInFlight = false
    private var pickerOriginToken: String? = null
    private var pickerOriginSession: String? = null
    private var processingPickerToken: String? = null
    private var nativeSessionId: String? = null
    private var photoPlacementProcessing: CraftPendingPickerRecord? = null
    private val _publication = MutableStateFlow<CraftPublication?>(null)
    val publication = _publication.asStateFlow()
    internal data class BatchPicker(val token: String, val project: String, val session: String, val config: PhotoBatchConfig)
    private val _batchPicker = MutableStateFlow<BatchPicker?>(null)
    val batchPicker = _batchPicker.asStateFlow()

    private val _auxPicker = MutableStateFlow<CraftAuxiliaryRequest?>(null)
    val auxPicker = _auxPicker.asStateFlow()
    private val _exit = MutableStateFlow(false)
    val exit = _exit.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    private var engine: CraftEngine? = null
    private var projectLease: CraftProjectOwnership.Lease? = null
    private class OwnedSession {
        val constructed = CompletableDeferred<CraftEngine?>()
        val importing = CompletableDeferred<Unit>()
        val current = AtomicReference<CraftEngine?>(null)
        val stopping = AtomicBoolean(false)
        val videoExport = AtomicReference<CraftVideoExportGuard?>(null)
        val waitForViewModel = AtomicBoolean(false)
        val viewModelDrained = CompletableDeferred<Unit>()
        val publicationLock = Any()
        val publications = mutableListOf<CompletableDeferred<Unit>>()
        var traceProjectId: String? = null
        var traceWriter: CraftProjectTraceWriter? = null
        var traceDirectory: File? = null
        var traceRetirement: Deferred<Unit>? = null
        val incidentJobs = mutableListOf<Job>()
        val incidentOverflow = AtomicLong(0)
        val incidentOverflowReported = AtomicBoolean(false)
    }
    private var ownedSession: OwnedSession? = null
    private val trace = CraftTraceRecorder(
        onFailure = { message -> _messages.tryEmit(message) },
        onProjectFailure = { id, message ->
            val owner = ownedSession
            val directory = owner?.traceDirectory
            if (owner != null && owner.traceProjectId == id && directory != null &&
                message != "The local editing record could not keep up")
                recordTraceIncident(owner, id, directory, message)
            else _messages.tryEmit(message)
        },
    )
    private var openingProject = false
    private var project: CraftProject? = null
    private var previewJob: Job? = null
    private var previewToken: CraftPreviewCancellation? = null
    private var exportJob: Job? = null
    private var retryPublication: CraftPublication? = null
    private val publicationJournalLock = Any()
    private val publicationJournals = mutableMapOf<String, CraftPublicationJournal>()
    private val activePublicationProjects = mutableSetOf<String>()
    private val playbackHost = CraftPlaybackHost()
    private var playback: Job? = null
    private data class PlaybackSource(val session: String, val sequence: String, val revision: String)
    private var replayFrames: Pair<PlaybackSource, PlaybackFrames<android.graphics.Bitmap>>? = null

    private fun playbackCache(session: String, state: CraftWorkspaceState): PlaybackFrames<android.graphics.Bitmap>? {
        val sequence = state.activeVideoSequenceId ?: return null
        if (state.revision.toULongOrNull() == null) return null
        val key = PlaybackSource(session, sequence, state.revision)
        replayFrames?.takeIf { it.first == key }?.let { return it.second }
        return PlaybackFrames<android.graphics.Bitmap>(
            minOf(Runtime.getRuntime().maxMemory() / 12, 24L * 1024 * 1024)
        ).also { replayFrames = key to it }
    }

    private var playbackFocus: CraftVideoAudioFocus? = null
    private data class PlaybackCompletion(val projectId: String, val sessionId: String, val revision: String, val time: Long)
    private var playbackCompletion: PlaybackCompletion? = null
    private var generation = 0L
    private val drafts = linkedMapOf<String, CraftEdit>()
    private val undoneDrafts = mutableListOf<List<Pair<String, CraftEdit>>>()
    private var lastGestureDraftKeys: List<String> = emptyList()
    private val videoParameterDrafts = linkedMapOf<CraftVideoParameterKey, CraftVideoParameterValue>()
    private data class VideoDraftBase(val project: String, val session: String, val revision: String, val clip: String)
    private var videoDraftBase: VideoDraftBase? = null
    private data class TransitionDraftBase(
        val project: String,
        val session: String,
        val revision: String,
        val plan: CraftVideoTransitionPlan,
        val time: Long,
    )
    private var transitionDraftBase: TransitionDraftBase? = null
    private data class FrameHoldDraftBase(val project: String, val session: String, val revision: String, val clip: String, val time: Long)
    private var frameHoldDraftBase: FrameHoldDraftBase? = null
    private data class TrimDraftBase(val project: String, val session: String, val context: CraftVideoTrimContext, val time: Long)
    private var trimDraftBase: TrimDraftBase? = null
    private data class SlipDraftBase(val project: String, val session: String, val context: CraftVideoSlipContext, val time: Long)
    private var slipDraftBase: SlipDraftBase? = null
    private data class RollDraftBase(val project: String, val session: String, val context: CraftVideoRollContext, val time: Long)
    private var rollDraftBase: RollDraftBase? = null
    private data class MoveDraftBase(val project: String, val session: String, val context: CraftVideoMoveContext, val time: Long)
    private var moveDraftBase: MoveDraftBase? = null
    private data class VideoDuplicateDraftBase(val project: String, val session: String, val context: CraftVideoMoveContext, val time: Long)
    private var videoDuplicateDraftBase: VideoDuplicateDraftBase? = null
    private data class GainDraftBase(val project: String, val session: String, val revision: String, val clip: CraftClip, val time: Long)
    private var gainDraftBase: GainDraftBase? = null
    private data class AudioTrackDraftBase(val project: String, val session: String, val context: CraftAudioTrackDraft, val time: Long)
    private var audioTrackDraftBase: AudioTrackDraftBase? = null
    private data class AudioFadeDraftBase(val project: String, val session: String, val context: CraftAudioFadeContext, val time: Long)
    private var audioFadeDraftBase: AudioFadeDraftBase? = null
    private var gainAuditionJob: Job? = null
    private var gainAuditionFocus: CraftVideoAudioFocus? = null
    private var gainAuditionReceipt: CraftGainAuditionPlan? = null
    private var audioTrackAuditionReceipt: CraftAudioTrackAuditionPlan<*>? = null
    private var audioFadeAuditionReceipt: CraftAudioFadeAuditionPlan? = null
    private data class PhotoLayerDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget)
    private var photoLayerDraftBase: PhotoLayerDraftBase? = null
    private data class PhotoDecontaminateDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget, val digest: String)
    private var photoDecontaminateDraftBase: PhotoDecontaminateDraftBase? = null
    private data class PhotoRenameDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget)
    private var photoRenameDraftBase: PhotoRenameDraftBase? = null
    private data class PhotoDuplicateDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget)
    private var photoDuplicateDraftBase: PhotoDuplicateDraftBase? = null
    private data class PhotoDeleteDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget)
    private var photoDeleteDraftBase: PhotoDeleteDraftBase? = null
    private data class PhotoTranslateDraftBase(val project: String, val session: String, val revision: String, val context: PhotoCraftLayerTranslateContext)
    private var photoTranslateDraftBase: PhotoTranslateDraftBase? = null
    private data class PhotoMaskDraftBase(val project: String, val session: String, val revision: String, val context: PhotoCraftLayerMaskContext, val command: String)
    private var photoMaskDraftBase: PhotoMaskDraftBase? = null
    private data class PhotoMaskPropertiesDraftBase(val project: String, val session: String, val revision: String, val context: PhotoCraftMaskPropertiesContext)
    private var photoMaskPropertiesDraftBase: PhotoMaskPropertiesDraftBase? = null
    private data class FlipDraftBase(val project: String, val session: String, val revision: String, val clip: String, val time: Long, val effects: CraftVideoFlipSnapshot)
    private var flipDraftBase: FlipDraftBase? = null
    private data class EffectRemovalDraftBase(val project: String, val session: String, val context: CraftVideoEffectStackContext, val time: Long, val command: String)
    private var effectRemovalDraftBase: EffectRemovalDraftBase? = null
    private data class ClearDraftBase(val project: String, val session: String, val context: CraftVideoMoveContext, val time: Long)
    private var clearDraftBase: ClearDraftBase? = null
    private data class SpeedDraftBase(val project: String, val session: String, val context: CraftVideoSpeedImpactSnapshot, val clip: CraftClip, val time: Long, val original: ImageBitmap?)
    private var speedDraftBase: SpeedDraftBase? = null
    private data class TransitionRemovalDraftBase(val project: String, val session: String, val context: CraftTransitionRemovalContext, val time: Long, val command: String)
    private var transitionRemovalDraftBase: TransitionRemovalDraftBase? = null
    private data class ClipToggleDraftBase(val project: String, val session: String, val context: CraftClipToggleContext, val time: Long)
    private var clipToggleDraftBase: ClipToggleDraftBase? = null
    private data class ClipUnlinkDraftBase(val project: String, val session: String, val context: CraftClipUnlinkContext, val time: Long)
    private var clipUnlinkDraftBase: ClipUnlinkDraftBase? = null
    private data class ClipFitDraftBase(val project: String, val session: String, val context: CraftClipFitContext, val time: Long)
    private var clipFitDraftBase: ClipFitDraftBase? = null
    private data class ClipRenameDraftBase(val project: String, val session: String, val context: CraftClipRenameContext, val time: Long)
    private var clipRenameDraftBase: ClipRenameDraftBase? = null
    private data class CropDraftBase(val project: String, val session: String, val context: CraftVideoCropContext, val time: Long)
    private var videoCropDraftBase: CropDraftBase? = null
    private var videoCropDraft: CraftVideoCropDraft? = null
    private data class GradeDraftBase(val project: String, val session: String, val context: CraftVideoGradeContext, val time: Long)
    private var videoGradeDraftBase: GradeDraftBase? = null
    private var videoGradeDraft: CraftVideoGradeDraft? = null
    private data class GradientDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget, val digest: String)
    private var gradientDraftBase: GradientDraftBase? = null
    private data class PhotoFillDraftBase(val project: String, val session: String, val revision: String, val target: PhotoCraftLayerBlendTarget, val digest: String)
    private var photoFillDraftBase: PhotoFillDraftBase? = null
    private data class SelectionDraftBase(val project: String, val session: String, val revision: String, val context: PhotoCraftSelectionContext, val digest: String, val command: String)
    private var selectionDraftBase: SelectionDraftBase? = null
    private data class TitleDraftBase(val project: String, val session: String, val context: CraftVideoTitleContext)
    private var videoTitleDraftBase: TitleDraftBase? = null
    private var videoTitleDraft: CraftVideoTitleDraft? = null
    private var language = AppLanguage.EN
    private val assistantDecision = CraftAssistantDecision(application)
    val workshopCredentials = WorkshopProviderCredentials(application)
    val cloudWorkshop = CloudWorkshopClient(workshopCredentials)
    val demoDirector = ProductDemoDirector(viewModelScope, store, assistantDecision, cloudWorkshop) { id ->
        if (_assistantVisible.value) closeAssistant()
        refreshLibrary()
        open(id)
    }

    fun demoModel(): CraftAssistantBackend? {
        val setup = AiModelDownloads.state.value
        return (listOf(preferredAssistantBackend(setup)) + CraftAssistantBackend.entries).firstOrNull {
            setup.status(it) == CraftAssistantModelStatus.VERIFIED && assistantDecision.backendAvailable(it)
        }
    }
    val unlimitedSvgClient = UnlimitedSvgClient(application, workshopCredentials)
    val layerGenClient = LayerGenClient(workshopCredentials)
    private val svgOverlayStore = CraftSvgOverlayStore(application)
    private val _openAiModelsEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val openAiModelsEvents = _openAiModelsEvents.asSharedFlow()
    private var svgStreamJob: Job? = null
    private var svgPreviewJob: Job? = null
    private var layerGenJob: Job? = null
    private var recipeRepository: RecordRepository<SavedCraftRecipe>? = null
    private var recipeObserverJob: Job? = null
    private var cachedPhotoRecipes: List<SavedCraftRecipe> = emptyList()
    private val svgStopKeepFlag = AtomicBoolean(false)
    private var svgPreparedPngBytes: ByteArray? = null
    private var svgBeforeLayerBitmap: ImageBitmap? = null
    private var svgLatestRawSnapshot: String? = null
    private var svgLastCheckpointPersistMs: Long = 0L
    private var activePhotoDockName: String? = null
    private var cachedSvgOverlays: List<CraftSavedSvgOverlay> = emptyList()
    private data class WorkshopLaunch(val photo: Boolean, val card: WorkshopCard.Workflow? = null)
    private var pendingImportRecipe: Pair<String, WorkshopLaunch>? = null
    private val workshop = WorkshopSession(
        viewModelScope, WorkshopThreadStore(store), cloudWorkshop, workshopCredentials,
        { id, card ->
            // Follow-up questions must never silently replace a pending review.
            if (_assistant.value.selectedId == null) {
                if (card is WorkshopCard.Native) runWorkshopCard(id, 0, WorkshopAction.Native)
                if (card is WorkshopCard.TimelineOp) runWorkshopCard(id, 0, WorkshopAction.TimelineOp)
                if (card is WorkshopCard.Playback) runWorkshopCard(id, 0, WorkshopAction.Playback)
                if (card is WorkshopCard.Export) runWorkshopCard(id, 0, WorkshopAction.Export)
                if (card is WorkshopCard.Workflow) card.recipe?.let { previewOfferedWorkshopRecipe(id, it) }
            }
        },
    )
    val workshopUi = workshop.state
    private val photoPanelRanker = CraftPanelRanker<CraftPhotoPanelOfferBasis, CraftPhotoPanelId>(
        viewModelScope, assistantDecision, { _state.value }, { nativeSessionId },
        ::craftPhotoPanelOfferBasis, ::recordPanelSuggestion,
    )
    val photoPanelRanking = photoPanelRanker.ranking
    private val timelinePanelRanker = CraftPanelRanker<CraftTimelinePanelOfferBasis, CraftTimelinePanelId>(
        viewModelScope, assistantDecision, { _state.value }, { nativeSessionId },
        ::craftTimelinePanelOfferBasis, ::recordPanelSuggestion,
    )
    val timelinePanelRanking = timelinePanelRanker.ranking
    private val _assistantVisible = MutableStateFlow(false)
    val assistantVisible = _assistantVisible.asStateFlow()
    private val _assistant = MutableStateFlow(CraftAssistantUiState())
    val assistant = _assistant.asStateFlow()
    private var assistantJob: Job? = null
    @Volatile private var assistantGeneration = 0L
    private var assistantContext: CraftPhotoAssistantContext? = null
    private var assistantOffer: CraftOffer? = null
    // Every command the current offer may run. A model-composed plan widens it beyond the presets.
    private var assistantPolicy = CraftAutomationPolicy(CraftPhotoTools.presetCommands)
    private var assistantWarmJob: Job? = null
    private var assistantCandidates: List<CraftCandidate> = emptyList()
    private var assistantReceipt: CraftPreviewReceipt? = null
    private var assistantPreviewToken: CraftPreviewCancellation? = null
    private var videoAssistant: CraftVideoAssistantCoordinator<android.graphics.Bitmap>? = null
    private var videoAssistantOffer: CraftVideoAssistantOffer<android.graphics.Bitmap>? = null
    private var videoAssistantReview: CraftVideoAssistantReview<android.graphics.Bitmap>? = null
    private var timelinePlan: CraftTimelineAssistantPlan? = null
    private var rankedTimelineAlternatives = emptyMap<String, CraftTimelineAssistantPlan>()
    private var timelineReceipt: CraftTimelineAssistantReceipt? = null
    private data class OriginalFrame(
        val session: String, val sequence: ULong?, val revision: ULong, val tick: Long,
        val image: java.lang.ref.WeakReference<ImageBitmap>,
    )
    private var lastOriginal: OriginalFrame? = null
    private val assistantReviews = CraftAssistantReviewStore(store)
    private var assistantDocumentHash: String? = null
    private var assistantTarget: String? = null
    private var pendingAssistantReview: CraftSavedAssistantReview? = null

    init {
        refreshLibrary()
        saved.get<String>("craftProject")?.let { open(it) }
        viewModelScope.launch { refreshPickerRecovery() }
        viewModelScope.launch {
            AiModelDownloads.state.collect { setup ->
                val backend = preferredAssistantBackend(setup)
                _assistant.update { it.copy(backend = backend, model = setup.status(backend)) }
                photoPanelRanker.refreshBackend()
                timelinePanelRanker.refreshBackend()
            }
        }
        viewModelScope.launch { UnlimitedSvgLocalStore.refreshInstalledOnly(getApplication()) }
        viewModelScope.launch {
            combine(
                workshopCredentials.unlimitedSvg,
                UnlimitedSvgLocalStore.state,
            ) { cfg, local ->
                val legacyF16 =
                    cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI &&
                        local.installed?.isProjectorQuantizableF16 == true
                Triple(cfg.isReady(local.installed), cfg.activeLabel(local.installed), legacyF16)
            }.distinctUntilChanged().collect { (ready, label, legacyF16) ->
                edit {
                    copy(
                        svgStudio =
                            svgStudio.copy(
                                configured = ready,
                                serverLabel = label,
                                hasLegacyF16Vision = legacyF16,
                            )
                    )
                }
            }
        }
        viewModelScope.launch {
            workshopCredentials.layerGen.collect { cfg ->
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                configured = cfg.configured,
                                serverLabel = cfg.hostLabel,
                                deviceLabel = if (cfg.configured) layerGen.deviceLabel else "",
                            )
                    )
                }
            }
        }
        viewModelScope.launch {
            cachedSvgOverlays = svgOverlayStore.list()
            edit { copy(svgStudio = svgStudio.copy(savedOverlays = cachedSvgOverlays)) }
        }
    }

    fun attachRecipeRepository(repo: RecordRepository<SavedCraftRecipe>?) {
        if (recipeRepository === repo) return
        recipeRepository = repo
        recipeObserverJob?.cancel()
        if (repo == null) return
        recipeObserverJob = viewModelScope.launch {
            repo.records.collect { records ->
                val photoOnly = records
                    .filter { it.recipe.kind == MediaProjectKind.PHOTO }
                    .sortedByDescending { it.updatedAtEpochMs }
                cachedPhotoRecipes = photoOnly
                edit { copy(savedPhotoRecipes = photoOnly) }
            }
        }
    }

    /** Create a brand-new Photoshop-style blank PhotoCraft canvas directly via native `file.new`. */
    fun createBlankPhotoCanvas(spec: PhotoNewCanvasSpec) {
        if (openingProject || pickerStartInFlight || processingPickerToken != null || _picker.value != null || _state.value?.busy == true) return
        if (draftCount() != 0) {
            pickerProblem(
                "Apply or cancel the current preview before creating a new canvas.",
                "طبّق المعاينة الحالية أو ألغِها قبل إنشاء لوحة جديدة.",
                "创建新画布前，请先应用或取消当前预览。",
            )
            return
        }
        openingProject = true
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val cleanTitle = spec.title.trim().take(120).ifBlank { "Untitled Canvas" }
            val item = CraftProject(id, cleanTitle, photo = true, updated = System.currentTimeMillis())
            var importingOwner: OwnedSession? = null
            try {
                val createJson = buildPhotoNewCanvasJson(spec)
                closeEngine()
                project = item
                trace.start()
                _state.value = CraftWorkspaceState(
                    projectId = item.id,
                    title = cleanTitle,
                    photo = true,
                    language = language,
                    busy = true,
                    panel = CraftPanel.LAYERS,
                    svgStudio = initialSvgStudioState(),
                    layerGen = initialLayerGenState(),
                    savedPhotoRecipes = cachedPhotoRecipes,
                )
                importingOwner = acquireProjectOwnership(item, importing = true)
                withContext(Dispatchers.IO) { store.beginImport(item) }
                attachProjectTrace(item)
                constructOwnedEngine(item)
                nativeSessionId = UUID.randomUUID().toString()
                requireEngine().create(createJson)
                withContext(Dispatchers.IO) { store.save(item) }
                saved["craftProject"] = item.id
                refresh()
                renderCommitted()
                loadTraceIncidents(item)
                record(CraftTracePhase.OPENED)
                edit { copy(notice = "${spec.width} × ${spec.height} px canvas created.") }
            } catch (failure: Throwable) {
                closeEngine()
                project = null
                _state.value = null
                saved.remove<String>("craftProject")
                if (failure is CancellationException) throw failure
                _messages.tryEmit(failure.message?.take(220) ?: "Could not create blank canvas.")
            } finally {
                importingOwner?.let { owner ->
                    owner.constructed.complete(null)
                    owner.importing.complete(Unit)
                }
                openingProject = false
                edit { copy(busy = false) }
                refreshLibrary()
            }
        }
    }

    private fun initialLayerGenState(): CraftLayerGenState {
        val cfg = workshopCredentials.layerGen.value
        return CraftLayerGenState(
            configured = cfg.configured,
            serverLabel = cfg.hostLabel,
        )
    }

    private fun initialSvgStudioState(): CraftSvgStudioState {
        val cfg = workshopCredentials.unlimitedSvg.value
        val local = UnlimitedSvgLocalStore.state.value.installed
        return CraftSvgStudioState(
            configured = cfg.isReady(local),
            serverLabel = cfg.activeLabel(local),
            hasLegacyF16Vision =
                cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI &&
                    local?.isProjectorQuantizableF16 == true,
            savedOverlays = cachedSvgOverlays,
        )
    }

    fun language(value: AppLanguage) {
        language = value
        _pickerLanguage.value = value
        edit { copy(language = value) }
        _assistant.update { it.copy(language = value) }
    }

    private data class AssistantCapture(val context: CraftPhotoAssistantContext, val inspection: String)

    /** Caller holds the editor busy gate across inspection, capabilities and the dependent action. */
    private suspend fun capturePhotoAssistant(): AssistantCapture {
        check(drafts.isEmpty()) { "Apply or cancel the current preview first" }
        return captureCommittedPhotoContext()
    }

    /** Inspect only the committed photo. A replacement preset keeps its old draft until rendered. */
    private suspend fun captureCommittedPhotoContext(): AssistantCapture {
        val item = requireNotNull(project) { "Open a photo first" }
        val session = requireNotNull(nativeSessionId) { "The photo session is unavailable" }
        check(item.photo) { "Open a photo first" }
        val native = requireEngine()
        val before = native.inspect()
        val commands = native.commands()
        val after = native.inspect()
        val captured = CraftPhotoAssistantContextAdapter.capture(
            "photocraft:${BuildConfig.PHOTOCRAFT_REVISION};hearth-adapter:1",
            item.id, session, before, commands, after,
        )
        val context = when (captured) {
            is CraftPhotoContextCapture.Ready -> captured.context
            is CraftPhotoContextCapture.Blocked -> error(captured.reason)
        }
        return AssistantCapture(context, after)
    }

    private suspend fun currentPhotoAssistant(expected: CraftPhotoAssistantContext): AssistantCapture =
        try {
            capturePhotoAssistant().also { CraftPhotoAssistantContextAdapter.requireCurrent(expected, it.context) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            assistantReceipt = null
            _assistant.update { it.copy(contextCurrent = false, after = null, previewCandidateId = null) }
            throw failure
        }

    private fun assistantWork(
        operation: CraftAssistantOperation,
        afterSuccess: (() -> Unit)? = null,
        block: suspend (Long) -> Unit,
    ) {
        if (_assistant.value.operation != CraftAssistantOperation.IDLE || _state.value?.busy != false) return
        val ticket = ++assistantGeneration
        _assistant.update { it.copy(operation = operation, error = null,
            visualReview = if (operation == CraftAssistantOperation.PREVIEWING || operation == CraftAssistantOperation.PREPARING)
                null else it.visualReview) }
        edit { copy(busy = true) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val ownJob = currentCoroutineContext()[Job]
            var succeeded = false
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                if (operation == CraftAssistantOperation.PREPARING ||
                    operation == CraftAssistantOperation.PREVIEWING || operation == CraftAssistantOperation.APPLYING)
                    requireEngine().transaction { block(ticket) }
                else block(ticket)
                succeeded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ticket == assistantGeneration)
                    _assistant.update { it.copy(error = e.message ?: "The local assistant could not finish") }
            } catch (_: OutOfMemoryError) {
                if (ticket == assistantGeneration)
                    _assistant.update { it.copy(error = "Not enough memory for the local assistant") }
            } finally {
                if (BuildConfig.DEBUG && succeeded) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - started
                    android.util.Log.d("CraftTiming", "photo=${_assistant.value.photo} operation=$operation ms=$elapsed")
                }
                if (assistantJob === ownJob) {
                    assistantJob = null
                    _assistant.update { it.copy(operation = CraftAssistantOperation.IDLE, reviewingResult = false) }
                    edit { copy(busy = false) }
                    if (ticket == assistantGeneration && currentCoroutineContext().isActive) {
                        if (succeeded) afterSuccess?.invoke()
                        finishWorkshopNativeTurn()
                    }
                }
            }
        }
        assistantJob = job
        job.invokeOnCompletion {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (assistantJob === job) {
                    assistantJob = null
                    _assistant.update { it.copy(operation = CraftAssistantOperation.IDLE, reviewingResult = false) }
                    edit { copy(busy = false) }
                }
            }
        }
        job.start()
    }

    private fun preferredAssistantBackend(setup: AiModelSetupState): CraftAssistantBackend =
        setup.preferredLocalModel(assistantDecision::backendAvailable)
            ?: setup.preferred?.takeIf(assistantDecision::backendAvailable)
            ?: if (assistantDecision.backendAvailable(CraftAssistantBackend.D3_EDGE))
                CraftAssistantBackend.D3_EDGE else CraftAssistantBackend.EMBEDDING_GEMMA

    internal fun canRankLooks(backend: CraftAssistantBackend) = assistantDecision.backendAvailable(backend)

    private suspend fun decisionEffects(native: CraftEngine): String? = try {
        native.execute("effects.list", buildJsonObject { put("detail", true) }.toString())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    internal suspend fun videoEditMenu(): VideoEditMenu {
        val item = checkNotNull(project)
        val session = checkNotNull(nativeSessionId)
        check(!item.photo && workshopReady() && _assistant.value.selectedId == null)
        val native = requireEngine()
        val (inspection, commands) = native.transaction { native.inspect() to native.commands() }
        val timeline = CraftTimeline.parse(inspection, followSelection = true)
            ?: error("Select one unlocked picture clip in Cut.")
        val available = commands.filter { it.journal && it.previewable }.map { it.id }.toSet()
        val toolbox = checkNotNull(CraftVideoTools.toolbox(available, timeline, decisionEffects(native)))
        val target = timeline.clips.firstOrNull { it.id == timeline.selectedClipId } ?: timeline.clips.singleOrNull()
        val tick = target?.let { it.start + (it.duration / timeline.ticksPerFrame / 2) * timeline.ticksPerFrame }
            ?: timeline.reviewTick
        return VideoEditMenu(item.id, session, CraftVideoPalette(timeline, toolbox), tick)
    }

    private suspend fun checkVideoEditMenu(menu: VideoEditMenu) {
        val current = CraftTimeline.parse(requireEngine().inspect(), followSelection = true)
        val prior = menu.palette.timeline
        check(project?.id == menu.project && nativeSessionId == menu.session && current != null &&
            current.sequenceId == prior.sequenceId && current.revision == prior.revision &&
            current.selectedClipId == prior.selectedClipId && current.audio == prior.audio &&
            current.soundOnlySelection == prior.soundOnlySelection && current.playhead == prior.playhead) {
            "The timeline changed. Open the edit menu again."
        }
    }

    internal suspend fun rankVideoEdits(
        menu: VideoEditMenu, group: VideoEditGroup, prompt: String, backend: CraftAssistantBackend, useFrame: Boolean,
    ): DecisionResult {
        checkVideoEditMenu(menu)
        val request = menu.palette.request(group, menu.project, UUID.randomUUID().toString(), prompt, useFrame)
        val bitmap = if (useFrame) requireEngine().frame(menu.tick, 320) else null
        val answer = withDecisionFrame(bitmap) { assistantDecision.rankChoices(request, backend, it) }
        checkVideoEditMenu(menu)
        return answer
    }

    internal fun previewVideoEdit(menu: VideoEditMenu, group: VideoEditGroup, id: String, title: String): Boolean {
        val item = project ?: return false
        if (_assistant.value.selectedId != null || nativeSessionId != menu.session || item.id != menu.project) return false
        val step = menu.palette.step(group, id, title)
        if (!beginWorkshopPreview(step.label, null, null)) return false
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            checkVideoEditMenu(menu)
            val plan = CraftTimelineAssistantPlan(item.id, menu.session, assistantReviews.documentHash(item),
                menu.palette.timeline, listOf(step), emptyList(), strict = true)
            if (ticket != assistantGeneration) return@assistantWork
            val candidate = CraftCandidate(CraftAgentToolbox.PLAN_ID, step.label.take(90), step.edits)
            timelinePlan = plan
            assistantCandidates = listOf(candidate)
            showAssistantCandidate(candidate)
            _assistant.update { it.copy(steps = listOf(CraftAssistantStep(0, step.label, true)),
                timelineRanges = plan.ranges(listOf(0))) }
        }
        return true
    }

    internal fun filmTarget(): FilmLookTarget? {
        val state = _state.value ?: return null
        val context = state.videoGradeContext ?: return null
        val session = nativeSessionId ?: return null
        if (state.photo || state.busy || state.previewBusy || state.playing || state.draftCount != 0 ||
            !state.timelineSeekReady || context.revision != state.revision || context.effectIds.size >= 256 ||
            state.clips.singleOrNull { it.selected }?.id != context.clipId) return null
        val tick = if (_assistantVisible.value) videoAssistantOffer?.plan?.context?.reviewFrame ?: return null
            else state.time
        if (!craftVideoClipContains(context.start, context.duration, tick)) return null
        return FilmLookTarget(state.projectId, session, state.activeVideoSequenceId ?: return null,
            context, tick, _assistantVisible.value)
    }

    internal suspend fun filmThumbnail(target: FilmLookTarget, look: CraftFilmLook): ImageBitmap {
        check(filmTarget() == target)
        val native = requireEngine()
        val edits = look.edits(target.clip.clipId.toLong(), target.clip.effectIds.size)
        val bitmap = native.preview(edits.map { CraftEdit(it.commandId, it.parameters) },
            target.clip.revision.toULong(), target.time, 224)
        check(filmTarget() == target)
        return bitmap.asImageBitmap()
    }

    internal suspend fun rankFilmLooks(
        target: FilmLookTarget, instruction: String, backend: CraftAssistantBackend, useFrame: Boolean,
    ): FilmRanking {
        check(target == filmTarget() && assistantDecision.backendAvailable(backend))
        val request = filmLookRequest(target, instruction, UUID.randomUUID().toString(), useFrame)
        val image = if (useFrame) requireEngine().frame(target.time, 320) else null
        val answer = withDecisionFrame(image) { assistantDecision.rankChoices(request, backend, it) }
        check(target == filmTarget())
        return filmRanking(answer)
    }

    /** Use the same private, short-lived preview file for on-device visual decisions. */
    private suspend fun <T> withDecisionFrame(bitmap: android.graphics.Bitmap?, run: suspend (File?) -> T): T {
        if (bitmap == null) return run(null)
        val cache = getApplication<Application>().cacheDir
        return withContext(Dispatchers.IO) {
            CraftAssistantPreviewFiles.create(cache).use { lease ->
                java.nio.file.Files.newOutputStream(lease.file.toPath(), java.nio.file.StandardOpenOption.WRITE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS).use {
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                run(lease.file)
            }
        }
    }

    internal fun chooseFilmLook(target: FilmLookTarget, look: CraftFilmLook) {
        if (filmTarget() != target) return
        if (target.chat) assistantSelect("video.look.${look.wireId}")
        else action(CraftAction.SetVideoGrade(CraftVideoGradeDraft(target.clip.clipId, look = look.nativeId)))
    }

    fun canRankPanels(setup: AiModelSetupState): Boolean =
        setup.preferredLocalModel(assistantDecision::backendAvailable) != null

    fun photoPanelContext(basis: CraftPhotoPanelOfferBasis?) {
        photoPanelRanker.context(basis.takeUnless { _assistantVisible.value })
    }

    fun rankPhotoPanels(basis: CraftPhotoPanelOfferBasis) {
        if (canRankPanels(AiModelDownloads.state.value) && !_assistantVisible.value)
            photoPanelRanker.rank(basis)
    }

    fun timelinePanelContext(basis: CraftTimelinePanelOfferBasis?) {
        timelinePanelRanker.context(basis.takeUnless { _assistantVisible.value })
    }

    fun rankTimelinePanels(basis: CraftTimelinePanelOfferBasis) {
        if (canRankPanels(AiModelDownloads.state.value) && !_assistantVisible.value)
            timelinePanelRanker.rank(basis)
    }

    private data class VideoCopyReview(
        val copy: CraftEditedCopy,
        val target: String,
        val session: String,
        val messageId: Long?,
    )
    private val _projectEditReview = MutableStateFlow<CraftProjectEditReview?>(null)
    val projectEditReview = _projectEditReview.asStateFlow()
    private var videoCopy: VideoCopyReview? = null
    private var projectEditJob: Job? = null

    fun reviewCurve(clipId: Long, curve: String, strength: Int) {
        val workspace = _state.value ?: return
        if (!workspace.chatCurveEligible() || workspace.clips.singleOrNull { it.selected }?.id != clipId.toString() ||
            strength !in 1..95) return
        val sequence = workspace.activeVideoSequenceId?.toLongOrNull() ?: return
        val label = when (curve) {
            "slow_fast" -> aiText(language, "Slow to fast", "تسارع", "由慢到快")
            "fast_slow" -> aiText(language, "Fast to slow", "تباطؤ", "由快到慢")
            "pulse" -> aiText(language, "Pulse", "ذروة", "波峰")
            "dip" -> aiText(language, "Dip", "انخفاض", "波谷")
            else -> return
        }
        reviewProjectEdit(workspace, buildJsonObject {
            put("kind", "retime")
            put("clip", clipId)
            put("sequence", sequence)
            put("curve", curve)
            put("strength", strength)
        }, "$label · $strength%")
    }

    private fun reviewReorder(action: CraftVideoEffectReorder) {
        val workspace = _state.value ?: return
        val params = action.parameters(workspace) ?: return
        val effect = workshopEffectName(params.getValue("fromEffect").jsonPrimitive.content)
        val title = aiText(language, "Move $effect", "نقل $effect", "移动 $effect")
        val slots = workspace.chatEffects().mapIndexedNotNull { index, entry -> index.takeIf { entry is JsonObject } }
        val move = "${slots.indexOf(action.from) + 1} → ${slots.indexOf(action.to) + 1}"
        reviewProjectEdit(workspace, JsonObject(params + ("kind" to JsonPrimitive("reorder"))), "$title · $move")
    }

    /** The running engine and the preview engine must never hold each other's transaction. */
    private fun reviewProjectEdit(
        workspace: CraftWorkspaceState, operation: JsonObject, title: String, followUp: WorkshopCard? = null,
        messageId: Long? = null,
    ): Boolean {
        val item = project ?: return false
        val session = nativeSessionId ?: return false
        val live = engine ?: return false
        if (!workspace.acceptsVideoEdit() || workspace.projectId != item.id || draftCount() != 0 ||
            projectEditJob != null || videoCopy != null || openingProject || _picker.value != null ||
            (_assistantVisible.value && (!_assistant.value.contextCurrent || _assistant.value.selectedId != null))) return false
        val clip = workspace.clips.singleOrNull { it.selected } ?: return false
        if (clip.id != operation["clip"]?.jsonPrimitive?.content || clip.duration <= 0) return false
        val target = workshopHandoffKey(workspace)
        val ramp = operation["kind"] == JsonPrimitive("retime")
        val tick = if (ramp) clip.start + clip.duration / 3 else workspace.time
        val suffix = if (ramp) aiText(language, "Speed ramp", "منحنى السرعة", "变速")
            else aiText(language, "Effect order", "ترتيب المؤثرات", "效果顺序")
        val detail = buildString {
            append("$suffix · ${clip.track} · ${videoAssistantFrameTime(tick)}")
            if (ramp && workspace.videoSpeedImpact?.pair != null) append(aiText(language,
                "\nLinked audio changes pitch with speed.", "\nتتغير طبقة الصوت المرتبط مع السرعة.", "\n关联音频的音高随速度变化。"))
        }
        val inChat = _assistantVisible.value
        edit { copy(busy = true, error = null) }
        if (inChat) _assistant.update { it.copy(operation = CraftAssistantOperation.PREVIEWING, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var pending: CraftEditedCopy? = null
            try {
                val before = live.frame(tick, 720).asImageBitmap()
                val after = withContext(Dispatchers.IO) {
                    val copy = store.stageEditedCopy(item, suffix, operation.toString())
                    pending = copy
                    val preview = CraftEngine(false, copy.directory.absolutePath)
                    try {
                        preview.frame(tick, 720).asImageBitmap()
                    } finally {
                        withContext(NonCancellable) { preview.closeAndAwait() }
                    }
                }
                ensureActive()
                check(session == nativeSessionId && _state.value?.let(::workshopHandoffKey) == target &&
                    (!inChat || _assistantVisible.value)) { "The project changed. Review the edit again." }
                videoCopy = VideoCopyReview(checkNotNull(pending), target, session, messageId)
                pending = null
                _projectEditReview.value = CraftProjectEditReview(title, detail, before, after, followUp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session == nativeSessionId) {
                    val reason = e.message ?: "FilmCraft could not preview the edited copy."
                    if (inChat) _assistant.update { it.copy(error = reason) } else edit { copy(error = reason) }
                }
            } finally {
                pending?.let { withContext(NonCancellable + Dispatchers.IO) { it.discard() } }
                if (projectEditJob === coroutineContext[Job]) {
                    projectEditJob = null
                    if (session == nativeSessionId) {
                        edit { copy(busy = false) }
                        if (inChat) _assistant.update { it.copy(operation = CraftAssistantOperation.IDLE, reviewingResult = false) }
                    }
                }
            }
        }
        projectEditJob = job
        job.start()
        return true
    }

    fun discardProjectEdit() {
        if (_projectEditReview.value?.busy == true) return
        projectEditJob?.cancel()
        clearVideoCopy()
    }

    private fun clearVideoCopy() {
        val pending = videoCopy
        videoCopy = null
        _projectEditReview.value = null
        if (pending != null) craftDraftPersistScope.launch { pending.copy.discard() }
    }

    fun applyProjectEdit() {
        val review = _projectEditReview.value ?: return
        val pending = videoCopy ?: return
        val workspace = _state.value ?: return
        if (review.busy || review.error != null || projectEditJob != null) return
        if (nativeSessionId != pending.session || !workspace.acceptsVideoEdit() || draftCount() != 0 ||
            workshopHandoffKey(workspace) != pending.target || openingProject || pickerStartInFlight ||
            _picker.value != null || processingPickerToken != null) {
            _projectEditReview.value = review.copy(error = "The project changed. Preview the edit again.")
            return
        }
        _projectEditReview.value = review.copy(busy = true)
        edit { copy(busy = true) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val published = withContext(Dispatchers.IO) { store.publishEditedCopy(pending.copy) }
                if (nativeSessionId == pending.session && videoCopy === pending && pending.messageId != null &&
                    !workshop.recordEditedCopy(published.id, pending.messageId)) {
                    _messages.tryEmit("Copy saved. The last chat request could not be carried over.")
                }
                refreshLibrary()
                if (nativeSessionId != pending.session || videoCopy !== pending) return@launch
                videoCopy = null
                _projectEditReview.value = null
                projectEditJob = null
                edit { copy(busy = false) }
                if (_assistantVisible.value) closeAssistant()
                openProject(published.id, null, followUp = review.followUp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (videoCopy === pending) _projectEditReview.value =
                    review.copy(error = e.message ?: "The edited copy could not be saved.")
            } finally {
                if (projectEditJob === coroutineContext[Job]) {
                    projectEditJob = null
                    if (nativeSessionId == pending.session) edit { copy(busy = false) }
                }
            }
        }
        projectEditJob = job
        job.start()
    }

    fun openAssistant() {
        val s = _state.value ?: return
        val item = project ?: return
        if (engine == null || nativeSessionId == null || s.busy || s.previewBusy || draftCount() != 0 || _assistantVisible.value ||
            (!s.photo && (!s.timelineSeekReady || s.playing)) ||
            pickerStartInFlight || processingPickerToken != null || _picker.value != null ||
            photoPlacementProcessing != null || openingProject || exportJob?.isActive == true || playback?.isActive == true) return
        val setup = AiModelDownloads.state.value
        photoPanelRanker.context(null)
        timelinePanelRanker.context(null)
        val backend = preferredAssistantBackend(setup)
        val targets = s.clips.filter { it.track.startsWith("V") && it.enabled == true &&
            it.trackEnabled == true && it.trackLocked == false }
        _assistant.value = CraftAssistantUiState(
            language = language,
            photo = s.photo,
            backend = backend,
            d3Available = assistantDecision.backendAvailable(CraftAssistantBackend.D3_EDGE),
            model = setup.status(backend),
            videoTargets = targets.map { CraftAssistantOption(it.id, "${it.track} · ${s.videoClipLabel(it)} · ${videoAssistantFrameTime(it.start)}") },
        )
        workshop.open(item.id, s.photo)
        _assistantVisible.value = true
        val explicitSound = s.clips.any { it.selected && it.track.startsWith("A") }
        prepareAssistant(targets.singleOrNull { it.selected }?.id ?: targets.singleOrNull()?.id?.takeUnless { explicitSound })
    }

    fun selectWorkshopCloud(model: WorkshopCloudModel) {
        if (workshopReady()) workshop.select(model)
    }

    fun selectWorkshopLocal(backend: CraftAssistantBackend) {
        if (!workshopReady() || !assistantDecision.backendAvailable(backend)) return
        workshop.select(null)
        val old = _assistant.value
        if (old.backend == backend) return
        AiModelDownloads.select(getApplication<Application>(), backend)
        _assistant.update { it.copy(backend = backend, model = AiModelDownloads.state.value.status(backend)) }
        if (!old.photo) prepareAssistant(old.videoTarget ?: _state.value?.clips?.singleOrNull { it.selected }?.id)
        warmAssistant()
    }

    fun sendWorkshopMessage(value: String): Boolean = sendWorkshopRequest(value, forceLocal = false)

    private fun sendWorkshopRequest(value: String, forceLocal: Boolean): Boolean {
        val text = value.trim().take(WorkshopCards.MAX_PROMPT)
        val workspace = _state.value ?: return false
        if (!workshopReady() || text.isEmpty()) return false
        val provider = workshopUi.value.provider
        val cloud = !forceLocal && provider.isCloud && provider in workshopCredentials.configured.value
        val explicit = WorkshopShortcut.recognizes(text)
        if (explicit || (!cloud && WorkshopShortcut.natural(text))) {
            if (!_assistant.value.contextCurrent || _assistant.value.selectedId != null || draftCount() != 0) {
                _assistant.update { it.copy(error = "Finish the current preview or select an editable clip first.") }
                return false
            }
            val needsMenu = WorkshopShortcut.isEdit(text) || WorkshopShortcut.naturalEdit(text)
            var proposals = emptyList<WorkshopCard>()
            assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = {
                if (proposals.isNotEmpty()) workshop.offers(proposals, text)
                else planWorkshopRequest(text)
            }) {
                val menu = if (needsMenu) workshopMenu(workspace, local = true) else null
                proposals = WorkshopShortcut.offers(text, workspace.photo, workshopContext(workspace, menu))
                if (proposals.isEmpty() && (explicit || !needsMenu ||
                        _assistant.value.model == CraftAssistantModelStatus.MISSING)) {
                    error(when {
                        workspace.exportRetryAvailable -> "Save or discard the previous export first."
                        workspace.photo -> "Try “Export as PNG” or name an available photo edit."
                        else -> "Check the clip, timing and effect names. Try “Play from the start” or “Export at 1080p”."
                    })
                }
            }
            return true
        }
        if (!workspace.photo && (text == "/demo" || text.startsWith("/demo "))) {
            if (_assistant.value.selectedId != null) {
                _assistant.update { it.copy(error = "Apply or discard your current preview first.") }
                return false
            }
            demoDirector.open(text.removePrefix("/demo").trim())
            return true
        }
        if (!workspace.photo && text == "/brag") return addLaunchVideo()
        if (!workspace.photo && text.startsWith("/brag ") && ('|' in text || !provider.isCloud)) {
            val story = BragStory.fromCommand(text)
            if (story == null) {
                _assistant.update { it.copy(error = "Open Launch video and add the hook, product, feature, benefit and closing line.") }
                return false
            }
            val message = workshop.addRecipe(launchCard().copy(story = story)) ?: return false
            val ui = _assistant.value
            val auto = !provider.isCloud && ui.model != CraftAssistantModelStatus.MISSING &&
                assistantDecision.backendAvailable(ui.backend)
            return previewLaunchVideo(WorkshopAction.Launch(story, auto), message to 0)
        }
        if (provider.isCloud && !forceLocal) {
            if (!cloud) return false
            return workshop.sendCloud(text, workspace.photo) { ref -> workshopCloudContext(workspace, ref) }
        }
        return planWorkshopRequest(text)
    }

    fun retryWorkshopReply() {
        val workspace = _state.value ?: return
        if (workshopReady() && workshopUi.value.provider in workshopCredentials.configured.value)
            workshop.retryCloud(workspace.photo) { ref -> workshopCloudContext(workspace, ref) }
    }

    fun stopWorkshopReply() {
        if (projectEditJob != null) {
            discardProjectEdit()
            return
        }
        if (workshopUi.value.cloudWorking) {
            workshop.stopCloud()
            return
        }
        if (_assistant.value.operation !in setOf(CraftAssistantOperation.RANKING, CraftAssistantOperation.PREVIEWING)) return
        assistantGeneration++
        assistantPreviewToken?.cancel()
        assistantJob?.cancel()
        if (_assistant.value.reviewingResult) {
            // Stopping the comparison must leave the already rendered receipt reviewable.
            finishLocalComparisonCancelled()
            return
        }
        workshop.finishLocal("Preview stopped.", review = false)
        _assistant.update { it.copy(status = null, previewCandidateId = null) }
    }

    fun addLaunchVideo(): Boolean {
        if (!workshopReady() || project?.photo != false) return false
        return workshop.addRecipe(launchCard()) != null
    }

    private fun launchCard() = WorkshopCard.Launch(
        aiText(language, "BRAG · Launch video", "BRAG · فيديو إطلاق", "BRAG · 发布短片")
    )

    fun addWorkshopRecipe() {
        val workspace = _state.value ?: return
        if (workshopReady()) workshop.addRecipe(WorkshopCard.Workflow(if (workspace.photo) "Photo edit" else "Timeline edit", workspace.photo))
    }

    fun useWorkshopRecipe(title: String, recipe: CraftEditRecipe) {
        val workspace = _state.value ?: return
        if (!workshopReady() || (recipe.kind == MediaProjectKind.PHOTO) != workspace.photo) return
        val message = workshop.addRecipe(WorkshopCard.Workflow(title, workspace.photo, recipe)) ?: return
        if (recipe.steps.none { it.tool == CraftRecipeTool.PHOTO_VECTORIZE })
            previewOfferedWorkshopRecipe(message, recipe)
    }

    private fun previewOfferedWorkshopRecipe(message: Long, recipe: CraftEditRecipe) {
        runWorkshopCard(message, 0, WorkshopAction.Workflow(recipe))
    }

    fun runWorkshopCard(messageId: Long, index: Int, action: WorkshopAction): Boolean {
        if (!workshopReady()) return false
        val workspace = _state.value ?: return false
        val card = workshop.card(messageId, index)?.takeIf { WorkshopCards.accepts(it, workspace.photo) } ?: return false
        val anchor = messageId to index
        return when (action) {
            is WorkshopAction.Reply -> if (card is WorkshopCard.Choices && workshopUi.value.provider.isCloud) {
                card.options.getOrNull(action.option)?.let { sendWorkshopMessage(it.reply) } == true
            } else false
            is WorkshopAction.Starter -> {
                val offered = card is WorkshopCard.Choices && CraftStarterTemplate.entries.any {
                    it.id in card.starterIds && it.recipe == action.recipe
                }
                if (offered) useWorkshopRecipe(action.title, action.recipe)
                offered
            }
            is WorkshopAction.Launch -> card is WorkshopCard.Launch &&
                !workspace.photo && previewLaunchVideo(action, anchor)
            is WorkshopAction.Request -> card is WorkshopCard.Request && planWorkshopRequest(action.instruction.trim().take(WorkshopCards.MAX_PROMPT), anchor)
            is WorkshopAction.Photo -> card is WorkshopCard.Photo && (action.monochrome || action.crop != WorkshopCrop.KEEP) &&
                previewWorkshopPhoto(card.title, anchor) { WorkshopNativeRecipes.photo(it, action) }
            is WorkshopAction.Timeline -> card is WorkshopCard.Timeline && WorkshopCards.validRange(action.from, action.to) &&
                previewWorkshopTimeline(card.title, anchor) { tools, timeline -> listOf(WorkshopNativeRecipes.timeline(tools, timeline, action)) }
            WorkshopAction.Playback, WorkshopAction.Export -> {
                if ((action == WorkshopAction.Playback) != (card is WorkshopCard.Playback) ||
                    (action == WorkshopAction.Export) != (card is WorkshopCard.Export)) return false
                if (!_assistant.value.contextCurrent || _assistant.value.selectedId != null ||
                    nativeSessionId == null || draftCount() != 0 ||
                    !workspace.allowsHandoff(card, workshopHandoffKey(workspace))) {
                    _assistant.update { it.copy(error = if (workspace.exportRetryAvailable)
                        "Save or discard the previous export first."
                    else "The project changed or an edit is pending. Finish the review and ask again.") }
                    return false
                }
                deliverWorkshopResult(card, workspace)
                true
            }
            WorkshopAction.TimelineOp -> {
                if (card !is WorkshopCard.TimelineOp || !card.matches(workshopContext(workspace, null))) {
                    _assistant.update { it.copy(error = "The selected clip or stack changed. Ask again.") }
                    return false
                }
                val clip = workspace.clips.singleOrNull { it.selected }?.id?.toLongOrNull() ?: return false
                val sequence = workspace.activeVideoSequenceId?.toLongOrNull() ?: return false
                val next = workshop.copyHandoff(messageId, index, workspace, workshopHandoffKey(workspace))
                reviewProjectEdit(workspace, card.operation(clip, sequence), card.title, next, messageId)
            }
            WorkshopAction.Native -> {
                if (card !is WorkshopCard.Native) return false
                if (card.photo) previewWorkshopPhoto(card.title, anchor) { tools ->
                    val catalog = checkNotNull(assistantContext).catalog
                    val steps = WorkshopNativeMenu.photo(photoMenuKey(catalog), tools).steps(card)
                    CraftCandidate("photo.workshop.native", card.title.take(90), steps.flatMap { it.edits })
                }
                else previewWorkshopTimeline(card.title, anchor, nativeChoices = true) { tools, timeline ->
                    WorkshopNativeMenu.video(videoMenuKey(timeline), tools, timeline).steps(card)
                }
            }
            is WorkshopAction.Workflow -> {
                if (card !is WorkshopCard.Workflow || (action.recipe.kind == MediaProjectKind.PHOTO) != workspace.photo) return false
                if (workspace.photo && action.recipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }) {
                    if (!action.confirmVector) return false
                    runWorkshopVectorizeRecipe(card.title, action.recipe)
                    return true
                }
                if (workspace.photo) previewWorkshopPhoto(card.title, anchor, action.recipe) { CraftRecipeCompiler.photo(action.recipe, it, card.title) }
                else {
                    val selection = workspace.clips.filter { it.selected && it.track.startsWith("V") }
                    // An explicit ambiguous selection must not fall back to another clip.
                    val selected = if (selection.isEmpty()) null else selection.singleOrNull()?.id?.toLongOrNull() ?: -1L
                    previewWorkshopTimeline(card.title, anchor, action.recipe) { tools, timeline ->
                        CraftRecipeCompiler.timeline(action.recipe, tools, timeline, selected)
                    }
                }
            }
        }
    }

    private fun workshopReady(): Boolean = _assistantVisible.value && _assistant.value.operation == CraftAssistantOperation.IDLE &&
        _state.value?.busy == false && !workshopUi.value.loading && !workshopUi.value.cloudWorking &&
        workshopUi.value.projectId == project?.id

    private fun planWorkshopRequest(text: String, anchor: Pair<Long, Int>? = null): Boolean {
        val ui = _assistant.value
        if (text.isBlank() || !ui.contextCurrent || ui.model == CraftAssistantModelStatus.MISSING ||
            !assistantDecision.backendAvailable(ui.backend) || !beginWorkshopPreview(text, ui.backend.label, anchor)) return false
        assistantInstruction(text)
        assistantSuggest()
        finishWorkshopNativeTurn()
        return true
    }

    private fun beginWorkshopPreview(text: String?, model: String?, anchor: Pair<Long, Int>?, recipe: CraftEditRecipe? = null): Boolean {
        if (!workshopReady() || !_assistant.value.contextCurrent || !workshop.startLocal(text, model, anchor, recipe)) return false
        timelinePlan = null
        timelineReceipt = null
        clearAssistantSelection()
        _assistant.update { it.copy(abstained = false, suggestedId = null, error = null, status = null) }
        return true
    }

    private fun finishWorkshopNativeTurn() {
        val ui = _assistant.value
        if (ui.operation != CraftAssistantOperation.IDLE) return
        val candidate = ui.candidates.firstOrNull { it.id == ui.selectedId }
        val canReview = candidate != null && ui.steps.isNotEmpty() && ui.previewCandidateId == candidate.id
        val text = ui.error ?: when {
            candidate != null && canReview -> "Review ${candidate.description.replaceFirstChar { it.lowercase() }} before applying."
            ui.abstained -> ui.status.orEmpty().ifBlank { "No edit was proposed. Try naming the change you want." }
            else -> "No preview is available for that request."
        }
        val generated = pendingAssistantReview?.recipe?.takeIf { canReview && ui.steps.all { it.enabled } && ui.planNotes.isEmpty() }
        val generatedTitle = generated?.steps?.take(3)?.joinToString(" + ") { it.tool.recipeToolLabel(ui.language) }
        workshop.finishLocal(text, canReview || ui.planNotes.isNotEmpty() || (ui.abstained && ui.candidates.isNotEmpty()),
            generated, generatedTitle ?: candidate?.description.orEmpty())
    }

    private fun previewWorkshopPhoto(title: String, anchor: Pair<Long, Int>, recipe: CraftEditRecipe? = null,
        compile: (CraftAgentToolbox) -> CraftCandidate): Boolean {
        val expected = assistantContext ?: return false
        if (!beginWorkshopPreview(null, null, anchor, recipe)) return false
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            val capture = currentPhotoAssistant(expected)
            val result = CraftPhotoAgent.toolbox(capture.context.catalog, capture.inspection, workshopFormats = true)
            val toolbox = result as? CraftPhotoAgentToolbox.Ready ?: error((result as CraftPhotoAgentToolbox.Blocked).reason)
            val candidate = compile(toolbox.toolbox)
            val presets = assistantCandidates.filter { it.id != candidate.id }
            val offer = CraftPhotoAgent.offerPlan(UUID.randomUUID().toString(), title,
                capture.context.catalog, toolbox, candidate, presets,
                _state.value?.let { craftAgentContextJson(craftAgentContextSnapshot(it)) } ?: buildJsonObject {})
            val ready = offer as? CraftPhotoAgentPlan.Ready ?: error((offer as CraftPhotoAgentPlan.Blocked).reason)
            if (ticket != assistantGeneration) return@assistantWork
            assistantOffer = ready.offer
            assistantCandidates = ready.candidates
            assistantPolicy = ready.policy
            showAssistantCandidate(candidate)
        }
        return true
    }

    private fun previewLaunchVideo(action: WorkshopAction.Launch, anchor: Pair<Long, Int>): Boolean {
        val item = project?.takeUnless { it.photo } ?: return false
        val session = nativeSessionId ?: return false
        val ui = _assistant.value
        if (!action.story.valid() || (action.auto && (ui.model == CraftAssistantModelStatus.MISSING ||
                !assistantDecision.backendAvailable(ui.backend)))) return false
        // This workflow inspects the whole sequence. It needs no assistant target clip.
        if (!workshopReady() || !workshop.startLocal(null, null, anchor, null)) return false
        timelinePlan = null
        timelineReceipt = null
        clearAssistantSelection()
        _assistant.update { it.copy(abstained = false, suggestedId = null, status = null, error = null) }
        val operation = if (action.auto) CraftAssistantOperation.RANKING else CraftAssistantOperation.PREPARING
        assistantWork(operation, afterSuccess = ::assistantPreview) { ticket ->
            val native = requireEngine()
            val timeline = CraftTimeline.parse(native.inspect()) ?: error("Add an editable video clip first.")
            val sequence = requireNotNull(timeline.sequenceId) { "Open a video sequence first." }
            val story = if (action.auto) {
                val request = action.story.request(item.id, timeline.revision, UUID.randomUUID().toString())
                val style = assistantDecision.rankChoices(request, ui.backend).selectedCandidateId
                    ?: error("The local model did not pick a style. Choose one to preview.")
                action.story.copy(style = style)
            } else action.story
            val edit = story.edit(sequence)
            val layout = native.bragStoryboard(edit.parameters.toString(), timeline.revision)
            val launch = CraftLaunchReview.read(story, layout, timeline.ticksPerFrame)
            val label = "BRAG · ${story.style} · ${story.beats[1]}"
            val step = CraftAgentStep("launch_story", label, 1.0, true, listOf(edit))
            val plan = CraftTimelineAssistantPlan(item.id, session, assistantReviews.documentHash(item),
                timeline, listOf(step), emptyList(), launch = launch)
            requireCurrentTimeline(plan)
            if (ticket != assistantGeneration) return@assistantWork
            val candidate = CraftCandidate(CraftAgentToolbox.PLAN_ID, label, step.edits)
            timelinePlan = plan
            assistantCandidates = listOf(candidate)
            showAssistantCandidate(candidate)
            _assistant.update { it.copy(contextCurrent = true, launch = launch) }
        }
        return true
    }

    fun reviewLaunchScene(index: Int) {
        val plan = timelinePlan ?: return
        val launch = plan.launch ?: return
        if (!workshopReady() || index !in launch.cues.indices || _assistant.value.steps.singleOrNull()?.enabled != true) return
        val focused = launch.copy(focus = index)
        timelineReceipt = null
        timelinePlan = plan.copy(launch = focused)
        _assistant.update { it.copy(launch = focused, previewCandidateId = null, after = null) }
        assistantPreview()
    }

    private fun previewWorkshopTimeline(title: String, anchor: Pair<Long, Int>, recipe: CraftEditRecipe? = null,
        nativeChoices: Boolean = false,
        compile: (CraftAgentToolbox, CraftTimeline) -> List<CraftAgentStep>): Boolean {
        val item = project ?: return false
        val session = nativeSessionId ?: return false
        if (!beginWorkshopPreview(null, null, anchor, recipe)) return false
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            val native = requireEngine()
            val timeline = CraftTimeline.parse(native.inspect(), followSelection = true)
                ?: error("Select one editable picture clip in Cut first.")
            val commands = native.commands().filter { it.enabled && it.journal && it.previewable }.map { it.id }.toSet()
            val effects = if (nativeChoices) decisionEffects(native) else null
            val toolbox = CraftVideoTools.toolbox(commands, timeline, effects) ?: error("No compatible edits for this selection.")
            val steps = compile(toolbox, timeline)
            val plan = CraftTimelineAssistantPlan(item.id, session, assistantReviews.documentHash(item), timeline, steps, emptyList(), recipe = recipe, strict = nativeChoices || recipe != null)
            requireCurrentTimeline(plan)
            if (ticket != assistantGeneration) return@assistantWork
            val candidate = CraftCandidate(CraftAgentToolbox.PLAN_ID, title.take(90), steps.flatMap { it.edits })
            timelinePlan = plan
            assistantCandidates = listOf(candidate)
            showAssistantCandidate(candidate)
            _assistant.update { it.copy(steps = steps.mapIndexed { index, step -> CraftAssistantStep(index, step.label, true) },
                timelineRanges = plan.ranges(steps.indices.toList())) }
        }
        return true
    }

    // Opaque, local-only card binding. Reopening the editor requires a fresh native menu.
    private fun menuKey(vararg parts: Any?): String = java.util.UUID.nameUUIDFromBytes(
        (listOf(nativeSessionId) + parts).joinToString("\u0000").encodeToByteArray()
    ).toString()

    private fun workshopHandoffKey(state: CraftWorkspaceState) = menuKey(
        state.projectId, state.photo, state.revision, state.activeVideoSequenceId, state.time, state.duration,
        state.clips.filter { it.selected }.map { it.id }, state.layers.filter { it.selected }.map { it.id },
    )

    private fun photoMenuKey(catalog: dev.hearth.core.automation.CraftCatalog) =
        menuKey(catalog.revision, catalog.contextToken)

    private fun videoMenuKey(timeline: CraftTimeline) = menuKey(timeline.sequenceId, timeline.revision,
        timeline.playhead, timeline.selectedClipId, timeline.audio?.clipId, timeline.soundOnlySelection)

    private suspend fun workshopMenu(state: CraftWorkspaceState, local: Boolean = false): WorkshopNativeMenu? {
        if (!_assistant.value.contextCurrent || (!local && workshopUi.value.cloudModel?.genUi != true)) return null
        if (state.photo) {
            val current = currentPhotoAssistant(assistantContext ?: return null)
            val catalog = current.context.catalog
            val ready = CraftPhotoAgent.toolbox(catalog, current.inspection, workshopFormats = true)
                as? CraftPhotoAgentToolbox.Ready ?: return null
            return WorkshopNativeMenu.photo(photoMenuKey(catalog), ready.toolbox)
        }
        val native = requireEngine()
        val (inspection, commands) = native.transaction { native.inspect() to native.commands() }
        val timeline = CraftTimeline.parse(inspection, followSelection = true) ?: return null
        val allowed = commands.filter { it.enabled && it.journal && it.previewable }.map { it.id }.toSet()
        val tools = CraftVideoTools.toolbox(allowed, timeline, decisionEffects(native)) ?: return null
        return WorkshopNativeMenu.video(videoMenuKey(timeline), tools, timeline)
    }

    private suspend fun workshopCloudContext(initial: CraftWorkspaceState, ref: String?): JsonObject {
        val session = nativeSessionId
        val state = if (ref == null) initial else {
            val current = checkNotNull(_state.value)
            val clip = initial.workshopClips().singleOrNull { it.ref == ref && it.editable }
                ?: error("Select an available clip.")
            check(!current.photo && project?.id == initial.projectId && current.revision == initial.revision &&
                current.activeVideoSequenceId == initial.activeVideoSequenceId && _assistantVisible.value &&
                workshopUi.value.cloudWorking && _assistant.value.selectedId == null &&
                _assistant.value.operation == CraftAssistantOperation.IDLE && clip in current.workshopClips()) {
                "The selection changed. Ask again."
            }
            if (current.clips.singleOrNull { it.selected }?.id != clip.id) {
                prepareAssistant(clip.id)
                assistantJob?.join()
            }
            checkNotNull(_state.value).also { updated ->
                check(updated.clips.singleOrNull { it.selected }?.id == clip.id && _assistant.value.contextCurrent &&
                    !updated.busy && session == nativeSessionId) { "Could not focus this clip. Select it in Cut." }
            }
        }
        val menu = workshopMenu(state)
        check(session == nativeSessionId && state.projectId == project?.id && _assistantVisible.value)
        return workshopContext(state, menu)
    }

    private fun workshopContext(state: CraftWorkspaceState, menu: WorkshopNativeMenu?): JsonObject =
        buildJsonObject {
            putJsonObject("_tools") {
                // Include catalog names and two availability bits only. Native parameters,
                // disabled reasons, filenames and document identifiers stay in the editor.
                if (state.tools.isNotEmpty()) putJsonObject("catalog") {
                    state.tools.forEach { tool ->
                        put(tool.id, (if (tool.enabled) 1 else 0) + (if (tool.previewable) 2 else 0))
                    }
                }
                if (!state.photo) {
                    put("curveEligible", state.chatCurveEligible())
                    put("effects", state.chatEffects())
                }
                if (menu == null) putJsonArray("recipes") {}
                else menu.snapshot().forEach { (key, value) -> put(key, value) }
                put("handoffTarget", workshopHandoffKey(state))
            }
            val snapshot = craftAgentContextSnapshot(state)
            craftAgentContextJson(snapshot).forEach { (key, value) -> put(key, value) }
            put("nativeReady", _assistant.value.contextCurrent)
            put("pendingReview", _assistant.value.selectedId != null)
            if (state.photo) put("layers", state.layers.size)
            else {
                putJsonArray("clips") { state.workshopClips().forEach { add(it.publicFacts()) } }
                put("audioClips", state.clips.count { it.track.startsWith("A") })
                put("pictureClips", state.clips.count { it.track.startsWith("V") })
                snapshot.timeline?.positionTicks?.let { put("positionSeconds", it / WORKSHOP_TICKS_PER_SECOND) }
                snapshot.timeline?.durationTicks?.let { put("durationSeconds", it / WORKSHOP_TICKS_PER_SECOND) }
                state.clips.singleOrNull { it.selected && it.track.startsWith("V") }?.let {
                    put("selectedDurationSeconds", it.duration / WORKSHOP_TICKS_PER_SECOND)
                }
            }
            if (!state.photo) putJsonArray("pictureRangesSeconds") {
                state.clips.asSequence().filter { it.track.startsWith("V") && it.enabled == true &&
                    it.trackEnabled == true && it.trackLocked == false &&
                    it.start >= 0 && it.duration in 1L..(Long.MAX_VALUE - it.start) }.take(6).forEach { clip ->
                    add(buildJsonObject {
                        put("from", clip.start / WORKSHOP_TICKS_PER_SECOND)
                        put("to", (clip.start + clip.duration) / WORKSHOP_TICKS_PER_SECOND)
                        put("selected", clip.selected)
                    })
                }
            }
        }

    /**
     * A step ahead of the request: while the person is still typing, D3 is verified, loaded and
     * its weights are paged in. A failure here is silent; the real request reports it.
     */
    private fun warmAssistant() {
        val selected = _assistant.value.backend
        if (!assistantDecision.backendAvailable(selected) ||
            AiModelDownloads.state.value.status(selected) == CraftAssistantModelStatus.MISSING) return
        assistantWarmJob?.cancel()
        assistantWarmJob = viewModelScope.launch {
            try {
                assistantDecision.warm(selected)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    internal fun selectVideoEditTarget(id: String) {
        if (!workshopReady() || _assistant.value.photo || _assistant.value.selectedId != null) return
        val target = _state.value?.clips?.singleOrNull { it.id == id } ?: return
        if ((target.track.startsWith("V") || target.track.startsWith("A")) && target.enabled == true &&
            target.trackEnabled == true && target.trackLocked == false) prepareAssistant(id)
    }

    fun assistantVideoTarget(id: String) {
        if (!_assistantVisible.value || _assistant.value.photo ||
            _assistant.value.operation != CraftAssistantOperation.IDLE ||
            _assistant.value.videoTargets.none { it.id == id }) return
        prepareAssistant(id)
    }

    private fun prepareAssistant(clipId: String?) {
        rankedTimelineAlternatives = emptyMap()
        val item = project ?: return
        val native = engine ?: return
        val session = nativeSessionId ?: return
        assistantContext = null
        assistantOffer = null
        assistantCandidates = emptyList()
        assistantReceipt = null
        videoAssistant = null
        videoAssistantOffer = null
        videoAssistantReview = null
        timelinePlan = null
        timelineReceipt = null
        assistantDocumentHash = null
        assistantTarget = null
        pendingAssistantReview = null
        _assistant.update { it.copy(contextCurrent = false, candidates = emptyList(), selectedId = null,
            suggestedId = null, abstained = false, before = null, after = null, previewCandidateId = null, steps = emptyList(),
            photoReview = null, videoTarget = clipId, timelineReview = null, timelineRanges = emptyMap(),
            timelinePreviewTick = null, launch = null, status = null) }
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            val draft = assistantReviews.read(item)
            val lastApplied = assistantReviews.read(item, applied = true)
            if (ticket != assistantGeneration) return@assistantWork
            pendingAssistantReview = draft
            _assistant.update { it.copy(hasSavedDraft = draft != null, staleDraft = draft?.steps.orEmpty(),
                lastApplied = lastApplied?.steps.orEmpty()) }
            suspend fun prepareTimeline() {
                // Timeline planning stays available even without an eligible clip offer.
                val timeline = CraftTimeline.parse(native.inspect(), followSelection = true)
                val before = timeline?.let { native.frame(it.reviewTick, 720).asImageBitmap() }
                if (ticket != assistantGeneration) return
                _assistant.update { it.copy(contextCurrent = timeline != null, before = before,
                    status = if (timeline == null) "Add a video clip to the timeline first." else null) }
            }
            if (!item.photo && clipId == null) {
                prepareTimeline()
                return@assistantWork
            }
            val hash = assistantReviews.documentHash(item)
            if (item.photo) {
                val capture = capturePhotoAssistant()
                val plan = CraftPhotoAgent.prepare(UUID.randomUUID().toString(), "Review photo edits", capture.context.catalog, capture.inspection)
                val ready = plan as? CraftPhotoAgentPlan.Ready ?: error((plan as CraftPhotoAgentPlan.Blocked).reason)
                val before = native.frame(0, 720).asImageBitmap()
                val current = currentPhotoAssistant(capture.context)
                if (ticket != assistantGeneration) return@assistantWork
                assistantContext = current.context
                assistantOffer = ready.offer
                assistantPolicy = ready.policy
                assistantCandidates = ready.candidates
                assistantTarget = current.context.catalog.contextToken
                val canvas = (CraftPhotoAgent.inspect(current.inspection) as? CraftPhotoAgentInspection.Ready)?.context
                    ?: error("The photo review needs a current canvas")
                val review = CraftAssistantPhotoReview(canvas.width, canvas.height)
                    .candidate(current.context.catalog, null)
                _assistant.update { it.copy(before = before, photoReview = review) }
            } else {
                // A setup selection is native session UI state. No editing command is run here.
                val target = requireNotNull(clipId)
                native.execute("timeline.select", buildJsonObject {
                    put("clips", buildJsonArray { add(idValue(target)) })
                    put("linked", false)
                }.toString())
                refresh()
                if (_state.value?.clips?.any { it.id == target && it.track.startsWith("A") } == true) {
                    prepareTimeline()
                    return@assistantWork
                }
                val gate = object : CraftVideoAssistantEditorGate {
                    override suspend fun <T> exclusive(block: suspend () -> T): T = native.transaction {
                        check(engine === native && project?.id == item.id && nativeSessionId == session) {
                            "The video session changed; request a new suggestion."
                        }
                        block()
                    }
                }
                val identity = CraftVideoAssistantIdentity("filmcraft:${BuildConfig.FILMCRAFT_REVISION};hearth-adapter:1", item.id, session)
                val coordinator = CraftVideoAssistantCoordinator(gate, CraftVideoAssistantNativePort(native, identity) {
                    engine === native && project?.id == item.id && nativeSessionId == session
                })
                val offer = try {
                    coordinator.prepare("Review timeline edits")
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    prepareTimeline()
                    return@assistantWork
                }
                if (ticket != assistantGeneration) return@assistantWork
                videoAssistant = coordinator
                videoAssistantOffer = offer
                assistantCandidates = offer.candidates
                assistantTarget = offer.target
                _assistant.update { it.copy(before = offer.before.asImageBitmap()) }
            }
            assistantDocumentHash = hash
            val restored = assistantCandidates.firstOrNull {
                draft?.candidateId == it.id && draft.documentHash == hash &&
                    draft.target == assistantTarget && draft.signature == assistantReviews.signature(it) &&
                    draft.steps.size == it.reviewSteps().size
            }
            _assistant.update {
                it.copy(contextCurrent = true,
                    candidates = assistantCandidates.map { candidate -> CraftAssistantOption(candidate.id, candidate.description) },
                    selectedId = restored?.id,
                    steps = if (restored != null) requireNotNull(draft).steps else emptyList(),
                    photoReview = assistantContext?.catalog?.let { catalog ->
                        it.photoReview?.candidate(catalog, restored)
                    },
                    staleDraft = if (restored != null) emptyList() else it.staleDraft,
                    status = if (restored != null) "Saved review restored." else null)
            }
        }
    }

    fun assistantInstruction(value: String) {
        if (_assistant.value.operation != CraftAssistantOperation.IDLE) return
        _assistant.update { it.copy(instruction = value.take(4096)) }
    }

    fun assistantUseImage(value: Boolean) {
        if (_assistant.value.operation != CraftAssistantOperation.IDLE) return
        _assistant.update { it.copy(useImage = value) }
    }

    fun assistantSuggest() {
        val text = _assistant.value.instruction.trim()
        val backend = _assistant.value.backend
        if (!_assistantVisible.value || !_assistant.value.contextCurrent ||
            _assistant.value.operation != CraftAssistantOperation.IDLE || text.isBlank() ||
            AiModelDownloads.state.value.status(backend) == CraftAssistantModelStatus.MISSING ||
            !assistantDecision.backendAvailable(backend)) return
        val uiContext = _state.value?.let { craftAgentContextJson(craftAgentContextSnapshot(it)) } ?: return
        if (!_assistant.value.photo) {
            suggestTimelinePlan(text, backend)
            return
        }
        val expected = assistantContext ?: return
        _assistant.update { it.copy(planNotes = emptyList()) }
        assistantWork(CraftAssistantOperation.RANKING, afterSuccess = ::previewSuggestion) { ticket ->
            val capture = requireEngine().transaction { currentPhotoAssistant(expected) }
            val plan = CraftPhotoAgent.prepare(UUID.randomUUID().toString(), text, capture.context.catalog, capture.inspection, uiContext)
            val ready = plan as? CraftPhotoAgentPlan.Ready ?: error((plan as CraftPhotoAgentPlan.Blocked).reason)
            var image: File? = null
            var previewLease: CraftAssistantPreviewFiles.Lease? = null
            try {
                if (_assistant.value.useImage) {
                    // Measured on the S22: a 320 px preview names the same edits as 448 px and
                    // costs a third less time per plan. EmbeddingGemma keeps its 720 px input.
                    val side = if (backend == CraftAssistantBackend.D3_EDGE) 320 else 720
                    val bitmap = requireEngine().frame(0, side)
                    withContext(Dispatchers.IO) {
                        val lease = CraftAssistantPreviewFiles.create(getApplication<Application>().cacheDir)
                        previewLease = lease
                        val file = lease.file
                        image = file
                        java.nio.file.Files.newOutputStream(file.toPath(), java.nio.file.StandardOpenOption.WRITE,
                            java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.LinkOption.NOFOLLOW_LINKS).use { output ->
                            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
                        }
                    }
                }
                if (backend == CraftAssistantBackend.D3_EDGE) {
                    // D3 composes its own plan from the engine's tools and sets their amounts,
                    // instead of ranking a fixed list of presets.
                    val tools = CraftPhotoAgent.toolbox(capture.context.catalog, capture.inspection, localInstruction = text)
                    val offered = tools as? CraftPhotoAgentToolbox.Ready
                        ?: error((tools as CraftPhotoAgentToolbox.Blocked).reason)
                    // Planned part by part: measured on 21 photo requests, 20 right against 13 as a whole.
                    val request = offered.toolbox.planRequest(text, CraftPhotoAgent.planState(offered.context), maxSteps = 6, byPart = true)
                    val composed = offered.toolbox.compose(assistantDecision.plan(request.toString(), image))
                    requireEngine().transaction { currentPhotoAssistant(expected) }
                    if (ticket != assistantGeneration) return@assistantWork
                    val planned = composed.candidate
                    if (planned != null) {
                        val offer = CraftPhotoAgent.offerPlan(UUID.randomUUID().toString(), text,
                            capture.context.catalog, offered, planned, ready.candidates, uiContext)
                        val accepted = offer as? CraftPhotoAgentPlan.Ready
                            ?: error((offer as CraftPhotoAgentPlan.Blocked).reason)
                        assistantOffer = accepted.offer
                        assistantPolicy = accepted.policy
                        assistantCandidates = accepted.candidates
                        showAssistantCandidate(planned, suggested = true)
                    } else {
                        clearAssistantSelection()
                    }
                    val seconds = String.format(java.util.Locale.US, "%.1f", composed.elapsedMs / 1000.0)
                    fun edits(count: Int) = if (count == 1) "1 edit" else "$count edits"
                    _assistant.update { it.copy(
                        model = CraftAssistantModelStatus.VERIFIED,
                        suggestedId = planned?.id,
                        abstained = planned == null,
                        // Edits the model rated but would not add itself start switched off.
                        steps = planned?.reviewSteps(composed.enabledEdits) ?: it.steps,
                        planNotes = composed.notes,
                        status = when {
                            planned == null -> "D3 kept the photo unchanged. Rephrase the request or choose an edit."
                            composed.planned == 0 -> "D3 is not sure an edit is needed. Its closest ideas are listed, switched off."
                            composed.suggested == 0 -> "D3 planned ${edits(composed.planned)} in $seconds s."
                            else -> "D3 planned ${edits(composed.planned)} in $seconds s and suggests ${composed.suggested} more, switched off."
                        },
                    ) }
                    return@assistantWork
                }
                val ranking = assistantDecision.rank(ready.offer, image, backend)
                requireEngine().transaction { currentPhotoAssistant(expected) }
                if (ticket != assistantGeneration) return@assistantWork
                val selected = ranking.selected
                assistantOffer = ready.offer
                assistantPolicy = ready.policy
                // Closest matches first, so an abstention still leaves a useful list to pick from.
                val order = ranking.result.ranked.map { it.candidateId }
                assistantCandidates = ready.candidates.sortedBy { candidate ->
                    order.indexOf(candidate.id).let { if (it < 0) Int.MAX_VALUE else it }
                }
                if (selected != null) showAssistantCandidate(selected, suggested = true) else clearAssistantSelection()
                _assistant.update { it.copy(
                    model = CraftAssistantModelStatus.VERIFIED,
                    candidates = assistantCandidates.map { option -> CraftAssistantOption(option.id, option.description) },
                    suggestedId = selected?.id,
                    abstained = selected == null,
                    status = ranking.result.abstentionReason ?: if (selected == null)
                        "The model kept the photo unchanged. You can still choose an edit." else null,
                ) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { previewLease?.close() }
            }
        }
    }

    /** Both local models review the same native timeline. Only D3 can compose arbitrary steps. */
    private fun suggestTimelinePlan(instruction: String, backend: CraftAssistantBackend) {
        val item = project ?: return
        val session = nativeSessionId ?: return
        assistantWork(CraftAssistantOperation.RANKING, afterSuccess = ::previewSuggestion) { ticket ->
            val native = requireEngine()
            val (inspection, commands) = native.transaction { native.inspect() to native.commands() }
            val timeline = CraftTimeline.parse(inspection, followSelection = true)
                ?: error("Select one editable picture clip in Cut first.")
            val toolbox = CraftVideoTools.toolbox(commands.filter { it.enabled && it.journal && it.previewable }.map { it.id }.toSet(),
                timeline, decisionEffects(native))
                ?: error("The video engine offers no edit the assistant can plan.")
            val documentHash = assistantReviews.documentHash(item)
            val useFrame = _assistant.value.useImage
            var alternatives = emptyList<CraftAgentStep>()
            val composed = when (backend) {
                CraftAssistantBackend.D3_EDGE -> {
                    val request = toolbox.planRequest(instruction, CraftVideoTools.state(timeline), maxSteps = 8, byPart = true)
                    val frame = if (useFrame) native.frame(timeline.reviewTick, 320) else null
                    toolbox.compose(withDecisionFrame(frame) { assistantDecision.plan(request.toString(), it) })
                }
                CraftAssistantBackend.EMBEDDING_GEMMA -> {
                    val choices = CraftVideoPalette(timeline, toolbox)
                        .shortlist(item.id, UUID.randomUUID().toString(), instruction, useFrame)
                        ?: error("No matching edit is available. Check the selection and put title text in quotes.")
                    val frame = if (useFrame) native.frame(timeline.reviewTick, 720) else null
                    val answer = withDecisionFrame(frame) { assistantDecision.rankChoices(choices.request, backend, it) }
                    alternatives = choices.alternatives(answer)
                    choices.review(answer)
                }
            }
            if (ticket != assistantGeneration || backend != _assistant.value.backend) return@assistantWork
            val plan = CraftTimelineAssistantPlan(item.id, session, documentHash, timeline, composed.steps, composed.notes,
                strict = backend == CraftAssistantBackend.EMBEDDING_GEMMA)
            requireCurrentTimeline(plan)
            val planned = composed.candidate
            timelineReceipt = null
            if (planned == null) {
                timelinePlan = null
                assistantCandidates = emptyList()
                clearAssistantSelection()
                rankedTimelineAlternatives = alternatives.mapIndexed { index, step ->
                    "local.$ticket.$index" to plan.copy(steps = listOf(step), notes = emptyList(), strict = true)
                }.toMap()
                val options = rankedTimelineAlternatives.map { (id, choice) ->
                    CraftAssistantOption(id, choice.steps.single().label)
                }
                _assistant.update { it.copy(model = CraftAssistantModelStatus.VERIFIED, candidates = options, suggestedId = null,
                    abstained = true,
                    status = composed.notes.joinToString(" ").ifBlank { "${backend.label} kept the video unchanged. Rephrase the request." }) }
                return@assistantWork
            }
            timelinePlan = plan
            assistantCandidates = listOf(planned)
            showAssistantCandidate(planned, suggested = true)
            val seconds = String.format(java.util.Locale.US, "%.1f", composed.elapsedMs / 1000.0)
            val enabled = composed.steps.indices.filter { composed.steps[it].confident }
            val count = runCatching { plan.commands(enabled).size }.getOrNull()
            _assistant.update { it.copy(
                model = CraftAssistantModelStatus.VERIFIED,
                suggestedId = planned.id,
                abstained = false,
                // One row for each step; a step may be many engine commands.
                steps = composed.steps.mapIndexed { index, step -> CraftAssistantStep(index, step.label, step.confident, CraftVideoTools.reviewedFilmLook(step)) },
                timelineRanges = plan.ranges(enabled),
                // A part of the request that led to nothing is said, not dropped.
                status = if (backend == CraftAssistantBackend.EMBEDDING_GEMMA)
                    "EmbeddingGemma 2 suggested ${planned.description} in $seconds s."
                else "D3 planned ${composed.planned} ${if (composed.planned == 1) "step" else "steps"}, " +
                    (if (count == null) "checking step compatibility." else "$count engine ${if (count == 1) "command" else "commands"}, in $seconds s.") +
                    composed.notes.joinToString("") { " $it" },
            ) }
        }
    }

    private suspend fun requireCurrentTimeline(plan: CraftTimelineAssistantPlan) {
        val current = CraftTimeline.parse(requireEngine().inspect(), followSelection = plan.launch == null)
        check(project?.id == plan.projectId && nativeSessionId == plan.sessionId &&
            current != null && current.revision == plan.timeline.revision && current.sequenceId == plan.timeline.sequenceId &&
            (current.playhead == plan.timeline.playhead || plan.steps.none {
                it.toolId in setOf("split_clip", "move_clip", "slip_source")
            }) &&
            (plan.launch != null || (current.selectedClipId == plan.timeline.selectedClipId && current.audio == plan.timeline.audio &&
                current.soundOnlySelection == plan.timeline.soundOnlySelection))) {
            "The timeline changed. Request a fresh review."
        }
    }

    /** Renders the switched-on steps in a copy of the timeline inside the engine. */
    private fun previewTimelinePlan(plan: CraftTimelineAssistantPlan, onRendered: (() -> Unit)?) {
        val steps = _assistant.value.steps
        val wanted = steps.filter { it.enabled }.map { it.index }
        timelineReceipt = null
        _assistant.update { it.copy(after = it.after.takeIf { wanted.isNotEmpty() },
            previewCandidateId = null, timelineReview = null, status = null) }
        assistantWork(CraftAssistantOperation.PREVIEWING, afterSuccess = onRendered) { ticket ->
            requireCurrentTimeline(plan)
            val item = requireNotNull(project)
            if (wanted.isEmpty()) {
                saveTimelineReview(item, plan, steps, emptyList())
                if (ticket != assistantGeneration) return@assistantWork
                _assistant.update { it.copy(hasSavedDraft = true, staleDraft = emptyList(),
                    status = "Enable a step to preview and apply it.") }
                return@assistantWork
            }
            val native = requireEngine()
            var tick = plan.previewTick(wanted)
            val refused = LinkedHashMap<Int, String>()
            var renderedCommands = emptyList<CraftProposedEdit>()
            val token = CraftPreviewCancellation(photo = false)
            assistantPreviewToken = token
            val after = try {
                suspend fun render(commands: List<CraftProposedEdit>, at: Long): android.graphics.Bitmap {
                    check(commands.isNotEmpty()) { "The enabled steps make no edit." }
                    return native.preview(commands.map { CraftEdit(it.commandId, it.parameters) }, plan.timeline.revision, at, 720, token)
                }
                try {
                    renderedCommands = plan.commands(wanted)
                    render(renderedCommands, tick)
                } catch (whole: Exception) {
                    if (whole is CancellationException || plan.strict) throw whole
                    // Retain only steps the engine successfully rendered together.
                    val accepted = mutableListOf<Int>()
                    var last: android.graphics.Bitmap? = null
                    for (index in wanted) {
                        try {
                            val batch = plan.commands(accepted + index)
                            val at = plan.previewTick(accepted + index)
                            last = render(batch, at)
                            renderedCommands = batch
                            tick = at
                            accepted += index
                        } catch (single: Exception) {
                            if (single is CancellationException) throw single
                            refused[index] = single.message ?: "refused"
                        }
                    }
                    last ?: throw whole
                }
            } finally {
                if (assistantPreviewToken === token) assistantPreviewToken = null
                token.close()
            }
            val accepted = wanted.filterNot { it in refused }
            val originalTick = plan.trimTicks(accepted)?.first ?: tick
            val previous = lastOriginal?.takeIf {
                it.session == plan.sessionId && it.sequence == plan.timeline.sequenceId &&
                    it.revision == plan.timeline.revision && it.tick == originalTick
            }?.image?.get()
            val before = previous ?: native.frame(originalTick, 720).asImageBitmap()
            requireCurrentTimeline(plan)
            if (ticket != assistantGeneration) return@assistantWork
            lastOriginal = OriginalFrame(plan.sessionId, plan.timeline.sequenceId, plan.timeline.revision,
                originalTick, java.lang.ref.WeakReference(before))
            val reviewedSteps = steps.map { step -> if (step.index in refused) step.copy(enabled = false) else step }
            val review = saveTimelineReview(item, plan, reviewedSteps, renderedCommands)
            if (ticket != assistantGeneration) return@assistantWork
            timelineReceipt = CraftTimelineAssistantReceipt(plan, accepted, renderedCommands, review)
            _assistant.update { state -> state.copy(
                before = before, after = after.asImageBitmap(), previewCandidateId = CraftAgentToolbox.PLAN_ID,
                steps = reviewedSteps, hasSavedDraft = true, staleDraft = emptyList(),
                timelineRanges = plan.ranges(accepted), timelinePreviewTick = tick,
                status = if (refused.isEmpty()) "Preview rendered by the video engine." + plan.notes.joinToString("") { " $it" }
                    else "The engine refused ${refused.size} of ${wanted.size} steps and they are switched off: " +
                        refused.entries.joinToString("; ") { (index, why) -> "${index + 1}. ${why.take(120)}" },
            ) }
            recordAssistant(CraftTracePhase.PREVIEW_RENDERED, CraftAgentToolbox.PLAN_ID)
        }
    }

    private suspend fun saveTimelineReview(
        item: CraftProject,
        plan: CraftTimelineAssistantPlan,
        steps: List<CraftAssistantStep>,
        commands: List<CraftProposedEdit>,
    ): CraftSavedAssistantReview {
        val enabled = steps.filter { it.enabled }.map { it.index }
        val reusable = if (plan.launch != null) null else {
            plan.recipe?.let { recipe -> runCatching { CraftEditRecipe(enabled.map { recipe.steps[it] }) }.getOrNull() }
                ?: CraftRecipeCompiler.captureTimeline(enabled.map { plan.steps[it] }, plan.timeline)
        }
        val review = CraftSavedAssistantReview(CraftAgentToolbox.PLAN_ID, assistantReviews.signature(commands),
            plan.documentHash, "timeline:${plan.timeline.sequenceId ?: "active"}:${plan.timeline.revision}", steps, reusable)
        if (pendingAssistantReview != review) assistantReviews.save(item, review)
        pendingAssistantReview = review
        return review
    }

    /** One engine call applies every switched-on step as a single undo step. */
    private fun applyTimelinePlan(plan: CraftTimelineAssistantPlan) {
        val item = project ?: return
        val steps = _assistant.value.steps
        val wanted = steps.filter { it.enabled }.map { it.index }
        val receipt = timelineReceipt?.takeIf {
            it.plan === plan && it.enabled == wanted && it.review.steps == steps && it.review == pendingAssistantReview
        } ?: return
        val followUp = _state.value?.let { workshop.reviewHandoff(it, workshopHandoffKey(it)) }
        assistantWork(CraftAssistantOperation.APPLYING, afterSuccess = { prepareWorkshopAfterApply(followUp) }) { ticket ->
            requireCurrentTimeline(plan)
            _assistant.update { it.copy(contextCurrent = false, after = null, previewCandidateId = null, timelineReview = null) }
            timelineReceipt = null
            requireEngine().apply(receipt.commands.map { CraftEdit(it.commandId, it.parameters) }, plan.timeline.revision)
            timelinePlan = null
            recordAssistant(CraftTracePhase.APPLIED, CraftAgentToolbox.PLAN_ID)
            completeAssistantApply(item, receipt.review, ticket,
                "Applied ${wanted.size} ${if (wanted.size == 1) "step" else "steps"}, ${receipt.commands.size} engine commands")
        }
    }

    private fun previewSuggestion() {
        val ui = _assistant.value
        if (ui.suggestedId == null) return
        val visual = ui.photo || timelinePlan?.steps?.any {
            it.toolId !in setOf("volume", "mute", "slow_motion", "speed_up", "speed_ramp", "reverse",
                "trim_start", "trim_end", "split_clip", "move_clip", "slip_source") && !it.toolId.startsWith("audio_")
        } == true
        _assistant.update { it.copy(hasVisualTarget = visual) }
        renderAssistantPreview {
            if (visual && ui.useImage) reviewLocalPreview()
        }
    }

    private data class LocalTrial(
        val choice: CraftCandidate,
        val edits: List<CraftProposedEdit>,
        val revision: ULong,
        val tick: Long,
        val photoOffer: CraftPhotoAgentPlan.Ready? = null,
        val timeline: CraftTimelineAssistantPlan? = null,
    )

    /** Retain the current receipt until a same-target alternative wins both visual comparisons. */
    fun reviewLocalPreview(stronger: Boolean? = null) {
        val ui = _assistant.value
        val original = ui.before ?: return
        val current = ui.after ?: return
        val candidate = assistantCandidates.singleOrNull { it.id == ui.selectedId } ?: return
        if (!workshopReady() || workshopUi.value.provider.isCloud || !ui.contextCurrent || !ui.hasVisualTarget ||
            ui.previewCandidateId != candidate.id || ui.suggestedId != candidate.id || ui.instruction.isBlank() ||
            ui.steps.none { it.enabled } || !assistantDecision.backendAvailable(ui.backend)) return
        val photoContext = assistantContext
        val plan = timelinePlan
        val native = requireEngine()
        val session = nativeSessionId ?: return
        val item = project ?: return
        var winning: LocalTrial? = null
        var report = LocalPreviewReport(ui.backend, null)
        _assistant.update { it.copy(reviewingResult = true) }
        assistantWork(CraftAssistantOperation.RANKING, afterSuccess = {
            val trial = winning
            if (trial == null) _assistant.update { it.copy(visualReview = report) }
            else {
                // Route the winner through normal rendering, recipe capture and receipt validation.
                trial.photoOffer?.let { offered ->
                    assistantOffer = offered.offer
                    assistantPolicy = offered.policy
                }
                timelinePlan = trial.timeline
                timelineReceipt = null
                assistantCandidates = listOf(trial.choice)
                showAssistantCandidate(trial.choice, suggested = true)
                trial.timeline?.let { revised ->
                    val step = revised.steps.single()
                    _assistant.update { it.copy(
                        steps = listOf(CraftAssistantStep(0, step.label, true, CraftVideoTools.reviewedFilmLook(step))),
                        timelineRanges = revised.ranges(listOf(0)),
                    ) }
                }
                renderAssistantPreview {
                    _assistant.update { it.copy(visualReview = report, hasVisualTarget = true) }
                    workshop.refreshLocalRecipe(pendingAssistantReview?.recipe)
                }
            }
        }) { ticket ->
            suspend fun checkCurrent() {
                currentCoroutineContext().ensureActive()
                val live = _assistant.value
                check(ticket == assistantGeneration && session == nativeSessionId && item.id == project?.id &&
                    live.backend == ui.backend && live.contextCurrent && live.after === current &&
                    live.before === original && live.selectedId == candidate.id && live.previewCandidateId == candidate.id &&
                    live.steps == ui.steps && !workshopUi.value.provider.isCloud) { "Request a fresh preview." }
                native.transaction {
                    if (ui.photo) currentPhotoAssistant(requireNotNull(photoContext))
                    else requireCurrentTimeline(requireNotNull(plan))
                }
            }
            checkCurrent()
            try {
                val variants = if (ui.steps.size == 1 && ui.steps.single().enabled)
                    native.transaction { localTrials(ui, candidate, photoContext, plan) }
                else emptyMap()
                val answer = reviewLocalRenders(
                    original, current, ui.backend, stronger, variants::get,
                    render = { trial ->
                        checkCurrent()
                        val token = CraftPreviewCancellation(photo = ui.photo)
                        assistantPreviewToken = token
                        try {
                            native.transaction {
                                native.preview(trial.edits.map { CraftEdit(it.commandId, it.parameters) },
                                    trial.revision, trial.tick, 720, token).asImageBitmap()
                            }
                        } finally {
                            if (assistantPreviewToken === token) assistantPreviewToken = null
                            token.close()
                        }
                    },
                    compare = { first, second ->
                        checkCurrent()
                        withDecisionFrame(first.asAndroidBitmap()) { left ->
                            withDecisionFrame(second.asAndroidBitmap()) { right ->
                                assistantDecision.comparePreviews(ui.backend, ui.instruction,
                                    requireNotNull(left), requireNotNull(right))
                            }
                        }
                    },
                )
                report = answer.first
                winning = answer.second
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed comparison cannot invalidate an otherwise usable rendered preview.
                report = LocalPreviewReport(ui.backend, null)
            }
            checkCurrent()
        }
    }

    private suspend fun localTrials(
        ui: CraftAssistantUiState, candidate: CraftCandidate, photoContext: CraftPhotoAssistantContext?,
        plan: CraftTimelineAssistantPlan?,
    ): Map<Boolean, LocalTrial> {
        val directions = listOf(false, true)
        if (ui.photo) {
            val capture = currentPhotoAssistant(requireNotNull(photoContext))
            val catalog = capture.context.catalog
            val ready = CraftPhotoAgent.toolbox(catalog, capture.inspection) as? CraftPhotoAgentToolbox.Ready
                ?: return emptyMap()
            return directions.mapNotNull { stronger ->
                val adjusted = CraftPhotoAgent.refinement(candidate, stronger, ready) ?: return@mapNotNull null
                val offer = CraftPhotoAgent.offerPlan(UUID.randomUUID().toString(), ui.instruction, catalog,
                    ready, adjusted, emptyList()) as? CraftPhotoAgentPlan.Ready ?: return@mapNotNull null
                val edits = offer.offer.previewEdits(adjusted, catalog, adjusted.edits.indices.toSet())
                stronger to LocalTrial(adjusted, edits, catalog.revision.toULong(), 0, photoOffer = offer)
            }.toMap()
        }
        val step = plan?.steps?.singleOrNull() ?: return emptyMap()
        val native = requireEngine()
        val commands = native.commands().filter { it.journal && it.previewable }.map { it.id }.toSet()
        val toolbox = CraftVideoTools.toolbox(commands, plan.timeline, decisionEffects(native)) ?: return emptyMap()
        val palette = CraftVideoPalette(plan.timeline, toolbox)
        return directions.mapNotNull { stronger ->
            val next = palette.refinement(step, stronger) ?: return@mapNotNull null
            val revised = plan.copy(steps = listOf(next), notes = emptyList(), strict = true, recipe = null)
            val tick = revised.previewTick(listOf(0))
            if (tick != ui.timelinePreviewTick) return@mapNotNull null
            val adjusted = CraftCandidate(CraftAgentToolbox.PLAN_ID, next.label.take(90), next.edits)
            stronger to LocalTrial(adjusted, revised.commands(listOf(0)), plan.timeline.revision, tick, timeline = revised)
        }.toMap()
    }

    private fun finishLocalComparisonCancelled() {
        _assistant.update { it.copy(reviewingResult = false, status = null) }
        workshop.finishLocal("Comparison stopped. You can still review this preview.", review = true)
    }

    /** An abstention must not leave an earlier suggestion looking like the current answer. */
    private fun clearAssistantSelection() {
        rankedTimelineAlternatives = emptyMap()
        assistantReceipt = null
        videoAssistantReview = null
        _assistant.update {
            it.copy(selectedId = null, steps = emptyList(), after = null, previewCandidateId = null,
                hasVisualTarget = false, visualReview = null,
                photoReview = assistantContext?.catalog?.let { catalog -> it.photoReview?.candidate(catalog, null) },
                timelineReview = null, timelineRanges = emptyMap(), timelinePreviewTick = null, launch = null, planNotes = emptyList())
        }
    }

    private fun showAssistantCandidate(candidate: CraftCandidate, suggested: Boolean = false) {
        rankedTimelineAlternatives = emptyMap()
        assistantReceipt = null
        videoAssistantReview = null
        _assistant.update {
            it.copy(
                candidates = assistantCandidates.map { option -> CraftAssistantOption(option.id, option.description) },
                selectedId = candidate.id,
                suggestedId = if (suggested) candidate.id else it.suggestedId,
                hasVisualTarget = false, visualReview = null,
                abstained = false,
                steps = candidate.reviewSteps(),
                photoReview = assistantContext?.catalog?.let { catalog -> it.photoReview?.candidate(catalog, candidate) },
                status = null,
                planNotes = emptyList(),
                error = null,
                after = null,
                previewCandidateId = null,
                timelineReview = null,
                timelineRanges = emptyMap(),
                timelinePreviewTick = null, launch = null,
                staleDraft = emptyList(),
            )
        }
    }

    fun assistantSelect(id: String) {
        val ui = _assistant.value
        if (ui.operation != CraftAssistantOperation.IDLE || !ui.contextCurrent || ui.selectedId == id) return
        rankedTimelineAlternatives[id]?.let { choice ->
            val step = choice.steps.single()
            val candidate = CraftCandidate(CraftAgentToolbox.PLAN_ID, step.label.take(90), step.edits)
            timelinePlan = choice
            assistantCandidates = listOf(candidate)
            showAssistantCandidate(candidate)
            _assistant.update { it.copy(
                steps = listOf(CraftAssistantStep(0, step.label, true, CraftVideoTools.reviewedFilmLook(step))),
                timelineRanges = choice.ranges(listOf(0)),
            ) }
            assistantPreview()
            return
        }
        val candidate = assistantCandidates.singleOrNull { it.id == id } ?: return
        showAssistantCandidate(candidate)
        assistantPreview()
    }

    fun assistantToggleStep(index: Int, enabled: Boolean) {
        val ui = _assistant.value
        if (ui.operation != CraftAssistantOperation.IDLE || !ui.contextCurrent ||
            ui.steps.none { it.index == index && it.enabled != enabled }) return
        assistantReceipt = null
        videoAssistantReview = null
        timelineReceipt = null
        val plan = timelinePlan
        val steps = ui.steps.map { step -> if (step.index == index) step.copy(enabled = enabled) else step }
        val included = steps.filter { it.enabled }.map { it.index }
        _assistant.update {
            it.copy(steps = steps, timelineRanges = plan?.ranges(included).orEmpty(),
                after = it.after.takeIf { (ui.photo || plan != null) && included.isNotEmpty() },
                previewCandidateId = null, timelineReview = null, status = null)
        }
        assistantPreview()
    }

    fun assistantTimelineRange(index: Int, fromTicks: Long, toExclusiveTicks: Long) {
        val range = _assistant.value.timelineRanges[index] ?: return
        if (range.fromTicks == fromTicks && range.toExclusiveTicks == toExclusiveTicks) return
        reviseTimelineStep(index) { plan, enabled ->
            when (val changed = CraftVideoTools.editReviewRange(plan.steps[index], plan.timeline, range,
                fromTicks, toExclusiveTicks, enabled)) {
                is CraftTimelineReviewRangeEdit.Ready -> changed.step
                is CraftTimelineReviewRangeEdit.Blocked -> error(changed.reason.message)
            }
        }
    }

    fun assistantFilmLook(index: Int, expected: CraftFilmLookChoice, choice: CraftFilmLookChoice) {
        if (choice == expected || _assistant.value.steps.getOrNull(index)?.film != expected) return
        reviseTimelineStep(index) { plan, _ ->
            CraftVideoTools.changeFilmLook(plan.steps[index], expected, choice)
        }
    }

    private fun reviseTimelineStep(
        index: Int, edit: (CraftTimelineAssistantPlan, List<CraftAgentStep>) -> CraftAgentStep,
    ) {
        val ui = _assistant.value
        val plan = timelinePlan ?: return
        val selected = assistantCandidates.singleOrNull { it.id == ui.selectedId } ?: return
        if (!_assistantVisible.value || ui.photo || !ui.contextCurrent || ui.operation != CraftAssistantOperation.IDLE ||
            selected.id != CraftAgentToolbox.PLAN_ID || _state.value?.busy != false ||
            ui.steps.none { it.index == index && it.enabled }
        ) return
        val included = ui.steps.filter { it.enabled }.map { it.index }
        timelineReceipt = null
        _assistant.update { it.copy(previewCandidateId = null, status = null) }
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            requireCurrentTimeline(plan)
            val step = edit(plan, included.map { plan.steps[it] })
            if (ticket != assistantGeneration) return@assistantWork
            val revisedSteps = plan.steps.mapIndexed { position, value -> if (position == index) step else value }
            val revised = plan.copy(steps = revisedSteps, focusedStep = index, recipe = null)
            timelinePlan = revised
            val description = if (revisedSteps.size == 1) step.label else "${revisedSteps.size} timeline steps"
            val candidate = selected.copy(description = description, edits = revisedSteps.flatMap { it.edits })
            assistantCandidates = listOf(candidate)
            _assistant.update { state -> state.copy(
                candidates = listOf(CraftAssistantOption(candidate.id, candidate.description)),
                steps = ui.steps.map {
                    if (it.index == index) it.copy(label = step.label, film = CraftVideoTools.reviewedFilmLook(step))
                    else it
                },
                timelineRanges = revised.ranges(included),
                previewCandidateId = null,
            ) }
            recordAssistant(CraftTracePhase.DRAFT_CHANGED, candidate.id)
        }
    }

    fun assistantPhotoCropAspect(aspect: PhotoCropAspect) {
        val review = _assistant.value.photoReview ?: return
        val frame = review.frameFor(aspect) ?: return
        changeAssistantPhotoCrop(aspect, frame)
    }

    fun assistantPhotoCropFrame(frame: PhotoCropFrame) {
        val aspect = _assistant.value.photoReview?.aspect ?: PhotoCropAspect.FREE
        changeAssistantPhotoCrop(aspect, frame)
    }

    private fun changeAssistantPhotoCrop(aspect: PhotoCropAspect, frame: PhotoCropFrame) {
        val ui = _assistant.value
        val review = ui.photoReview ?: return
        val expected = assistantContext ?: return
        val offer = assistantOffer ?: return
        if (!_assistantVisible.value || !ui.photo || !ui.contextCurrent || !review.canCrop ||
            ui.operation != CraftAssistantOperation.IDLE || _state.value?.busy != false) return
        val requested = review.pixelFrame(frame) ?: return
        val previous = assistantCandidates.singleOrNull { it.id == ui.selectedId }
        if (review.cropStep == null && requested.width == review.width && requested.height == review.height) {
            // Choosing an already-matching ratio opens its handles for a smaller user crop.
            _assistant.update { it.copy(photoReview = review.copy(aspect = aspect, frame = frame)) }
            return
        }
        if (previous?.let(CraftPhotoAgent::reviewCropFrame) == requested && review.aspect == aspect) return
        assistantReceipt = null
        _assistant.update { it.copy(previewCandidateId = null) }
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = ::assistantPreview) { ticket ->
            val current = currentPhotoAssistant(expected)
            val change = CraftPhotoAgent.reviewCrop(
                UUID.randomUUID().toString(), offer, current.context.catalog, current.inspection, previous, requested,
            )
            val accepted = change as? CraftPhotoAgentPlan.Ready
                ?: error((change as CraftPhotoAgentPlan.Blocked).reason)
            if (ticket != assistantGeneration) return@assistantWork
            val candidate = accepted.candidates.first()
            assistantOffer = accepted.offer
            assistantPolicy = accepted.policy
            assistantCandidates = accepted.candidates
            _assistant.update {
                it.copy(
                    candidates = assistantCandidates.map { item -> CraftAssistantOption(item.id, item.description) },
                    selectedId = candidate.id,
                    abstained = false,
                    steps = candidate.retainCropReviewSteps(previous, ui.steps),
                    photoReview = review.candidate(current.context.catalog, candidate, aspect),
                    previewCandidateId = null,
                    staleDraft = emptyList(),
                    status = null,
                )
            }
            recordAssistant(CraftTracePhase.DRAFT_CHANGED, candidate.id)
        }
    }

    fun assistantDiscard() {
        val item = project ?: return
        val restoreTarget = timelinePlan != null
        assistantWork(CraftAssistantOperation.PREPARING, afterSuccess = {
            if (restoreTarget) prepareAssistant(_assistant.value.videoTarget)
        }) {
            assistantReviews.discard(item)
            pendingAssistantReview = null
            assistantReceipt = null
            videoAssistantReview = null
            timelineReceipt = null
            if (timelinePlan != null) {
                timelinePlan = null
                assistantCandidates = emptyList()
            }
            _assistant.update { it.copy(hasSavedDraft = false, staleDraft = emptyList(), selectedId = null,
                suggestedId = null, steps = emptyList(), after = null, previewCandidateId = null, timelineReview = null,
                timelineRanges = emptyMap(), timelinePreviewTick = null, launch = null,
                candidates = assistantCandidates.map { candidate -> CraftAssistantOption(candidate.id, candidate.description) },
                photoReview = assistantContext?.catalog?.let { catalog -> it.photoReview?.candidate(catalog, null) },
                status = "Review discarded.", planNotes = emptyList()) }
            workshop.clearReview()
        }
    }

    fun assistantPreview() = renderAssistantPreview(null)

    private fun renderAssistantPreview(onRendered: (() -> Unit)?) {
        val ui = _assistant.value
        if (!_assistantVisible.value || !ui.contextCurrent || ui.operation != CraftAssistantOperation.IDLE) return
        val candidate = assistantCandidates.singleOrNull { it.id == ui.selectedId } ?: return
        timelinePlan?.let { plan ->
            if (!ui.photo && candidate.id == CraftAgentToolbox.PLAN_ID) {
                previewTimelinePlan(plan, onRendered)
                return
            }
        }
        val item = project ?: return
        val included = candidate.reviewCommandIndices(ui.steps)
        val preset = CraftFilmLook.candidate(candidate.id)?.takeIf { included.isNotEmpty() }?.let {
            CraftEditRecipe(listOf(CraftRecipeStep(CraftRecipeTool.VIDEO_FILM_LOOK,
                amount = 100.0, option = it.wireId, range = CraftRecipeRange())))
        }
        val savedReview = CraftSavedAssistantReview(candidate.id, assistantReviews.signature(candidate),
            assistantDocumentHash ?: return, assistantTarget ?: return, ui.steps, recipe = preset)
        assistantReceipt = null
        videoAssistantReview = null
        _assistant.update {
            it.copy(after = it.after.takeIf { ui.photo && included.isNotEmpty() },
                previewCandidateId = null, timelineReview = null, status = null)
        }
        assistantWork(CraftAssistantOperation.PREVIEWING, afterSuccess = onRendered) { ticket ->
            if (pendingAssistantReview != savedReview) assistantReviews.save(item, savedReview)
            if (ticket != assistantGeneration) return@assistantWork
            pendingAssistantReview = savedReview
            _assistant.update { it.copy(hasSavedDraft = true) }
            if (included.isEmpty()) {
                _assistant.update { it.copy(status = "Enable a step to preview and apply it.") }
                return@assistantWork
            }
            if (ui.photo) {
                val expected = requireNotNull(assistantContext)
                val offer = requireNotNull(assistantOffer)
                val current = currentPhotoAssistant(expected)
                val edits = offer.previewEdits(candidate, current.context.catalog, included)
                val token = CraftPreviewCancellation()
                assistantPreviewToken = token
                val image = try {
                    requireEngine().preview(edits.map { CraftEdit(it.commandId, it.parameters) },
                        current.context.catalog.revision.toULong(), 0, 720, token).asImageBitmap()
                } finally {
                    if (assistantPreviewToken === token) assistantPreviewToken = null
                    token.close()
                }
                val after = currentPhotoAssistant(expected)
                val receipt = offer.renderedPreview(candidate, after.context.catalog, UUID.randomUUID().toString(), included)
                if (ticket != assistantGeneration) return@assistantWork
                val requestedRecipe = workshop.recipeForPreview()
                val ready = CraftPhotoAgent.toolbox(after.context.catalog, after.inspection, workshopFormats = requestedRecipe != null)
                    as? CraftPhotoAgentToolbox.Ready
                val reusable = ready?.let { CraftRecipeCompiler.capturePhoto(edits, it, requestedRecipe) }
                if (reusable != null) {
                    val enriched = savedReview.copy(recipe = reusable)
                    assistantReviews.save(item, enriched)
                    pendingAssistantReview = enriched
                }
                assistantReceipt = receipt
                _assistant.update {
                    it.copy(after = image, previewCandidateId = candidate.id, status = aiText(
                        it.language, "Review saved as a draft.", "حُفظت المراجعة كمسودة.", "审核已保存为草稿。",
                    ))
                }
            } else {
                val coordinator = requireNotNull(videoAssistant)
                val offer = requireNotNull(videoAssistantOffer)
                val review = coordinator.preview(offer, candidate.id, included)
                if (ticket != assistantGeneration) return@assistantWork
                videoAssistantReview = review
                _assistant.update { it.copy(before = review.before.asImageBitmap(), after = review.after.asImageBitmap(),
                    previewCandidateId = candidate.id, timelineReview = review.impact, status = "Review saved as a draft.") }
            }
            recordAssistant(CraftTracePhase.PREVIEW_RENDERED, candidate.id)
        }
    }

    fun assistantApply() {
        val ui = _assistant.value
        val chosen = ui.selectedId ?: return
        if (!_assistantVisible.value || ui.operation != CraftAssistantOperation.IDLE ||
            ui.previewCandidateId != chosen || !ui.contextCurrent || ui.after == null) return
        val item = project ?: return
        val candidate = assistantCandidates.singleOrNull { it.id == chosen } ?: return
        timelinePlan?.let { plan ->
            if (!ui.photo && chosen == CraftAgentToolbox.PLAN_ID) {
                applyTimelinePlan(plan)
                return
            }
        }
        val enabled = candidate.reviewCommandIndices(ui.steps)
        val draft = pendingAssistantReview?.takeIf {
            it.candidateId == chosen && it.steps == ui.steps && it.signature == assistantReviews.signature(candidate)
        } ?: return
        val followUp = _state.value?.let { workshop.reviewHandoff(it, workshopHandoffKey(it)) }
        assistantWork(CraftAssistantOperation.APPLYING, afterSuccess = { prepareWorkshopAfterApply(followUp) }) { ticket ->
            _assistant.update { it.copy(contextCurrent = false, after = null, previewCandidateId = null, timelineReview = null) }
            if (ui.photo) {
                val offer = requireNotNull(assistantOffer)
                val expected = requireNotNull(assistantContext)
                val receipt = requireNotNull(assistantReceipt)
                assistantReceipt = null
                val current = currentPhotoAssistant(expected)
                val reviewed = offer.reviewedEdits(candidate, receipt, current.context.catalog, assistantPolicy, enabled)
                requireEngine().apply(reviewed.map { CraftEdit(it.commandId, it.parameters) }, current.context.catalog.revision.toULong())
            } else {
                val coordinator = requireNotNull(videoAssistant)
                val offer = requireNotNull(videoAssistantOffer)
                val review = requireNotNull(videoAssistantReview)
                videoAssistantReview = null
                check(review.impact.candidateId == chosen && review.enabledSteps == enabled)
                coordinator.apply(offer, review, userConfirmed = true)
            }
            recordAssistant(CraftTracePhase.APPLIED, chosen)
            completeAssistantApply(item, draft, ticket, "Enabled assistant steps applied")
        }
    }

    private suspend fun completeAssistantApply(item: CraftProject, draft: CraftSavedAssistantReview, ticket: Long, message: String) {
        val reviewError = try {
            assistantReviews.save(item, draft, applied = true)
            assistantReviews.discard(item)
            null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            "Edit saved. The AI review record could not be updated."
        }
        val refreshError = try {
            refresh()
            renderCommitted()
            touch()
            null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            "Edit saved, but the editor could not refresh. Reopen the project."
        }
        if (ticket == assistantGeneration) {
            val outcome = refreshError ?: reviewError ?: message
            _assistant.update { it.copy(contextCurrent = false, selectedId = null, steps = emptyList(),
                timelineRanges = emptyMap(), status = "Edit applied", error = refreshError) }
            if (workshopUi.value.projectId == item.id) workshop.applied(
                WorkshopAppliedEdit(System.currentTimeMillis(), draft.steps.map { WorkshopAppliedStep(it.label.take(256), it.enabled) }, draft.recipe),
                refreshError ?: reviewError,
            )
            if (!_assistantVisible.value) _messages.emit(outcome)
        }
    }

    private fun deliverWorkshopResult(card: WorkshopCard, workspace: CraftWorkspaceState) {
        if (!workspace.allowsReviewedHandoff(card)) {
            edit { copy(error = "The project changed. Review the new duration and try again.") }
            return
        }
        if (_assistantVisible.value) closeAssistant()
        when (card) {
            is WorkshopCard.Export -> {
                cancelPhotoCropView()
                saved["craftPanel"] = CraftPanel.EXPORT.name
                edit { copy(panel = CraftPanel.EXPORT, error = null, notice = null,
                    videoExportPresetId = card.format.takeUnless { photo },
                    photoExportFormatId = card.format.takeIf { photo }) }
            }
            is WorkshopCard.Playback -> {
                val tick = (card.seconds * WORKSHOP_TICKS_PER_SECOND).toLong().coerceIn(0, workspace.duration - 1)
                seek(tick, playAfterSeek = card.play)
            }
            else -> Unit
        }
    }

    private fun prepareWorkshopAfterApply(followUp: WorkshopCard? = null) {
        if (!_assistantVisible.value || _assistant.value.error != null) return
        if (followUp != null) {
            _state.value?.let { deliverWorkshopResult(followUp, it) }
            return
        }
        val clips = _state.value?.clips.orEmpty().filter {
            it.track.startsWith("V") && it.enabled == true && it.trackEnabled == true && it.trackLocked == false
        }
        _assistant.update { it.copy(videoTargets = clips.map { clip -> CraftAssistantOption(clip.id, "${clip.track} · ${_state.value?.videoClipLabel(clip).orEmpty()} · ${videoAssistantFrameTime(clip.start)}") }) }
        val soundSelected = _state.value?.clips?.any { it.selected && it.track.startsWith("A") } == true
        prepareAssistant(clips.singleOrNull { it.selected }?.id ?: clips.singleOrNull()?.id?.takeUnless { soundSelected })
    }

    fun closeAssistant() {
        rankedTimelineAlternatives = emptyMap()
        if (_projectEditReview.value?.busy == true) return
        if (_assistantVisible.value) discardProjectEdit()
        _assistantVisible.value = false
        workshop.close()
        if (_assistant.value.operation == CraftAssistantOperation.APPLYING) return
        assistantGeneration++
        assistantPreviewToken?.cancel()
        assistantJob?.cancel()
        assistantWarmJob?.cancel()
        assistantContext = null
        assistantOffer = null
        assistantCandidates = emptyList()
        assistantReceipt = null
        videoAssistant = null
        videoAssistantOffer = null
        videoAssistantReview = null
        timelinePlan = null
        timelineReceipt = null
        assistantDocumentHash = null
        assistantTarget = null
        pendingAssistantReview = null
        _assistant.update { it.copy(before = null, after = null, previewCandidateId = null,
            photoReview = null, timelineRanges = emptyMap(), timelinePreviewTick = null, launch = null, contextCurrent = false) }
    }

    fun refreshLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            val scan = store.scan()
            _projects.value = scan.projects
            _incidents.value = scan.incidents
        }
    }

    fun import(photo: Boolean?) {
        beginPicker(photo, add = false)
    }

    fun importWithWorkshopRecipe(photo: Boolean, title: String, recipe: CraftEditRecipe) {
        beginPicker(photo, add = false, workshopLaunch = WorkshopLaunch(photo, WorkshopCard.Workflow(title, photo, recipe)))
    }

    fun importWithChat(photo: Boolean) = beginPicker(photo, add = false, workshopLaunch = WorkshopLaunch(photo))

    fun receive(uri: Uri, token: String) {
        if (saved.get<String>("craftDeliveryToken") == token) return
        beginPicker(photo = null, add = false, sharedUri = uri, deliveryToken = token)
    }

    private fun pickerKind(photo: Boolean?, add: Boolean): CraftPendingPickerKind =
        if (add) {
            if (photo == true) CraftPendingPickerKind.ADD_PHOTO else CraftPendingPickerKind.ADD_ANY
        } else when (photo) {
            true -> CraftPendingPickerKind.OPEN_PHOTO
            false -> CraftPendingPickerKind.OPEN_VIDEO
            null -> CraftPendingPickerKind.OPEN_ANY
        }

    private fun CraftPendingPickerRecord.picker() = CraftPicker(
        token = token,
        photo = when (kind) {
            CraftPendingPickerKind.OPEN_PHOTO, CraftPendingPickerKind.ADD_PHOTO -> true
            CraftPendingPickerKind.OPEN_VIDEO -> false
            else -> null
        },
        kind = kind,
    )

    private fun beginPicker(
        photo: Boolean?, add: Boolean, sharedUri: Uri? = null, deliveryToken: String? = null,
        kind: CraftPendingPickerKind = pickerKind(photo, add),
        workshopLaunch: WorkshopLaunch? = null,
    ) {
        if (openingProject || pickerStartInFlight || processingPickerToken != null || _picker.value != null || _state.value?.busy == true) {
            if (sharedUri != null) pickerProblem(
                "Finish the current selection and share the file again.",
                "أكمل التحديد الحالي ثم شارك الملف مرة أخرى.",
                "请先完成当前选择，然后重新分享文件。",
            )
            return
        }
        if (draftCount() != 0) {
            pickerProblem(
                "Apply or cancel the current preview before opening media. Select or share the file again.",
                "طبّق المعاينة الحالية أو ألغِها قبل فتح الوسائط، ثم اختر الملف أو شاركه مرة أخرى.",
                "打开媒体前，请先应用或取消当前预览，然后重新选择或分享文件。",
            )
            return
        }
        val placement = if (kind.hasPlacement) {
            _state.value?.takeIf { !it.photo && it.activeVideoSequenceId != null && it.timelineSeekReady &&
                !it.playing && !it.previewBusy && it.time >= 0 } ?: return
        } else null
        val target = if (add) project?.id else UUID.randomUUID().toString()
        val session = if (add) nativeSessionId else null
        if (target == null || (add && session == null)) {
            pickerProblem("Open the target project before adding media.", "افتح المشروع المستهدف قبل إضافة الوسائط.", "添加媒体前，请先打开目标项目。")
            return
        }
        val request = CraftPendingPickerRecord(
            token = deliveryToken ?: UUID.randomUUID().toString(),
            kind = kind,
            projectId = target,
            phase = CraftPendingPickerPhase.WAITING,
            sessionId = session,
            sequenceId = placement?.activeVideoSequenceId,
            placementTick = placement?.time,
        )
        pickerStartInFlight = true
        val originSession = nativeSessionId
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { pickerJournal.begin(request) }
                pendingImportRecipe = workshopLaunch?.let { request.token to it }
                pickerOriginToken = request.token
                pickerOriginSession = originSession
                if (deliveryToken != null) saved["craftDeliveryToken"] = deliveryToken
                if (sharedUri != null) handlePickerResult(request.token, listOf(sharedUri), null)
                else _picker.value = request.picker()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                refreshPickerRecovery()
                if (_pickerRecovery.value == null)
                    pickerProblem(
                        "Could not prepare the picker. Select or share the file again.",
                        "تعذّر تجهيز منتقي الملفات. اختر الملف أو شاركه مرة أخرى.",
                        "无法准备文件选择器。请重新选择或分享文件。",
                    )
            } finally {
                pickerStartInFlight = false
            }
        }
    }

    fun pickerDone(token: String?, uri: Uri?, onBundle: (Uri, String) -> Unit) {
        handlePickerResult(token, listOfNotNull(uri), onBundle)
    }

    fun pickerManyDone(token: String?, uris: List<Uri>, onBundle: (Uri, String) -> Unit) {
        handlePickerResult(token, uris, onBundle)
    }

    private fun handlePickerResult(token: String?, uris: List<Uri>, onBundle: ((Uri, String) -> Unit)?) {
        viewModelScope.launch {
            val originals = uris.map(Uri::toString)
            val result = withContext(Dispatchers.IO) { pickerJournal.deliver(token.orEmpty(), originals) }
            _picker.value = null
            when (result) {
                is CraftPickerDelivery.Cancelled -> {
                    pendingImportRecipe = null
                    runCatching { withContext(Dispatchers.IO) { pickerJournal.cancelWaiting(result.record) } }
                        .onFailure { refreshPickerRecovery() }
                }
                is CraftPickerDelivery.Accepted -> {
                    // Providers may decline persistence; failure to retain a grant remains visible on retry.
                    uris.forEach { uri ->
                        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    }
                    val sameOrigin = pickerOriginToken == result.record.token && pickerOriginSession == nativeSessionId &&
                        (result.record.sessionId == null || result.record.sessionId == nativeSessionId)
                    if (sameOrigin && _state.value?.busy != true && draftCount() == 0)
                        consumePickerResult(result.record, onBundle)
                    else showPickerRecovery(CraftPendingPickerRecovery.Delivered(result.record))
                }
                is CraftPickerDelivery.Duplicate -> {
                    if (processingPickerToken != result.record.token && photoPlacementProcessing?.token != result.record.token)
                        showPickerRecovery(
                            if (result.record.phase == CraftPendingPickerPhase.PROCESSING)
                                CraftPendingPickerRecovery.Processing(result.record)
                            else CraftPendingPickerRecovery.Delivered(result.record)
                        )
                }
                is CraftPickerDelivery.Rejected -> {
                    pendingImportRecipe = null
                    pickerProblem(
                        "The selected file could not be safely matched to this request. The result was not imported; select or share it again.",
                        "تعذّر ربط الملف المحدد بهذا الطلب بأمان. لم يتم استيراده؛ اختره أو شاركه مرة أخرى.",
                        "无法安全地将所选文件与此请求匹配。文件尚未导入；请重新选择或分享。",
                    )
                }
            }
            pickerOriginToken = null
            pickerOriginSession = null
        }
    }

    private fun consumePickerResult(record: CraftPendingPickerRecord, onBundle: ((Uri, String) -> Unit)?) {
        if (processingPickerToken != null) return
        if (_state.value?.busy == true || draftCount() != 0) {
            showPickerRecovery(CraftPendingPickerRecovery.Delivered(record))
            return
        }
        val isAdd = record.kind.addsToProject
        if (isAdd && (project?.id != record.projectId || engine == null ||
                (record.kind == CraftPendingPickerKind.ADD_PHOTO) != (project?.photo == true))) {
            _pickerRecovery.value = CraftPickerRecoveryUi(
                CraftPickerText("Open the target project", "افتح المشروع المستهدف", "打开目标项目"),
                CraftPickerText("Open the original project, then resume this media selection.", "افتح المشروع الأصلي ثم استأنف تحديد الوسائط.", "请打开原项目，然后继续此媒体选择。"),
                record, canResume = true, canClear = true,
            )
            return
        }
        if (record.kind.hasPlacement && _state.value?.activeVideoSequenceId != record.sequenceId) {
            _pickerRecovery.value = CraftPickerRecoveryUi(
                CraftPickerText("Open the original sequence", "افتح التسلسل الأصلي", "打开原序列"),
                CraftPickerText("Reopen the original sequence before adding this media.",
                    "أعد فتح التسلسل الأصلي قبل إضافة الوسائط.", "请先重新打开原序列，再添加媒体。"),
                record, canResume = true, canClear = true,
            )
            return
        }
        processingPickerToken = record.token
        viewModelScope.launch {
            var processing: CraftPendingPickerRecord? = null
            try {
                val uris = record.uris.map(Uri::parse)
                if (!isAdd && uris.size == 1 && withContext(Dispatchers.IO) { store.title(uris.single()).endsWith(".hearthproj", true) }) {
                    if (onBundle == null) {
                        showPickerRecovery(CraftPendingPickerRecovery.Delivered(record))
                        return@launch
                    }
                    processing = withContext(Dispatchers.IO) { pickerJournal.markProcessing(record) }
                    onBundle(uris.single(), record.token)
                    showPickerRecovery(CraftPendingPickerRecovery.Processing(requireNotNull(processing)))
                    return@launch
                }
                processing = withContext(Dispatchers.IO) { pickerJournal.markProcessing(record) }
                if (isAdd) {
                    val item = requireNotNull(project)
                    check(item.id == record.projectId && engine != null)
                    stopPlayback()
                    edit { copy(busy = true, error = null) }
                    val assets = withContext(Dispatchers.IO) {
                        val copies = uris.map { store.copy(it, item) }
                        if (record.kind == CraftPendingPickerKind.ADD_SOUNDTRACK) {
                            validateCopiedSoundtrack(copies.single())
                        }
                        copies
                    }
                    if (item.photo) {
                        require(assets.size == 1)
                        val params = buildJsonObject { put("path", assets.single().absolutePath) }
                        drafts["hearth.place:${UUID.randomUUID()}"] = CraftEdit("hearth.place", params)
                        photoPlacementProcessing = processing
                        edit { copy(draftCount = draftCount(), previewReady = false) }
                        record(CraftTracePhase.DRAFT_CHANGED, "hearth.place", params)
                        preview()
                    } else {
                        val native = requireEngine()
                        val tick = record.placementTick
                        check(project?.id == record.projectId && (tick == null || _state.value?.activeVideoSequenceId == record.sequenceId))
                        when (record.kind) {
                            CraftPendingPickerKind.ADD_OVERLAY ->
                                native.addVideoOverlayMedia(assets.single().absolutePath, requireNotNull(tick))
                            CraftPendingPickerKind.ADD_SOUNDTRACK -> {
                                native.execute("playhead.set", "{\"time\":${requireNotNull(tick)}}")
                                native.addMediaMany(listOf(assets.single().absolutePath))
                            }
                            else -> native.addMediaMany(assets.map { it.absolutePath })
                        }
                        refresh()
                        focusImportedClip()
                        renderCommitted()
                        touch()
                        withContext(Dispatchers.IO) { pickerJournal.finishProcessing(requireNotNull(processing)) }
                    }
                } else {
                    importPicked(record, uris.single())
                    withContext(Dispatchers.IO) { pickerJournal.finishProcessing(requireNotNull(processing)) }
                }
                _pickerRecovery.value = null
            } catch (e: Exception) {
                pendingImportRecipe = null
                if (e is CancellationException) throw e
                if (processing != null) showPickerRecovery(CraftPendingPickerRecovery.Processing(requireNotNull(processing)))
                else refreshPickerRecovery()
                // A failed fresh import has already closed its workspace. Keep the provider/native
                // error visible in the recovery dialog while preserving its record and actions.
                if (_state.value == null) {
                    val detail = e.message?.replace(Regex("[\\r\\n\\t]+"), " ")?.trim()?.take(512)
                    val recovery = _pickerRecovery.value
                    if (!detail.isNullOrEmpty() && recovery != null) {
                        val message = recovery.message
                        _pickerRecovery.value = recovery.copy(message = CraftPickerText(
                            "${message.en}\n\nImport error: $detail",
                            "${message.ar}\n\nخطأ الاستيراد: $detail",
                            "${message.zh}\n\n导入错误：$detail",
                        ))
                    }
                }
                edit { copy(error = e.message ?: CraftPickerText("The media selection needs recovery", "يحتاج تحديد الوسائط إلى استعادة", "媒体选择需要恢复").resolve(language)) }
            } finally {
                processingPickerToken = null
                edit { copy(busy = false) }
                refreshLibrary()
            }
            val importedItem = project
            val queued = pendingImportRecipe?.takeIf { it.first == record.token }?.second
            if (!isAdd && queued != null && importedItem != null && engine != null && _state.value?.error == null) {
                pendingImportRecipe = null
                if (queued.photo == importedItem.photo) {
                    launchWorkshopOnActiveProject(importedItem.id, queued.card)
                }
            }
        }
    }

    private suspend fun importPicked(request: CraftPendingPickerRecord, uri: Uri) {
        val type = runCatching { getApplication<Application>().contentResolver.getType(uri) }.getOrNull().orEmpty()
        val title = withContext(Dispatchers.IO) { store.title(uri) }
        val isPhoto = when (request.kind) {
            CraftPendingPickerKind.OPEN_PHOTO -> true
            CraftPendingPickerKind.OPEN_VIDEO -> false
            else -> type.startsWith("image/") || title.substringAfterLast('.', "").lowercase() in
                setOf("psd", "psb", "pcraft", "ora", "png", "jpg", "jpeg", "webp", "tif", "tiff", "bmp", "gif", "heic", "heif", "avif", "jxl", "exr", "dng", "raw")
        }
        val item = CraftProject(request.projectId, title, isPhoto, System.currentTimeMillis())
        closeEngine()
        project = item
        trace.start()
        _state.value = CraftWorkspaceState(
            projectId = item.id, title = title, photo = isPhoto, language = language, busy = true,
            panel = if (isPhoto) CraftPanel.ADJUST else CraftPanel.TIMELINE,
            svgStudio = initialSvgStudioState(),
            layerGen = initialLayerGenState(),
            savedPhotoRecipes = cachedPhotoRecipes,
        )
        var importingOwner: OwnedSession? = null
        try {
            importingOwner = acquireProjectOwnership(item, importing = true)
            withContext(Dispatchers.IO) { store.beginImport(item) }
            attachProjectTrace(item)
            val source = withContext(Dispatchers.IO) { store.copy(uri, item) }
            constructOwnedEngine(item)
            nativeSessionId = UUID.randomUUID().toString()
            requireEngine().open(source.absolutePath)
            withContext(Dispatchers.IO) { store.save(item) }
            saved["craftProject"] = item.id
            refresh()
            if (!isPhoto) focusImportedClip()
            renderCommitted()
            loadTraceIncidents(item)
            record(CraftTracePhase.OPENED)
        } catch (failure: Throwable) {
            closeEngine()
            project = null
            _state.value = null
            saved.remove<String>("craftProject")
            throw failure
        } finally {
            importingOwner?.let { owner ->
                owner.constructed.complete(null)
                owner.importing.complete(Unit)
            }
        }
    }

    private fun pickerProblem(en: String, ar: String, zh: String) {
        _pickerRecovery.value = CraftPickerRecoveryUi(
            CraftPickerText("Media selection needs attention", "يحتاج تحديد الوسائط إلى انتباه", "媒体选择需要处理"),
            CraftPickerText(en, ar, zh),
        )
    }

    private suspend fun refreshPickerRecovery() {
        val recovery = withContext(Dispatchers.IO) { pickerJournal.inspect() }
        val active = _picker.value?.token
        if (recovery is CraftPendingPickerRecovery.Waiting &&
            (pickerStartInFlight || recovery.record.token == active)) return
        showPickerRecovery(recovery)
    }

    private fun showPickerRecovery(recovery: CraftPendingPickerRecovery) {
        _pickerRecovery.value = when (recovery) {
            CraftPendingPickerRecovery.None -> null
            is CraftPendingPickerRecovery.Waiting -> CraftPickerRecoveryUi(
                CraftPickerText("Media selection interrupted", "انقطع تحديد الوسائط", "媒体选择已中断"),
                CraftPickerText("Choose the file again or discard the pending request.", "اختر الملف مرة أخرى أو تخلّص من الطلب المعلّق.", "请重新选择文件或放弃待处理请求。"),
                recovery.record, canChooseAgain = true, canClear = true,
            )
            is CraftPendingPickerRecovery.Delivered -> CraftPickerRecoveryUi(
                CraftPickerText("Media selection ready", "تحديد الوسائط جاهز", "媒体选择已就绪"),
                CraftPickerText("Resume importing the selected file into its original project. If the project was reopened, confirm its current state first; provider access may have expired.", "استأنف استيراد الملف إلى مشروعه الأصلي. إذا أُعيد فتح المشروع، فتحقق من حالته أولاً؛ ربما انتهى إذن الوصول إلى الملف.", "继续将所选文件导入原项目。如果项目已重新打开，请先确认其当前状态；文件提供方的访问权限可能已失效。"),
                recovery.record, canResume = true, canClear = true,
            )
            is CraftPendingPickerRecovery.Processing -> CraftPickerRecoveryUi(
                CraftPickerText("Check the interrupted import", "تحقق من الاستيراد المنقطع", "检查中断的导入"),
                CraftPickerText("This import may already have changed the project, or a photo placement may have been an unsaved preview. Check the target project and preserved assets before clearing this notice; it will not replay automatically.", "ربما غيّر هذا الاستيراد المشروع بالفعل، أو كانت إضافة الصورة معاينة غير محفوظة. تحقق من المشروع والملفات المحفوظة قبل إزالة التنبيه؛ لن يُعاد الاستيراد تلقائياً.", "此次导入可能已更改项目，也可能只是未保存的图片放置预览。清除此提示前，请检查目标项目和保留的素材；导入不会自动重放。"),
                recovery.record, canClear = true,
            )
            is CraftPendingPickerRecovery.Incident -> CraftPickerRecoveryUi(
                CraftPickerText("Media selection needs recovery", "يحتاج تحديد الوسائط إلى استعادة", "媒体选择需要恢复"),
                CraftPickerText("The pending picker record cannot be opened safely. Existing files were preserved.", "تعذّر فتح سجل تحديد الملفات المعلّق بأمان. تم الاحتفاظ بالملفات الموجودة.", "无法安全打开待处理的文件选择记录。现有文件已保留。"),
            )
        }
    }

    fun pickerRecoveryLater() { _pickerRecovery.value = null }

    fun pickerRecoveryChooseAgain() {
        val record = _pickerRecovery.value?.record ?: return
        if (record.phase != CraftPendingPickerPhase.WAITING) return
        pickerOriginToken = record.token
        pickerOriginSession = nativeSessionId
        _pickerRecovery.value = null
        _picker.value = record.picker()
    }

    fun pickerRecoveryResume(onBundle: (Uri, String) -> Unit) {
        val record = _pickerRecovery.value?.record ?: return
        if (record.phase != CraftPendingPickerPhase.DELIVERED) return
        _pickerRecovery.value = null
        consumePickerResult(record, onBundle)
    }

    fun pickerRecoveryClear() {
        val record = _pickerRecovery.value?.record ?: run { _pickerRecovery.value = null; return }
        if (record.token == processingPickerToken || record.token == photoPlacementProcessing?.token) {
            pickerProblem("This selection is still active. Apply or cancel its preview first.", "هذا التحديد ما زال نشطاً. طبّق معاينته أو ألغِها أولاً.", "此选择仍在进行中。请先应用或取消其预览。")
            return
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when (record.phase) {
                        CraftPendingPickerPhase.WAITING -> pickerJournal.cancelWaiting(record)
                        CraftPendingPickerPhase.DELIVERED -> pickerJournal.discardDelivered(record)
                        CraftPendingPickerPhase.PROCESSING -> pickerJournal.finishProcessing(record)
                    }
                }
                _pickerRecovery.value = null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                pickerProblem("Could not clear the request. Existing project and media files were preserved.", "تعذّرت إزالة الطلب. تم الاحتفاظ بالمشروع وملفات الوسائط الموجودة.", "无法清除请求。现有项目和媒体文件已保留。")
            }
        }
    }

    private fun finishPhotoPlacement() {
        val record = photoPlacementProcessing ?: return
        photoPlacementProcessing = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { pickerJournal.finishProcessing(record) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                showPickerRecovery(CraftPendingPickerRecovery.Processing(record))
            }
        }
    }

    fun open(id: String) = openProject(id, null)

    internal fun selectStudioModel(model: WorkshopCloudModel) {
        if (!_assistantVisible.value && !openingProject && model.genUi) workshop.select(model)
    }

    internal fun askProject(id: String, text: String, model: WorkshopCloudModel?) {
        if (text.isBlank() || text.length > WorkshopCards.MAX_PROMPT) return
        val local = WorkshopShortcut.recognizes(text) || (model == null && WorkshopShortcut.natural(text))
        if (!local && (model == null || !model.genUi || model != workshopUi.value.cloudModel ||
            model.provider !in workshopCredentials.configured.value)) return
        openProject(id, null, chat = true, question = model.takeUnless { local } to text)
    }

    fun openWithChat(id: String) = openProject(id, null, chat = true)

    fun openWithWorkshopRecipe(id: String, title: String, recipe: CraftEditRecipe) =
        openProject(id, WorkshopCard.Workflow(title, recipe.kind == MediaProjectKind.PHOTO, recipe))

    private fun openProject(id: String, recipe: WorkshopCard.Workflow?, chat: Boolean = false,
        question: Pair<WorkshopCloudModel?, String>? = null, followUp: WorkshopCard? = null) {
        if (openingProject || pickerStartInFlight || processingPickerToken != null || _picker.value != null || _state.value?.busy == true) return
        if (draftCount() != 0) {
            pickerProblem("Apply or cancel the current preview before opening another project.", "طبّق المعاينة الحالية أو ألغِها قبل فتح مشروع آخر.", "打开其他项目前，请先应用或取消当前预览。")
            return
        }
        openingProject = true
        viewModelScope.launch {
          try {
            val item =
                withContext(Dispatchers.IO) { store.list().firstOrNull { it.id == id } }
                    ?: return@launch
            if (recipe != null && recipe.photo != item.photo) return@launch
            if (_state.value?.busy == true || _assistantVisible.value) return@launch
            closeEngine()
            project = item
            trace.start()
            val restoredPanel =
                if (saved.get<String>("craftProject") == id) {
                    saved.get<String>("craftPanel")?.let { raw ->
                        CraftPanel.entries.firstOrNull { it.name == raw }
                    }
                } else null
            _state.value =
                CraftWorkspaceState(
                    projectId = id,
                    title = item.title,
                    photo = item.photo,
                    language = language,
                    busy = true,
                    panel = restoredPanel ?: if (item.photo) CraftPanel.ADJUST else CraftPanel.TIMELINE,
                    svgStudio = initialSvgStudioState(),
                    layerGen = initialLayerGenState(),
                    savedPhotoRecipes = cachedPhotoRecipes,
                )
            try {
                acquireProjectOwnership(item, importing = false)
                constructOwnedEngine(item)
                nativeSessionId = UUID.randomUUID().toString()
                refresh()
                renderCommitted()
                val restoredWorkspaceDraft = restoreWorkspaceDraftOnOpen(item)
                if (!item.photo && !restoredWorkspaceDraft) {
                    val current = _state.value
                    if (current != null && current.clips.none { it.selected }) {
                        current.clips.singleOrNull {
                            it.track == "V1" && craftVideoClipContains(it.start, it.duration, current.time)
                        }?.let { primary ->
                            try {
                                selectSingleClip(primary)
                                refresh()
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                // Selection is optional when reopening a project.
                            }
                        }
                    }
                }
                if (item.photo) {
                    restoreSavedSvgDraftOnOpen(item, requireEngine())
                }
                if (!restoredWorkspaceDraft && saved.get<String>("craftProject") == id) {
                    val savedDock = saved.get<String>("craftDock")
                    val savedTool = saved.get<String>("craftSelectedTool")
                    if (!savedDock.isNullOrBlank() || !savedTool.isNullOrBlank()) {
                        activePhotoDockName = savedDock
                        edit {
                            copy(
                                selectedTool = savedTool ?: selectedTool,
                                restoredDockName = savedDock ?: restoredDockName,
                                restoredDockToken =
                                    if (!savedDock.isNullOrBlank()) restoredDockToken + 1 else restoredDockToken,
                            )
                        }
                    }
                }
                restorePublication(item)
                if (_pickerRecovery.value == null) refreshPickerRecovery()
                saved.get<String>("craftPublicationNotice")?.let { notice ->
                    edit { copy(notice = notice) }
                    saved.remove<String>("craftPublicationNotice")
                }
                loadTraceIncidents(item)
                record(CraftTracePhase.OPENED)
                saved["craftProject"] = id
            } catch (e: Exception) {
                closeEngine()
                if (e is CancellationException) throw e
                edit { copy(error = e.message ?: "The native project could not be opened") }
            } finally {
                edit { copy(busy = false) }
            }
          } catch (e: Exception) {
            if (e is CancellationException) throw e
            edit { copy(busy = false, error = e.message ?: "The previous session could not close") }
          } finally {
            openingProject = false
          }
          if (followUp != null && project?.id == id && engine != null && _state.value?.error == null) {
              _state.value?.let { deliverWorkshopResult(followUp, it) }
          }
          if ((recipe != null || chat) && project?.id == id && engine != null && _state.value?.error == null) {
              launchWorkshopOnActiveProject(id, recipe)
              if (question != null && _assistantVisible.value) {
                  val session = nativeSessionId
                  val generation = assistantGeneration
                  assistantJob?.join()
                  if (workshop.awaitOpen(id) && project?.id == id && session == nativeSessionId &&
                      generation == assistantGeneration && _assistantVisible.value &&
                      (question.first == null || workshopUi.value.cloudModel == question.first) &&
                      !sendWorkshopRequest(question.second, forceLocal = question.first == null) && _assistant.value.error == null) {
                      _assistant.update { it.copy(error = aiText(language,
                          "Message not sent. Check the model and try again.",
                          "لم تُرسل الرسالة. تحقّق من النموذج وحاول مجددًا.", "消息未发送。请检查模型后重试。")) }
                  }
              }
          }
        }
    }

    private suspend fun launchWorkshopOnActiveProject(id: String, recipe: WorkshopCard.Workflow?) {
        if (recipe == null) {
            openAssistant()
            if (!_assistantVisible.value) _messages.emit(aiText(language,
                "Finish the current edit, then open Chat.", "أكمل التعديل الحالي ثم افتح المحادثة.", "完成当前编辑后打开对话。"))
            return
        }
        val rawRecipe = recipe.recipe
        if (recipe.photo && rawRecipe != null && rawRecipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }) {
            runWorkshopVectorizeRecipe(recipe.title, rawRecipe)
            return
        }
        openAssistant()
        if (_assistantVisible.value) {
            val message = workshop.attachWhenOpen(id, recipe)
            assistantJob?.join()
            if (message != null && project?.id == id)
                rawRecipe?.let { previewOfferedWorkshopRecipe(message, it) }
        } else _messages.emit("Open Chat to use the recipe.")
    }

    fun action(action: CraftAction) {
        if (action is CraftAction.DockChanged) {
            activePhotoDockName = action.dockName
            if (action.dockName != null) saved["craftDock"] = action.dockName
            else saved.remove<String>("craftDock")
            return
        }
        if (action is CraftAction.TimelineStrips) {
            loadTimelineStrips(action.ids)
            return
        }
        if (action is CraftAction.Thumbnails) {
            thumbnails(action.ids)
            return
        }
        if (action is CraftAction.LoadVideoEffects) {
            loadVideoEffects()
            return
        }
        if (action == CraftAction.LoadFonts) {
            loadFonts()
            return
        }
        if (action == CraftAction.LoadBrushPresets) {
            loadBrushPresets()
            return
        }
        if (action == CraftAction.ImportSvgForReview) {
            val current = _state.value ?: return
            if (current.photo && !current.busy && !current.svgStudio.running && current.svgStudio.processedSvg.isNullOrBlank()) {
                if (current.draftCount == 0) _auxPicker.value = CraftAuxiliaryRequest(CraftAuxiliaryImport.SVG)
                else edit { copy(notice = "Apply or discard your current edits first.") }
            }
            return
        }
        if (action == CraftAction.ImportFont) {
            _auxPicker.value = CraftAuxiliaryRequest(CraftAuxiliaryImport.FONT)
            return
        }
        if (action == CraftAction.ImportBrushImage) {
            _auxPicker.value = CraftAuxiliaryRequest(CraftAuxiliaryImport.BRUSH_IMAGE)
            return
        }
        if (action == CraftAction.ImportBrushAbr) {
            _auxPicker.value = CraftAuxiliaryRequest(CraftAuxiliaryImport.BRUSH_ABR)
            return
        }
        if (action is CraftAction.SampleColor) {
            sampleCanvasColor(action)
            return
        }
        if (action == CraftAction.OpenSvgServerSettings || action == CraftAction.OpenLayerGenSettings) {
            _openAiModelsEvents.tryEmit(Unit)
            return
        }
        if (action is CraftAction.ConfigureLayerGen) {
            edit {
                copy(
                    layerGen =
                        layerGen.copy(
                            layers = action.layers?.coerceIn(1, 32) ?: layerGen.layers,
                            resolution = action.resolution?.let { if (it == 1024) 1024 else 512 } ?: layerGen.resolution,
                            speed = action.speed?.takeIf { it == "exact" || it == "fast" } ?: layerGen.speed,
                            prompt = action.prompt ?: layerGen.prompt,
                            planText = action.planText ?: layerGen.planText,
                            usePlanMode = action.usePlanMode ?: layerGen.usePlanMode,
                            seedText = action.seedText ?: layerGen.seedText,
                            hideOriginalAfterSplit = action.hideOriginalAfterSplit ?: layerGen.hideOriginalAfterSplit,
                            lastError = null,
                        )
                )
            }
            return
        }
        if (action == CraftAction.ProbeLayerGenServer) {
            probeLayerGenServer()
            return
        }
        if (action == CraftAction.StartLayerGenSplit) {
            startLayerGenSplit()
            return
        }
        if (action == CraftAction.CancelLayerGenSplit) {
            cancelLayerGenSplit()
            return
        }
        if (action == CraftAction.StopVectorizeKeep) {
            svgStopKeepFlag.set(true)
            UnlimitedSvgLocalRuntime.requestStopKeep()
            UnlimitedSvgVectorizeHost.update(
                subtitle = "Pausing & saving SVG layer…",
                pausing = true,
            )
            edit {
                copy(
                    svgStudio =
                        svgStudio.copy(
                            earlyStopping = true,
                            statusText = "Pausing cleanly — saving layer & keeping live KV cache…",
                        )
                )
            }
            return
        }
        if (action == CraftAction.CancelVectorize) {
            cancelSvgVectorize()
            return
        }
        if (action is CraftAction.OpenVectorizeStudio) {
            openVectorizeStudio(action)
            return
        }
        if (action is CraftAction.ConfigureVectorize) {
            edit {
                val nextMode = action.mode ?: svgStudio.mode
                val nextBudget =
                    action.budget
                        ?: if (action.mode != null) nextMode.defaultBudget else svgStudio.budget
                copy(
                    svgStudio =
                        svgStudio.copy(
                            mode = nextMode,
                            scope = action.scope ?: svgStudio.scope,
                            budget = nextBudget,
                            passTargetTokens = nextBudget.tokens,
                            temperature = action.temperature ?: svgStudio.temperature,
                            stripBackground =
                                if (action.mode != null) nextMode.autoStripBg
                                else svgStudio.stripBackground,
                        )
                )
            }
            return
        }
        if (action is CraftAction.SelectSvgSwatch) {
            edit { copy(svgStudio = svgStudio.copy(selectedSwatchHex = action.hex)) }
            return
        }
        if (action is CraftAction.StartVectorize) {
            startPhotoVectorize(
                mode = action.mode,
                scope = action.scope,
                temperature = action.temperature,
                stripBackground = action.stripBackground,
                simplifyPaths = action.simplifyPaths,
                maxTokens = action.maxTokens ?: _state.value?.svgStudio?.budget?.tokens ?: action.mode.defaultBudget.tokens,
            )
            return
        }
        if (action is CraftAction.ContinueVectorize) {
            continuePhotoVectorize(action.additionalTokens)
            return
        }
        if (action is CraftAction.ContinueSavedSvgLayer) {
            continueSavedSvgLayer(action.layerId, action.additionalTokens)
            return
        }
        if (action == CraftAction.FinishVectorizeReview) {
            finishSvgVectorizeReview()
            return
        }
        if (action is CraftAction.UpdateActiveLayerSvgCleanup) {
            updateActiveLayerSvgCleanup(action.stripBackground, action.simplifyPaths)
            return
        }
        if (action is CraftAction.UpdateSvgCleanup) {
            updateSvgCleanup(action.stripBackground, action.simplifyPaths)
            return
        }
        if (action is CraftAction.RecolorSvgSwatch) {
            recolorSvgSwatch(action.fromHex, action.toHex, action.applyToActiveLayer)
            return
        }
        if (action is CraftAction.ApplyVectorize) {
            applyVectorizeResult(action.target, action.layerName)
            return
        }
        if (action is CraftAction.ApplySvgPresetFx) {
            applySvgPresetFx(action.preset)
            return
        }
        if (action == CraftAction.ExportCurrentSvg) {
            export("svg", "{}")
            return
        }
        if (action == CraftAction.ExportCurrentSvgPng) {
            export("svg_png", "{}")
            return
        }
        if (action is CraftAction.SetSvgPreviewMode) {
            setSvgPreviewMode(action.isolatedGrid)
            return
        }
        if (action is CraftAction.SaveSvgToVideoOverlays) {
            saveCurrentSvgToVideoOverlays(action.name)
            return
        }
        if (action is CraftAction.PlaceVideoSvgOverlay) {
            placeVideoSvgOverlay(action.overlayId)
            return
        }
        if (action is CraftAction.VectorizeVideoFrameOverlay) {
            vectorizeVideoFrameOverlay(action.mode, action.stripBackground)
            return
        }
        if (openingProject || processingPickerToken != null || _assistant.value.operation != CraftAssistantOperation.IDLE || _assistantVisible.value) return
        if (action == CraftAction.ClearSelection) {
            if (_state.value?.busy != true && _state.value?.photo == true) {
                clearPhotoSelection()
            }
            return
        }
        if (action is CraftAction.LayerCommand) {
            val s = _state.value
            if (s != null && s.photo && !s.busy && drafts.isEmpty()) {
                val allowed = when (action.id) {
                    "layer.setProps" -> parseCraftParameters(action.json)?.let { obj ->
                        obj.containsKey("visible") && obj.keys.all { it in setOf("layer", "visible") }
                    } == true
                    "layer.new.layerFromBackground",
                    "layer.removeBackground",
                    "image.trim",
                    "image.revealAll",
                    "layer.align.leftEdges",
                    "layer.align.horizontalCenters",
                    "layer.align.rightEdges",
                    "layer.align.topEdges",
                    "layer.align.verticalCenters",
                    "layer.align.bottomEdges",
                    "edit.transform.flipHorizontal",
                    "edit.transform.flipVertical",
                    "edit.transform.rotate90Cw",
                    "edit.transform.rotate90Ccw",
                    "edit.transform.rotate180",
                    "layer.showOnly",
                    "layer.toggleLockTransparency",
                    "layer.setLabelColor",
                    "layer.setExpanded",
                    "layer.arrange.bringToFront",
                    "layer.arrange.sendToBack",
                    "layer.arrange.bringForward",
                    "layer.arrange.sendBackward",
                    "layer.stampVisible",
                    "layer.mergeVisible",
                    "layer.layerStyle.copyLayerStyle",
                    "layer.layerStyle.pasteLayerStyle",
                    "layer.layerMask.revealSelection",
                    "layer.layerMask.hideSelection",
                    "layer.layerMask.delete",
                    "layer.layerMask.apply",
                    "layer.toggleMaskOverlay",
                    "image.mode.rgb",
                    "image.mode.grayscale",
                    "image.mode.cmyk",
                    "image.mode.lab",
                    "image.mode.bits8",
                    "image.mode.bits16",
                    "image.autoTone",
                    "image.autoContrast",
                    "image.autoColor",
                    "image.adjustments.equalize",
                    "layer.smartObjects.convertToSmartObject",
                    "layer.smartObjects.convertToLayers",
                    "layer.lockLayers",
                    "layer.groupLayers",
                    "layer.ungroupLayers",
                    "layer.new.layerViaCopy",
                    "layer.new.layerViaCut",
                    "select.all",
                    "select.modify.smooth",
                    "select.modify.border",
                    -> true
                    else -> false
                }
                if (allowed) runCommand(action.id, action.json)
            }
            return
        }
        if (action == CraftAction.Undo) {
            if (_state.value?.busy == true) return
            if (drafts.isNotEmpty()) {
                undoDraftStep()
            } else if (_state.value?.canUndo == true) {
                undoneDrafts.clear()
                runCommand("edit.undo")
            }
            return
        }
        if (action == CraftAction.Redo) {
            if (_state.value?.busy == true) return
            if (undoneDrafts.isNotEmpty()) {
                redoDraftStep()
            } else if (drafts.isEmpty() && _state.value?.canRedo == true) {
                runCommand("edit.redo")
            }
            return
        }
        if (action != CraftAction.StartGainAudition && action != CraftAction.StopGainAudition &&
            action != CraftAction.Apply && action != CraftAction.ApplyAndOpenExport && action != CraftAction.ApplyAndLeave
        ) {
            if (gainAuditionJob != null) stopGainAudition()
            if (action !is CraftAction.Panel && action !is CraftAction.Query && action !is CraftAction.Category && action !is CraftAction.SelectTool && action != CraftAction.ClearError) {
                gainAuditionReceipt = null
                audioTrackAuditionReceipt = null
                audioFadeAuditionReceipt = null
                edit { copy(gainAuditionReviewed = false) }
            }
        }
        if ("type.create" in drafts) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "type.create"
                is CraftAction.Stage -> action.id != "type.create"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, is CraftAction.SelectClip,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the staged text before editing other layers.") }
                return
            }
        }
        if (photoDecontaminateDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != PHOTO_COLOR_DECONTAMINATE
                is CraftAction.Stage -> action.id != PHOTO_COLOR_DECONTAMINATE
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the fringe correction before other edits.") }
                return
            }
        }
        if (photoLayerDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "layer.setProps"
                is CraftAction.Stage -> action.id != "layer.setProps"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the layer properties before other edits.") }
                return
            }
        }
        if (photoRenameDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "layer.renameLayer"
                is CraftAction.Stage -> action.id != "layer.renameLayer"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the layer rename before other edits.") }
                return
            }
        }
        if (photoDuplicateDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "layer.duplicate"
                is CraftAction.Stage -> action.id != "layer.duplicate"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the duplicate before other edits.") }
                return
            }
        }
        if (photoDeleteDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "layer.delete"
                is CraftAction.Stage -> action.id != "layer.delete"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the layer removal before other edits.") }
                return
            }
        }
        if (photoTranslateDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "layer.translate"
                is CraftAction.Stage -> action.id != "layer.translate"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the layer move before other edits.") }
                return
            }
        }
        if (photoMaskDraftBase != null) {
            val command = photoMaskDraftBase?.command
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != command
                is CraftAction.Stage -> action.id != command
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the mask preview before other edits.") }
                return
            }
        }
        if (photoMaskPropertiesDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != PHOTO_MASK_EDIT
                is CraftAction.Stage -> action.id != PHOTO_MASK_EDIT
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the mask settings before other edits.") }
                return
            }
        }
        if (videoCropDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters, is CraftAction.Stage, is CraftAction.Gesture,
                is CraftAction.Run, is CraftAction.SetVideoParameter, is CraftAction.SetVideoTitle, is CraftAction.SetVideoGrade,
                is CraftAction.SelectClip, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the video crop before other timeline edits.") }
                return
            }
        }
        if (videoTitleDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters, is CraftAction.Stage, is CraftAction.Gesture,
                is CraftAction.Run, is CraftAction.SetVideoParameter, is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade,
                is CraftAction.SelectClip, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the title before other timeline edits.") }
                return
            }
        }
        if (clipRenameDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_RENAME_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_RENAME_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_RENAME_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the clip name before other edits.") }
                return
            }
        }
        if (clipFitDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_FIT_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_FIT_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_FIT_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the fit change before other edits.") }
                return
            }
        }
        if (clipUnlinkDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_UNLINK_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_UNLINK_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_UNLINK_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the unlink before other edits.") }
                return
            }
        }
        if (clipToggleDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_ENABLED_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_ENABLED_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_ENABLED_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the clip visibility change before other edits.") }
                return
            }
        }
        if (transitionRemovalDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != transitionRemovalDraftBase?.command
                is CraftAction.Stage -> action.id != transitionRemovalDraftBase?.command
                is CraftAction.RemoveDraft -> action.id != transitionRemovalDraftBase?.command
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the transition change before other timeline edits.") }
                return
            }
        }
        if (speedDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_SPEED_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_SPEED_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_SPEED_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the speed preview before other timeline edits.") }
                return
            }
        }
        if (clearDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_VIDEO_CLEAR_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_VIDEO_CLEAR_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_VIDEO_CLEAR_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel removing the clip before other timeline edits.") }
                return
            }
        }
        if (effectRemovalDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != effectRemovalDraftBase?.command
                is CraftAction.Stage -> action.id != effectRemovalDraftBase?.command
                is CraftAction.RemoveDraft -> action.id != effectRemovalDraftBase?.command
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the effect change before other timeline edits.") }
                return
            }
        }
        if (videoGradeDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters, is CraftAction.Stage, is CraftAction.Gesture,
                is CraftAction.Run, is CraftAction.Intensity, is CraftAction.RemoveDraft,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoTitle,
                is CraftAction.SelectLayer, is CraftAction.SelectClip, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the color adjustment before other timeline edits.") }
                return
            }
        }
        if (gradientDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "paint.gradient"
                is CraftAction.Stage -> action.id != "paint.gradient"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the gradient before other edits.") }
                return
            }
        }
        if (photoFillDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != "edit.fill"
                is CraftAction.Stage -> action.id != "edit.fill"
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SelectLayer, CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the fill before other edits.") }
                return
            }
        }
        if (selectionDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters, is CraftAction.Stage, is CraftAction.Gesture,
                is CraftAction.Intensity, is CraftAction.Run, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the selection before other edits.") }
                return
            }
        }
        if (slipDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_VIDEO_SLIP_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_VIDEO_SLIP_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_VIDEO_SLIP_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the slip before other timeline edits.") }
                return
            }
        }
        if (rollDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_VIDEO_ROLL_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_VIDEO_ROLL_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_VIDEO_ROLL_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the roll before other timeline edits.") }
                return
            }
        }
        if (moveDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_VIDEO_MOVE_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_VIDEO_MOVE_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_VIDEO_MOVE_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the clip move before other timeline edits.") }
                return
            }
        }
        if (gainDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_CLIP_GAIN_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_CLIP_GAIN_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_CLIP_GAIN_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the audio gain before other timeline edits.") }
                return
            }
        }
        if (audioTrackDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_AUDIO_TRACK_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_AUDIO_TRACK_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_AUDIO_TRACK_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the track preview before other timeline edits.") }
                return
            }
        }
        if (audioFadeDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters -> action.id != CRAFT_AUDIO_FADE_COMMAND
                is CraftAction.Stage -> action.id != CRAFT_AUDIO_FADE_COMMAND
                is CraftAction.RemoveDraft -> action.id != CRAFT_AUDIO_FADE_COMMAND
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the audio fade before other timeline edits.") }
                return
            }
        }
        if (videoDuplicateDraftBase != null) {
            val conflicts = when (action) {
                is CraftAction.Parameters, is CraftAction.Stage, is CraftAction.RemoveDraft,
                is CraftAction.Gesture, is CraftAction.Intensity, is CraftAction.Run,
                is CraftAction.SetVideoParameter, is CraftAction.RemoveVideoParameter,
                is CraftAction.SetVideoCrop, is CraftAction.SetVideoGrade, is CraftAction.SetVideoTitle,
                is CraftAction.SelectClip, is CraftAction.SelectLayer, CraftAction.StageVideoDuplicate,
                CraftAction.Undo, CraftAction.Redo, CraftAction.AddMedia -> true
                else -> false
            }
            if (conflicts) {
                edit { copy(error = "Apply or cancel the duplicate before other timeline edits.") }
                return
            }
        }
        when (action) {
            is CraftAction.Seek ->
                record(
                    CraftTracePhase.SELECTED,
                    details =
                        buildJsonObject {
                            put("action", "seek")
                            put("time", action.time)
                        },
                )
            is CraftAction.SelectLayer ->
                record(
                    CraftTracePhase.SELECTED,
                    "layer.select",
                    buildJsonObject { put("layer", action.id) },
                )
            is CraftAction.SelectClip ->
                record(
                    CraftTracePhase.SELECTED,
                    "timeline.select",
                    buildJsonObject { put("clip", action.id) },
                )
            is CraftAction.Panel ->
                record(
                    CraftTracePhase.SELECTED,
                    details = buildJsonObject { put("panel", action.panel.name) },
                )
            else -> Unit
        }
        when (action) {
            is CraftVideoEffectReorder -> reviewReorder(action)
            CraftAction.Back -> back()
            is CraftAction.Panel -> {
                if (action.panel != CraftPanel.CROP) cancelPhotoCropView()
                saved["craftPanel"] = action.panel.name
                edit { copy(panel = action.panel, error = null, videoExportPresetId = null, photoExportFormatId = null,
                    notice = if (action.panel == CraftPanel.EXPORT && !exportRetryAvailable) null else notice) }
            }
            is CraftAction.Query -> edit { copy(query = action.value) }
            is CraftAction.Category -> edit { copy(category = action.value) }
            is CraftAction.SelectTool -> {
                if (action.id != PHOTO_CROP_COMMAND) cancelPhotoCropView()
                if (action.previewFilter) cancelThumbnails()
                val nextTool = action.id.takeIf { it.isNotBlank() }
                if (nextTool != null) saved["craftSelectedTool"] = nextTool
                else saved.remove<String>("craftSelectedTool")
                edit { copy(selectedTool = nextTool, result = null) }
                if (_state.value?.photo == true && action.id == "image.adjustments.shadowsHighlights" &&
                    _state.value?.parameters?.containsKey(action.id) == false) {
                    edit { copy(parameters = parameters + (action.id to photoShadowsHighlightsNeutralDefaults().toString())) }
                }
                if (_state.value?.photo == true && action.id == PHOTO_FILTER_ADJUSTMENT &&
                    _state.value?.parameters?.containsKey(action.id) == false) {
                    edit { copy(parameters = parameters + (action.id to photoFilterNeutralDefaults().toString())) }
                }
                if (_state.value?.photo == true && action.id == PHOTO_COLOR_DECONTAMINATE &&
                    _state.value?.parameters?.containsKey(action.id) == false) {
                    edit { copy(parameters = parameters + (action.id to photoColorDecontaminateNeutralDefaults().toString())) }
                }
                if (_state.value?.photo == true && action.id == PHOTO_CAMERA_RAW &&
                    _state.value?.parameters?.containsKey(action.id) == false) {
                    edit { copy(parameters = parameters + (action.id to photoCameraRawDefaults().toString())) }
                }
                record(CraftTracePhase.SELECTED, action.id.takeIf { it.isNotBlank() })
                val selected = tool(action.id)
                val current = _state.value
                if (action.id != PHOTO_GAUSSIAN_BLUR && action.previewFilter && current?.photo == true &&
                    selected?.enabled == true && selected.previewable && action.id !in current.stagedTools
                ) {
                    if (craftUsesIntensity(action.id)) {
                        intensity(action.id, current.parameters["${action.id}:intensity"]?.toIntOrNull() ?: 100)
                    } else stage(action.id)
                } else if (action.id != PHOTO_GAUSSIAN_BLUR && current?.photo == true && selected?.enabled == true &&
                    selected.previewable && (action.id.startsWith("filter.blur.") || action.id == "filter.blurGallery.tiltShift" || action.id == "filter.blurGallery.irisBlur" || action.id == "filter.blurGallery.fieldBlur" || action.id == "filter.blurGallery.spinBlur" || action.id == "filter.blurGallery.pathBlur") &&
                    action.id !in current.stagedTools && current.parameters["${action.id}:intensity"] == null) {
                    intensity(action.id, craftDefaultIntensity(action.id))
                } else if (_state.value?.photo == true && selected?.enabled == true && selected.previewable &&
                    action.id.startsWith("image.imageRotation.") && selected.parameters.trim() == "{}") {
                    stage(action.id)
                }
            }
            is CraftAction.Parameters -> {
                edit { copy(parameters = parameters + (action.id to action.json)) }
                if (_state.value?.photo == false && action.id == CRAFT_CLIP_RENAME_COMMAND) {
                    val context = _state.value?.clipRenameContext
                    val params = parseCraftParameters(action.json)
                    val name = if (context != null && params != null) craftClipRenameName(context, params) else null
                    if (context != null && name == context.name) {
                        if (CRAFT_CLIP_RENAME_COMMAND in drafts) removeDraft(CRAFT_CLIP_RENAME_COMMAND)
                        return
                    }
                }
                if (_state.value?.photo == false && action.id == CRAFT_CLIP_SPEED_COMMAND) {
                    val selected = _state.value?.clips?.singleOrNull { it.selected }
                    val speed = selected?.let { craftClipSpeedDraft(it.id, it.speed, it.reverse, action.json, _state.value?.videoSpeedImpact?.audioPartnerId) }
                    if (selected != null && speed != null && speed.speedPercent == selected.speed?.times(100)?.toFloat() &&
                        speed.reverse == selected.reverse) {
                        // Crossing the original rate during a drag should not start a busy operation.
                        val original = _state.value?.takeIf { speedDraftIsCurrent(it, checkParameters = false) }
                            ?.let { speedDraftBase?.original }
                        val removed = drafts.remove(CRAFT_CLIP_SPEED_COMMAND) != null
                        speedDraftBase = null
                        if (removed) {
                            cancelPreviewWork()
                            generation++
                            edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
                            when {
                                drafts.isNotEmpty() -> preview()
                                original != null -> edit { copy(image = original, draftBeforeImage = null) }
                                else -> operation { renderCommitted() }
                            }
                        }
                        return
                    }
                }
                val neutralPhotoAdjustment =
                    if (_state.value?.photo == true)
                        parseCraftParameters(action.json)?.let { params ->
                            when (action.id) {
                                "image.adjustments.brightnessContrast" -> photoBrightnessContrastIsNeutral(params)
                                "image.adjustments.exposure" -> photoExposureIsNeutral(params)
                                "image.adjustments.vibrance" -> photoVibranceIsNeutral(params)
                                "image.adjustments.hueSaturation" -> photoHueSaturationIsNeutral(params)
                                "image.adjustments.colorBalance" -> photoColorBalanceIsNeutral(params)
                                "image.adjustments.shadowsHighlights" -> photoShadowsHighlightsIsNeutral(params)
                                "image.adjustments.levels" -> photoLevelsIsNeutral(params)
                                "image.adjustments.selectiveColor" -> photoSelectiveColorIsNeutral(params)
                                "image.adjustments.curves" -> photoCurvesIsNeutral(params)
                                PHOTO_GAUSSIAN_BLUR -> (params["radius"] as? JsonPrimitive)?.doubleOrNull == 0.0
                                "image.adjustments.colorLookup" -> photoLookupIsNeutral(params)
                                PHOTO_FILTER_ADJUSTMENT -> photoFilterIsNeutral(params)
                                PHOTO_CHANNEL_MIXER -> photoChannelMixerIsNeutral(params)
                                PHOTO_CAMERA_RAW -> photoCameraRawIsNeutral(params)
                                PHOTO_FILTER_GALLERY -> photoGalleryIsNeutral(params)
                                PHOTO_REPLACE_COLOR -> photoReplaceColorIsNeutral(params)
                                PHOTO_LENS_CORRECTION -> photoLensCorrectionIsNeutral(params)
                                PHOTO_SHEAR -> photoShearIsNeutral(params)
                                PHOTO_ROTATE_CANVAS -> photoRotateCanvasIsNeutral(params)
                                PHOTO_COLOR_DECONTAMINATE -> photoColorDecontaminateIsNeutral(params)
                                "type.create" -> _state.value?.let {
                                    photoStyledTextIsEmpty(params, it.width, it.height)
                                } == true
                                "image.imageSize" -> _state.value?.let {
                                    photoResizeIsNeutral(params, it.width, it.height)
                                } == true
                                "image.canvasSize" -> _state.value?.let {
                                    photoCanvasIsNeutral(params, it.width, it.height)
                                } == true
                                "edit.fill" -> _state.value?.photoLayerBlendTarget?.let {
                                    photoFillIsNeutral(it, params)
                                } == true
                                "layer.setProps" -> _state.value?.photoLayerBlendTarget?.let {
                                    photoLayerBlendPropsAreUnchanged(it, params)
                                } == true
                                "layer.renameLayer" -> _state.value?.photoLayerBlendTarget?.let {
                                    photoLayerRenameIsNeutral(it, params)
                                } == true
                                "layer.translate" -> _state.value?.photoLayerTranslateContext?.let {
                                    photoLayerTranslateIsNeutral(it, params)
                                } == true
                                PHOTO_FREE_TRANSFORM -> photoFreeTransformIsNeutral(params)
                                PHOTO_PERSPECTIVE_CROP -> _state.value?.let {
                                    photoPerspectiveQuadIsNeutral(
                                        photoPerspectiveQuadFromParams(params, it.width, it.height),
                                        it.width,
                                        it.height,
                                    )
                                } == true
                                PHOTO_MASK_EDIT -> _state.value?.photoMaskPropertiesContext?.let {
                                    photoMaskPropertiesAreUnchanged(it, params)
                                } == true
                                else -> false
                            }
                        } == true
                    else false
                if (neutralPhotoAdjustment) {
                    val removed = drafts.remove(action.id) != null
                    drafts.remove("${action.id}:fade")
                    if (action.id == "layer.setProps") {
                        photoLayerDraftBase = null
                        edit { copy(parameters = parameters - action.id) }
                    }
                    if (action.id == PHOTO_COLOR_DECONTAMINATE) photoDecontaminateDraftBase = null
                    if (action.id == "edit.fill") photoFillDraftBase = null
                    if (action.id == "layer.renameLayer") {
                        photoRenameDraftBase = null
                        edit { copy(parameters = parameters - action.id) }
                    }
                    if (action.id == "layer.translate") {
                        photoTranslateDraftBase = null
                        edit { copy(parameters = parameters - action.id) }
                    }
                    if (action.id == PHOTO_MASK_EDIT) {
                        photoMaskPropertiesDraftBase = null
                        edit { copy(parameters = parameters - action.id) }
                    }
                    if (removed) {
                        cancelPreviewWork()
                        generation++
                        edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
                        if (drafts.isEmpty()) restorePhotoPreview() else preview()
                    }
                    return
                }
                val gestureConfigOnly =
                    action.id.startsWith("paint.") ||
                        action.id in setOf(
                            "shape.create",
                            "path.set",
                            "select.magicWand",
                            "select.lasso",
                            "select.brush",
                            "select.magneticLasso",
                            "select.object",
                            "filter.liquify",
                            "brush.defineFromSelection",
                        ) ||
                        (action.id == "select.rect" && parseCraftParameters(action.json)?.let { p ->
                            p["width"] == null || p["height"] == null
                        } == true)
                if (tool(action.id)?.let { it.enabled && it.previewable } == true && !gestureConfigOnly) {
                    if (_state.value?.photo == true && craftUsesIntensity(action.id))
                        intensity(
                            action.id,
                            (_state.value?.parameters?.get("${action.id}:intensity")?.toIntOrNull()
                                ?: if (action.id == "image.adjustments.colorLookup") 100
                                else craftDefaultIntensity(action.id)),
                        )
                    else stage(action.id)
                }
            }
            is CraftAction.Stage -> stage(action.id)
            is CraftAction.SetVideoParameter -> setVideoParameter(action.key, action.value)
            is CraftAction.RemoveVideoParameter -> removeVideoParameter(action.key)
            is CraftAction.SetVideoCrop -> setVideoCrop(action.draft)
            is PhotoLaneAAction -> photoLaneAAction(action)
            is CraftAction.SetVideoGrade -> setVideoGrade(action.draft)
            is CraftAction.SetVideoTitle -> setVideoTitle(action.draft)
            CraftAction.StageVideoDuplicate -> stageVideoDuplicate()
            CraftAction.StartGainAudition -> startGainAudition()
            CraftAction.StopGainAudition -> stopGainAudition()
            is CraftAction.RemoveDraft -> removeDraft(action.id)
            is CraftAction.Gesture -> {
                if (_state.value?.photo == true && (action.id in setOf("layer.delete", "layer.translate", PHOTO_MASK_EDIT) || action.id in photoMaskCommands)) {
                    edit { copy(error = "Use the dedicated layer control.") }
                    return
                }
                if (_state.value?.photo == false && (action.id in setOf(CRAFT_VIDEO_TRIM_COMMAND, CRAFT_VIDEO_TITLE_COMMAND, CRAFT_VIDEO_SLIP_COMMAND, CRAFT_VIDEO_ROLL_COMMAND, CRAFT_VIDEO_MOVE_COMMAND, CRAFT_CLIP_GAIN_COMMAND, CRAFT_AUDIO_TRACK_COMMAND, CRAFT_AUDIO_FADE_COMMAND, CRAFT_CLIP_ENABLED_COMMAND, CRAFT_CLIP_UNLINK_COMMAND, CRAFT_CLIP_FIT_COMMAND, CRAFT_CLIP_RENAME_COMMAND) || action.id in craftVideoEffectStackCommands || action.id == CRAFT_VIDEO_CLEAR_COMMAND || action.id == CRAFT_CLIP_SPEED_COMMAND || action.id == CRAFT_REMOVE_VIDEO_TRANSITION || action.id == CRAFT_EDIT_VIDEO_TRANSITION)) {
                    edit { copy(error = "Use the dedicated timeline control for this edit.") }
                    return
                }
                if (_state.value?.photo == false && drafts.isNotEmpty()) {
                    edit { copy(error = "Apply or cancel the current timeline edit first.") }
                    return
                }
                if (videoParameterDrafts.isNotEmpty() || transitionDraftBase != null || frameHoldDraftBase != null || trimDraftBase != null || slipDraftBase != null || rollDraftBase != null || moveDraftBase != null || videoDuplicateDraftBase != null || gainDraftBase != null || audioTrackDraftBase != null || audioFadeDraftBase != null || flipDraftBase != null || effectRemovalDraftBase != null || clearDraftBase != null || speedDraftBase != null || transitionRemovalDraftBase != null || videoCropDraftBase != null || videoGradeDraftBase != null || videoTitleDraftBase != null || clipToggleDraftBase != null || clipUnlinkDraftBase != null || clipFitDraftBase != null || clipRenameDraftBase != null) {
                    edit { copy(error = "Apply or cancel the current clip changes first") }
                    return
                }
                if (_state.value?.busy != true) {
                    stopPlayback()
                    val params = parseCraftParameters(action.json)
                    if (params == null) {
                        invalidatePreview()
                        return
                    }
                    undoneDrafts.clear()
                    // Instant selection actions when no other draft is open so selection bounds & marching ants appear immediately.
                    if (_state.value?.photo == true && drafts.isEmpty() && action.id in setOf(
                            "select.rect",
                            "select.magicWand",
                            "select.lasso",
                            "select.brush",
                            "select.magneticLasso",
                            "select.object",
                            "select.subject",
                            "select.inverse",
                            "select.modify.feather",
                            "select.modify.expand",
                            "select.modify.contract",
                            "select.all",
                            "select.deselect",
                        )
                    ) {
                        runCommand(action.id, action.json)
                        return
                    }
                    val addedKeys = mutableListOf<String>()
                    if (_state.value?.photo == true && (action.id.startsWith("paint.") || action.id == "filter.liquify")) {
                        val lastLayerCreator = drafts.values.lastOrNull {
                            it.id in setOf("shape.create", "type.create", "layer.new.layer")
                        }?.id
                        val activeLayer = _state.value?.layers?.firstOrNull { it.selected }
                        val activeType = activeLayer?.type
                        val activeCommittedNonPixel = activeType != null &&
                            !activeType.equals("Raster", ignoreCase = true) &&
                            !activeType.equals("Pixel", ignoreCase = true) &&
                            !activeType.equals("Background", ignoreCase = true) &&
                            lastLayerCreator != "layer.new.layer"
                        val isEraseStroke = (params["erase"] as? JsonPrimitive)?.booleanOrNull == true
                        val isNonDestructiveDrawTool =
                            (action.id == "paint.stroke" && !isEraseStroke) ||
                                action.id == "paint.pencil" ||
                                action.id == "paint.mixerBrush"
                        val activeIsBasePhoto =
                            activeLayer != null &&
                                (activeLayer.type.equals("Background", ignoreCase = true) ||
                                    activeLayer.name.equals("Background", ignoreCase = true) ||
                                    _state.value?.layers?.size == 1)
                        val needsDedicatedDrawLayer =
                            isNonDestructiveDrawTool && activeIsBasePhoto && lastLayerCreator != "layer.new.layer"
                        if (lastLayerCreator in setOf("shape.create", "type.create") || activeCommittedNonPixel || needsDedicatedDrawLayer) {
                            val autoKey = "hearth.auto_paint_layer:${UUID.randomUUID()}"
                            drafts[autoKey] = CraftEdit("layer.new.layer", JsonObject(emptyMap()))
                            addedKeys.add(autoKey)
                        }
                    }
                    val gestureKey = "${action.id}:${UUID.randomUUID()}"
                    drafts[gestureKey] = CraftEdit(action.id, params)
                    addedKeys.add(gestureKey)
                    lastGestureDraftKeys = addedKeys
                    edit {
                        copy(
                            draftCount = draftCount(),
                            previewReady = false,
                            notice = null,
                            parameters = if (action.id == "select.rect") parameters + ("select.rect" to action.json) else parameters,
                        )
                    }
                    record(CraftTracePhase.DRAFT_CHANGED, action.id, params)
                    preview()
                }
            }
            is CraftAction.Intensity -> if (_state.value?.photo == false && action.id in setOf(CRAFT_AUDIO_FADE_COMMAND, CRAFT_VIDEO_ROLL_COMMAND))
                edit { copy(error = "Use the dedicated timeline control for this edit.") }
            else intensity(action.id, action.amount)
            is CraftAction.Run -> {
                if (_state.value?.photo == true && (action.id in setOf("layer.delete", "layer.translate", PHOTO_MASK_EDIT) || action.id in photoMaskCommands))
                    edit { copy(error = "Use the dedicated layer control.") }
                else if (_state.value?.photo == false && (action.id in setOf(CRAFT_VIDEO_TRIM_COMMAND, CRAFT_VIDEO_TITLE_COMMAND, CRAFT_VIDEO_SLIP_COMMAND, CRAFT_VIDEO_ROLL_COMMAND, CRAFT_VIDEO_MOVE_COMMAND, CRAFT_CLIP_GAIN_COMMAND, CRAFT_AUDIO_TRACK_COMMAND, CRAFT_AUDIO_FADE_COMMAND, CRAFT_CLIP_ENABLED_COMMAND, CRAFT_CLIP_UNLINK_COMMAND, CRAFT_CLIP_FIT_COMMAND, CRAFT_CLIP_RENAME_COMMAND) || action.id in craftVideoEffectStackCommands || action.id == CRAFT_VIDEO_CLEAR_COMMAND || action.id == CRAFT_CLIP_SPEED_COMMAND || action.id == CRAFT_REMOVE_VIDEO_TRANSITION || action.id == CRAFT_EDIT_VIDEO_TRANSITION))
                    edit { copy(error = "Use the dedicated timeline control for this edit.") }
                else runCommand(action.id)
            }
            CraftAction.Apply -> apply()
            CraftAction.ApplyAndOpenExport -> apply { edit { copy(panel = CraftPanel.EXPORT, videoExportPresetId = null, photoExportFormatId = null) } }
            CraftAction.ApplyAndLeave -> {
                _exit.value = false
                apply(::leave)
            }
            CraftAction.Cancel -> cancel()
            CraftAction.Undo -> runCommand("edit.undo")
            CraftAction.Redo -> runCommand("edit.redo")
            is CraftAction.SelectLayer ->
                runCommand(
                    "layer.select",
                    buildJsonObject { put("layer", idValue(action.id)) }.toString(),
                )
            is CraftAction.SelectClip -> {
                val current = _state.value ?: return
                val clip = current.clips.singleOrNull { it.id == action.id } ?: return
                val seekTo = clip.start.takeUnless { craftVideoClipContains(it, clip.duration, current.time) }
                runCommand(
                    "timeline.select",
                    buildJsonObject { put("clips", buildJsonArray { add(idValue(action.id)) }); put("linked", false) }
                        .toString(),
                    seekTo = seekTo,
                )
            }
            is CraftAction.Seek -> {
                if (videoParameterDrafts.isNotEmpty() || transitionDraftBase != null || frameHoldDraftBase != null || trimDraftBase != null || slipDraftBase != null || rollDraftBase != null || moveDraftBase != null || videoDuplicateDraftBase != null || gainDraftBase != null || audioTrackDraftBase != null || audioFadeDraftBase != null || flipDraftBase != null || effectRemovalDraftBase != null || clearDraftBase != null || speedDraftBase != null || transitionRemovalDraftBase != null || videoCropDraftBase != null || videoGradeDraftBase != null || videoTitleDraftBase != null || clipToggleDraftBase != null || clipUnlinkDraftBase != null || clipFitDraftBase != null || clipRenameDraftBase != null) {
                    edit { copy(notice = "Apply or cancel the clip changes before moving the playhead.") }
                    return
                }
                stopPlayback()
                edit { copy(time = action.time, timelineSeekReady = false) }
                if (drafts.isEmpty()) seek(action.time) else preview()
            }
            is CraftAction.ReviewTransitionFrame -> {
                val state = _state.value ?: return
                val base = transitionDraftBase ?: return
                val frame = state.videoTransitionContext?.ticksPerFrame ?: return
                if (state.busy || state.playing || !transitionDraftIsCurrent(state) ||
                    craftVideoTransitionReviewFrame(base.plan, frame, action.step) == null) return
                edit { copy(transitionReviewStep = action.step, previewReady = false) }
                preview()
            }
            CraftAction.PlayPause -> togglePlayback()
            CraftAction.OpenLaunchVideo -> {
                val item = project?.takeUnless { it.photo } ?: return
                if (!_assistantVisible.value) {
                    openAssistant()
                    if (_assistantVisible.value) viewModelScope.launch {
                        workshop.attachWhenOpen(item.id, launchCard())
                    }
                }
            }
            CraftAction.AddOverlay, CraftAction.AddSoundtrack -> {
                val kind = if (action == CraftAction.AddOverlay) CraftPendingPickerKind.ADD_OVERLAY
                    else CraftPendingPickerKind.ADD_SOUNDTRACK
                beginPicker(photo = null, add = true, kind = kind)
            }
            CraftAction.AddMedia -> {
                if (drafts.isNotEmpty() && _state.value?.photo != true)
                    edit { copy(error = "Apply or cancel the preview before adding media") }
                else beginPicker(photo = if (_state.value?.photo == true) true else null, add = true)
            }
            is CraftAction.Export -> export(action.format, action.options, action.trimTransparent)
            is CraftAction.PickPhotoBatch -> {
                val current = _state.value ?: return
                val session = nativeSessionId ?: return
                if (!current.photo || current.busy || current.draftCount != 0 || _batchPicker.value != null) return
                val config = photoBatchSettings(action, current.savedPhotoRecipes)
                if (config == null) {
                    edit { copy(error = "Review the batch settings and choose an available preset.") }
                    return
                }
                _batchPicker.value = BatchPicker(UUID.randomUUID().toString(), current.projectId, session, config)
            }
            is CraftAction.ExportAllLayersZip -> export("layers_zip", "{}", visibleOnly = action.visibleOnly)
            CraftAction.ShowAllLayers -> showAllHiddenPhotoLayers()
            is CraftAction.ApplyPhotoPreset -> applyPhotoPresetDirect(action.title, action.recipe)
            is CraftAction.SaveCurrentPhotoRecipe -> saveCurrentPhotoEditsAsRecipe(action.name)
            is CraftAction.DeleteSavedPhotoRecipe -> deleteSavedPhotoRecipe(action.id)
            CraftAction.CancelExport -> {
                if (_state.value?.exportActive == true && _state.value?.exportCancelling == false) {
                    edit { copy(exportCancelling = true) }
                    exportJob?.cancel()
                }
            }
            CraftAction.RetryExport -> retryExport()
            CraftAction.DiscardExport -> discardExport()
            CraftAction.ClearError -> edit { copy(error = null, notice = null) }
            CraftAction.ClearSelection -> Unit
            is CraftAction.LayerCommand -> Unit
            // Handled before the edit guards at the top of action().
            is CraftAction.DockChanged,
            is CraftAction.TimelineStrips,
            is CraftAction.Thumbnails,
            CraftAction.LoadVideoEffects,
            CraftAction.LoadFonts,
            CraftAction.LoadBrushPresets,
            CraftAction.ImportFont,
            CraftAction.ImportBrushImage,
            CraftAction.ImportBrushAbr,
            is CraftAction.SampleColor,
            CraftAction.ImportSvgForReview,
            CraftAction.OpenSvgServerSettings,
            CraftAction.OpenLayerGenSettings,
            is CraftAction.ConfigureLayerGen,
            CraftAction.ProbeLayerGenServer,
            CraftAction.StartLayerGenSplit,
            CraftAction.CancelLayerGenSplit,
            is CraftAction.OpenVectorizeStudio,
            is CraftAction.ConfigureVectorize,
            is CraftAction.StartVectorize,
            is CraftAction.ContinueVectorize,
            is CraftAction.ContinueSavedSvgLayer,
            CraftAction.FinishVectorizeReview,
            is CraftAction.UpdateActiveLayerSvgCleanup,
            CraftAction.StopVectorizeKeep,
            CraftAction.CancelVectorize,
            is CraftAction.UpdateSvgCleanup,
            is CraftAction.SelectSvgSwatch,
            is CraftAction.RecolorSvgSwatch,
            is CraftAction.ApplyVectorize,
            is CraftAction.ApplySvgPresetFx,
            CraftAction.ExportCurrentSvg,
            CraftAction.ExportCurrentSvgPng,
            is CraftAction.SetSvgPreviewMode,
            is CraftAction.SaveSvgToVideoOverlays,
            is CraftAction.PlaceVideoSvgOverlay,
            is CraftAction.VectorizeVideoFrameOverlay -> Unit
            is CraftAction.StageSecondary -> stageSecondary(action.key, action.id, action.json)
            is CraftAction.RemoveSecondary -> removeSecondary(action.key)
            is CraftAction.StageVideoLook -> stageVideoLook(action.id)
        }
    }

    private fun tool(id: String) = _state.value?.tools?.firstOrNull { it.id == id }

    private fun draftCount() = drafts.keys.count {
        !it.endsWith(":fade") && !it.startsWith("hearth.video.crop:") && !it.startsWith("hearth.video.grade:") &&
            !it.startsWith("hearth.auto_paint_layer:")
    } + (if (videoCropDraft == null) 0 else 1) + (if (videoGradeDraft == null) 0 else 1)

    private fun hasBaseTrackedDraft(): Boolean =
        videoParameterDrafts.isNotEmpty() || videoDraftBase != null || transitionDraftBase != null ||
            frameHoldDraftBase != null || trimDraftBase != null || slipDraftBase != null || rollDraftBase != null ||
            moveDraftBase != null || videoDuplicateDraftBase != null || gainDraftBase != null ||
            audioTrackDraftBase != null || audioFadeDraftBase != null || photoDecontaminateDraftBase != null ||
            photoLayerDraftBase != null || photoRenameDraftBase != null || photoDuplicateDraftBase != null ||
            photoDeleteDraftBase != null || photoTranslateDraftBase != null || photoMaskDraftBase != null ||
            photoMaskPropertiesDraftBase != null || flipDraftBase != null || effectRemovalDraftBase != null ||
            clearDraftBase != null || speedDraftBase != null || transitionRemovalDraftBase != null ||
            clipToggleDraftBase != null || clipUnlinkDraftBase != null || clipFitDraftBase != null ||
            clipRenameDraftBase != null || videoCropDraftBase != null || videoGradeDraftBase != null ||
            gradientDraftBase != null || photoFillDraftBase != null || selectionDraftBase != null ||
            videoTitleDraftBase != null

    private fun undoDraftStep() {
        if (drafts.isEmpty()) return
        lastGestureDraftKeys = emptyList()
        if (hasBaseTrackedDraft()) {
            cancel()
            return
        }
        val lastKey = drafts.keys.last()
        val removed = mutableListOf<Pair<String, CraftEdit>>()
        drafts.remove(lastKey)?.let { removed.add(lastKey to it) }
        drafts.remove("$lastKey:fade")?.let { removed.add("$lastKey:fade" to it) }
        val prevKey = drafts.keys.lastOrNull()
        if (prevKey != null && prevKey.startsWith("hearth.auto_paint_layer:")) {
            drafts.remove(prevKey)?.let { removed.add(0, prevKey to it) }
        }
        if (removed.isNotEmpty()) undoneDrafts.add(removed)
        cancelPreviewWork()
        generation++
        edit {
            copy(
                draftCount = draftCount(),
                previewReady = false,
                previewBusy = false,
                error = null,
                parameters = if (lastKey == "type.create") parameters - "type.create" else parameters,
            )
        }
        if (drafts.isEmpty()) {
            clearWorkspaceDraftAsync()
            if (_state.value?.photo == true) restorePhotoPreview() else operation { renderCommitted() }
        } else {
            preview()
        }
    }

    private fun redoDraftStep() {
        if (undoneDrafts.isEmpty()) return
        lastGestureDraftKeys = emptyList()
        val group = undoneDrafts.removeAt(undoneDrafts.lastIndex)
        group.forEach { (k, v) -> drafts[k] = v }
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        preview()
    }

    /** Immediately clear any active committed and/or staged photo selection while preserving non-selection drafts. */
    private fun clearPhotoSelection() {
        val s = _state.value ?: return
        if (!s.photo || s.busy) return
        val selectionDependentIds = setOf(
            "edit.contentAwareFill",
            "edit.deleteAndFillSelection",
            "brush.defineFromSelection",
            "layer.mask.addRevealSelection",
            "layer.mask.addHideSelection",
            "layer.layerMask.revealSelection",
            "layer.layerMask.hideSelection",
        )
        val hadCommitted = s.photoSelectionBounds != null ||
            s.photoSelectionContext?.hasSelection == true ||
            s.tools.any { it.id == "select.deselect" && it.enabled }
        val stagedSelKeys = drafts.entries
            .filter { (_, e) -> e.id.startsWith("select.") || e.id in selectionDependentIds }
            .map { it.key }
        // Strip stale marquee coordinates from select.rect parameters so toggling Rect/Ellipse never resurrects a cleared selection.
        fun cleanedRectParams(params: Map<String, String>): Map<String, String> {
            val raw = params["select.rect"] ?: return params
            val parsed = parseCraftParameters(raw) ?: return params - "select.rect"
            val ellipse = (parsed["ellipse"] as? JsonPrimitive)?.booleanOrNull
            return if (ellipse != null) params + ("select.rect" to """{"ellipse":$ellipse}""")
            else params - "select.rect"
        }
        if (!hadCommitted && stagedSelKeys.isEmpty()) {
            if (s.error != null) edit { copy(error = null, notice = null, parameters = cleanedRectParams(parameters)) }
            return
        }
        stagedSelKeys.forEach { drafts.remove(it) }
        selectionDraftBase = null
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        if (!hadCommitted) {
            cancelPreviewWork()
            generation++
            edit {
                copy(
                    draftCount = draftCount(),
                    photoSelectionBounds = null,
                    parameters = cleanedRectParams(parameters),
                    previewReady = false,
                    previewBusy = false,
                    error = null,
                    notice = "Selection cleared",
                )
            }
            if (drafts.isEmpty()) restorePhotoPreview() else preview()
            return
        }
        if (hasBaseTrackedDraft()) {
            cancel()
        }
        cancelPreviewWork()
        generation++
        operation {
            val before = _state.value?.revision ?: "0"
            requireEngine().execute("select.deselect", "{}")
            edit {
                copy(
                    error = null,
                    notice = "Selection cleared",
                    photoSelectionBounds = null,
                    parameters = cleanedRectParams(parameters),
                    draftCount = draftCount(),
                    previewReady = false,
                )
            }
            refresh()
            edit { copy(committedFrameRevision = revision) }
            project?.let { item ->
                trace.record(item, before, CraftTracePhase.APPLIED, "select.deselect", JsonObject(emptyMap()), _state.value?.revision)
            }
            if (drafts.isEmpty()) {
                renderCommitted()
            } else {
                // Re-render surviving non-selection drafts (e.g. Brightness/Heal) over the full photo immediately.
                preview()
            }
            touch()
        }
    }

    private fun videoParameterDraftKey(key: CraftVideoParameterKey) =
        "hearth.video.parameter:${key.clipId}:${key.property.name}"

    private fun videoDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        if (videoParameterDrafts.isEmpty()) return videoDraftBase == null
        val base = videoDraftBase ?: return false
        val selected = state.clips.singleOrNull { it.selected } ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && selected.id == base.clip &&
            videoParameterDrafts.all { (key, value) ->
                craftVideoParameterBase(key, selected) != null && craftVideoParameterParams(key, value) != null
            } && craftVideoParameterDraftsCompatible(selected.id, draftCount(), videoParameterDrafts)
    }

    private fun transitionDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts[CRAFT_VIDEO_TRANSITION_COMMAND]
        val base = transitionDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters[CRAFT_VIDEO_TRANSITION_COMMAND]?.let {
                parseCraftParameters(it) != edit.params
            } != false) return false
        val selected = state.clips.singleOrNull { it.selected } ?: return false
        val candidate = craftVideoTransitionDraft(edit.params.toString(), selected.id) ?: return false
        val plan = craftVideoTransitionPlan(
            state.videoTransitionContext, state.revision, state.clips,
            selected.id, candidate.edge, candidate.frames,
        ) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.timelineSeekReady && state.time == base.time &&
            plan == base.plan && drafts.size == 1 &&
            tool(CRAFT_VIDEO_TRANSITION_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyTransitionDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (transitionDraftBase == null) return
        check(transitionDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The transition or its cut changed; review it again."
        }
    }

    private fun frameHoldDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts[CRAFT_FRAME_HOLD_COMMAND]
        val base = frameHoldDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters[CRAFT_FRAME_HOLD_COMMAND]?.let {
                parseCraftParameters(it) != edit.params
            } != false) return false
        val selected = state.clips.singleOrNull { it.selected } ?: return false
        val draft = craftFrameHoldDraft(selected.id, edit.params.toString()) ?: return false
        val clipEnd = if (selected.start >= 0 && selected.duration > 0 && selected.start <= Long.MAX_VALUE - selected.duration)
            selected.start + selected.duration else return false
        if (base.time !in selected.start until clipEnd || (draft is CraftFrameHoldDraft.Hold && draft.sequenceTime != base.time) ||
            frameHoldReviewTime(state, selected, draft) == null) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.timelineSeekReady && state.time == base.time &&
            selected.id == base.clip && selected.track.startsWith("V") && selected.enabled == true &&
            selected.trackLocked == false && selected.trackEnabled == true && drafts.size == 1 &&
            tool(CRAFT_FRAME_HOLD_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private fun trimDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts[CRAFT_VIDEO_TRIM_COMMAND]
        val base = trimDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters[CRAFT_VIDEO_TRIM_COMMAND]?.let {
                parseCraftParameters(it) != edit.params
            } != false) return false
        val draft = craftVideoTrimDraft(edit.params.toString(), base.context.clipId, base.context.audioPartnerId) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.revision && state.videoTrimContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.size == 1 &&
            craftVideoTrimPlan(state.videoTrimContext, state.revision, state.clips, draft) != null &&
            tool(CRAFT_VIDEO_TRIM_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private fun slipDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[CRAFT_VIDEO_SLIP_COMMAND]
        val base = slipDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (checkParameters && state.parameters[CRAFT_VIDEO_SLIP_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val draft = craftVideoSlipDraft(entry.params.toString(), base.context.trim.clipId) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.trim.revision && state.videoSlipContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.size == 1 && entry.id == CRAFT_VIDEO_SLIP_COMMAND &&
            craftVideoSlipPlan(state.videoSlipContext, state.revision, state.clips, state.time, draft) &&
            tool(CRAFT_VIDEO_SLIP_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifySlipDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (slipDraftBase == null) return
        check(slipDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected source or timeline changed; review the slip again."
        }
    }

    private fun rollDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[CRAFT_VIDEO_ROLL_COMMAND]
        val base = rollDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (checkParameters && state.parameters[CRAFT_VIDEO_ROLL_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val draft = craftVideoRollDraft(entry.params.toString(), base.context.trim.clipId, base.context.rightClip.id) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.trim.revision && state.videoRollContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.size == 1 && entry.id == CRAFT_VIDEO_ROLL_COMMAND &&
            craftVideoRollPlan(state.videoRollContext, state.revision, state.clips, state.time, draft) != null &&
            tool(CRAFT_VIDEO_ROLL_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyRollDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (rollDraftBase == null) return
        check(rollDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected source or timeline changed; review the roll again."
        }
    }

    private fun moveDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[CRAFT_VIDEO_MOVE_COMMAND]
        val base = moveDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (checkParameters && state.parameters[CRAFT_VIDEO_MOVE_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val draft = craftVideoMoveDraft(entry.params.toString(), base.context) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.trim.revision && state.videoMoveContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.size == 1 && entry.id == CRAFT_VIDEO_MOVE_COMMAND &&
            craftVideoMovePlan(state.videoMoveContext, state.revision, state.clips, state.time, draft) != null &&
            tool(CRAFT_VIDEO_MOVE_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyMoveDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (moveDraftBase == null) return
        check(moveDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or destination changed; review the move again."
        }
    }

    private fun videoDuplicateDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = videoDuplicateDraftBase
        val entry = drafts["hearth.video.duplicate"]
        if (base == null || entry == null) return base == null && entry == null
        val plan = craftVideoDuplicatePlan(state.videoMoveContext, state.revision, state.clips, state.time) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.trim.revision && state.videoMoveContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.size == 1 &&
            entry == CraftEdit(CRAFT_VIDEO_MOVE_COMMAND, craftVideoDuplicateParams(base.context, plan)) &&
            tool(CRAFT_VIDEO_MOVE_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyVideoDuplicateDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (videoDuplicateDraftBase == null) return
        check(videoDuplicateDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or destination changed; review the duplicate again."
        }
    }

    private var stripJob: Job? = null
    private var stripToken: CraftPreviewCancellation? = null

    private fun cancelTimelineStrips() {
        stripToken?.cancel()
        stripJob?.cancel()
        stripJob = null
    }

    private fun loadTimelineStrips(ids: List<String>) {
        cancelTimelineStrips()
        val initial = _state.value ?: return
        val native = engine ?: return
        val sequence = initial.activeVideoSequenceId?.toULongOrNull() ?: return
        val revision = initial.revision.toULongOrNull() ?: return
        fun current(): Boolean {
            val now = _state.value ?: return false
            return engine === native && now.projectId == initial.projectId && now.revision == initial.revision &&
                now.activeVideoSequenceId == initial.activeVideoSequenceId && now.timelineStripsAllowed()
        }
        if (ids.isEmpty() || !current()) return
        val wanted = ids.distinct().take(TIMELINE_STRIP_LIMIT)
        val missing = wanted.filter { it !in initial.timelineStrips }
        if (missing.isEmpty()) return
        stripJob = viewModelScope.launch {
            // Wait for a pause in scrolling. Release the engine gate between clips.
            delay(120)
            if (!current()) return@launch
            val token = CraftPreviewCancellation(photo = false)
            stripToken = token
            try {
                for (id in missing) {
                    if (!current()) break
                    val clip = id.toULongOrNull() ?: continue
                    val strip = try {
                        native.timelineStrip(sequence, revision, clip, token).asImageBitmap()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Optional decoration. Offline and unsupported clips keep their labels.
                        continue
                    }
                    ensureActive()
                    if (!current()) break
                    edit {
                        val next = LinkedHashMap(timelineStrips)
                        if (next.size >= TIMELINE_STRIP_LIMIT) next.keys.firstOrNull { it !in wanted }?.let(next::remove)
                        next[id] = strip
                        copy(timelineStrips = next)
                    }
                    yield()
                }
            } finally {
                if (stripToken === token) stripToken = null
                token.close()
            }
        }
    }

    private var thumbnailJob: Job? = null
    private var thumbnailToken: CraftPreviewCancellation? = null

    private fun cancelThumbnails() {
        thumbnailToken?.cancel()
        thumbnailJob?.cancel()
        thumbnailJob = null
    }

    /**
     * Small previews of single commands on the committed photo, rendered by the engine one after
     * another. Read-only: each is the engine's preview of a throwaway copy, as in the Engine bench.
     */
    private fun thumbnails(ids: List<String>) {
        val start = _state.value ?: return
        if (start.photo || ids.isEmpty()) cancelThumbnails()
        if (ids.isEmpty()) return
        val native = engine ?: return
        val revision = start.revision
        // A video preview also depends on the frame and on which clips the look goes on.
        val targets = videoLookTargets(start)
        val frame = videoLookFrame(start)
        val key = if (start.photo) revision else "$revision@$frame@${targets.joinToString(",")}"
        if (start.thumbnailsRevision != key) {
            cancelThumbnails()
            edit { copy(thumbnails = emptyMap(), thumbnailsFailed = emptySet(), thumbnailsRevision = key) }
        }
        val have = _state.value?.let { it.thumbnails.keys + it.thumbnailsFailed }.orEmpty()
        val wanted = ids.filter { it !in have }.distinct().take(256)
        if (wanted.isEmpty() || thumbnailJob?.isActive == true) return
        thumbnailJob = viewModelScope.launch {
            val token = CraftPreviewCancellation(photo = start.photo)
            thumbnailToken = token
            try {
                val counts = if (start.photo) emptyMap() else try {
                    videoEffectIndices(native.inspect())
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    emptyMap()
                }
                for (id in wanted) {
                    val now = _state.value ?: return@launch
                    if (now.thumbnailsRevision != key || engine !== native) return@launch
                    // Edits come first; the gallery waits while the editor is working.
                    while ((_state.value?.busy == true || _state.value?.previewBusy == true) && isActive) delay(120)
                    val image = try {
                        val edits = if (id.startsWith("vfx:")) {
                            val look = now.videoEffects.firstOrNull { "vfx:" + it.id == id } ?: error("Unknown effect")
                            videoLookEdits(look, targets, counts)
                        } else listOf(CraftEdit(id))
                        native.preview(edits, revision.toULong(), if (start.photo) 0 else frame, 180, token).asImageBitmap()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        null
                    }
                    ensureActive()
                    edit {
                        if (thumbnailsRevision != key) this
                        else if (image != null) copy(thumbnails = thumbnails + (id to image))
                        else copy(thumbnailsFailed = thumbnailsFailed + id)
                    }
                }
            } finally {
                if (thumbnailToken === token) thumbnailToken = null
                token.close()
            }
        }
    }

    /** The video engine's own list of effects, asked for once per project. */
    private fun loadVideoEffects() {
        val s = _state.value ?: return
        if (s.photo || s.videoEffects.isNotEmpty()) return
        val native = engine ?: return
        viewModelScope.launch {
            val raw = try {
                native.execute("effects.list", buildJsonObject { put("kind", "Video"); put("detail", true) }.toString())
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                edit { copy(notice = "The video engine did not list its effects: ${failure.message}") }
                return@launch
            }
            edit { copy(videoEffects = parseVideoLooks(raw)) }
        }
    }

    /** The selected picture clips, or every picture clip when none is selected. */
    private fun videoLookTargets(s: CraftWorkspaceState): List<Long> {
        val pictures = s.clips.filter { it.track.startsWith("V") && it.enabled != false }
        val chosen = pictures.filter { it.selected }.ifEmpty { pictures }
        return chosen.mapNotNull { it.id.toLongOrNull() }
    }

    /**
     * The frame a look is shown on: the middle of the first clip it goes on, so a fade from black
     * at the start of the video does not hide it.
     */
    private fun videoLookFrame(s: CraftWorkspaceState): Long {
        val first = videoLookTargets(s).firstOrNull()?.toString()?.let { id -> s.clips.firstOrNull { it.id == id } } ?: return s.time
        return first.start + first.duration / 2
    }

    /** Use the same native stack order for gallery edits and manual grades. */
    private fun videoEffectIndices(inspection: String): Map<Long, Int> = runCatching {
        val sequence = Json.parseToJsonElement(inspection).jsonObject["sequence"]?.jsonObject ?: return emptyMap()
        (sequence["video"]?.jsonArray.orEmpty()).flatMap { track ->
            track.jsonObject["items"]?.jsonArray.orEmpty().mapNotNull { item ->
                val o = item.jsonObject
                val id = o["clip"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val effects = o["effects"] as? JsonArray ?: return@mapNotNull null
                val ids = effects.map { effect ->
                    ((effect as? JsonObject)?.get("effect") as? JsonPrimitive)
                        ?.takeIf { it.isString && it.content.isNotBlank() }?.content ?: return@mapNotNull null
                }
                id to craftVideoEffectInsertionIndex(ids)
            }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The effect on each target clip, then its strength on each new instance, addressed by index. */
    private fun videoLookEdits(look: CraftVideoLook, targets: List<Long>, counts: Map<Long, Int>): List<CraftEdit> = buildList {
        add(CraftEdit("effects.apply", buildJsonObject {
            put("clips", buildJsonArray { targets.forEach { add(it) } }); put("effect", look.id)
        }))
        val parameter = look.parameter
        val value = look.value
        if (parameter != null && value != null) targets.forEach { clip ->
            add(CraftEdit("effects.setParam", buildJsonObject {
                put("clip", clip); put("effect", counts.getValue(clip)); put("param", parameter); put("value", value)
            }))
        }
    }

    private fun parseVideoLooks(raw: String): List<CraftVideoLook> = runCatching {
        Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
            val o = element.jsonObject
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (!craftVideoGalleryEffect(id, o["kind"]?.jsonPrimitive?.contentOrNull)) return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: id
            val folder = if (o["category"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull == "Legacy") "Legacy"
                else o["folder"]?.jsonPrimitive?.contentOrNull
                ?: o["category"]?.jsonArray?.getOrNull(1)?.jsonPrimitive?.contentOrNull ?: "Other"
            // The first numeric setting, moved to where it shows: a quarter of the way up from a
            // default at the bottom of its range, a third of the way to the top from the middle.
            val first = o["paramInfo"]?.jsonArray?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "float" }?.jsonObject
            var parameter: String? = null
            var value: Double? = null
            if (first != null) {
                val min = first["min"]?.jsonPrimitive?.doubleOrNull
                val max = first["max"]?.jsonPrimitive?.doubleOrNull
                val defaultValue = first["default"]?.let { d ->
                    (d as? JsonPrimitive)?.doubleOrNull ?: (d as? JsonObject)?.values?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.doubleOrNull }
                }
                if (min != null && max != null && max > min && defaultValue != null) {
                    val span = max - min
                    val target = when {
                        defaultValue - min < span * .05 -> min + span * .25
                        max - defaultValue < span * .05 -> max - span * .25
                        else -> defaultValue + (max - defaultValue) / 3
                    }
                    parameter = first["id"]?.jsonPrimitive?.contentOrNull
                    value = Math.round(target * 10) / 10.0
                }
            }
            CraftVideoLook(id, name, folder, parameter, value, craftVideoEffectRanges(o))
        }
            .distinctBy { it.id }
            .sortedWith(compareBy({ lookFolderOrder.indexOf(it.folder).let { i -> if (i < 0) lookFolderOrder.size else i } }, { it.name }))
    }.getOrDefault(emptyList())

    private val lookFolderOrder = listOf("Image Control", "Color Correction", "Stylize", "Blur & Sharpen", "Lights & Glows",
        "Noise & Grain", "Distort", "Transform", "Perspective", "Adjust", "Generate", "Keying",
        "Immersive Video", "Time", "Utility", "Video", "Legacy", "Obsolete")

    /** Stage one look as a draft: the preview shows it and Apply or Cancel decides. */
    private fun stageVideoLook(id: String) {
        val s = _state.value ?: return
        if (s.photo || s.busy || s.playing || draftCount() != 0) return
        val look = s.videoEffects.firstOrNull { it.id == id } ?: return
        val native = engine ?: return
        val targets = videoLookTargets(s)
        if (targets.isEmpty()) return
        viewModelScope.launch {
            // A playhead on the opening second, or off the clips the look goes on, would show a
            // frame where the look cannot be judged; move it into the clip first.
            val inside = s.clips.any { clip -> clip.id.toLongOrNull() in targets && s.time >= clip.start + 254_016_000_000L && s.time < clip.start + clip.duration }
            if (!inside) {
                val frame = videoLookFrame(s)
                seek(frame)
                withTimeoutOrNull(3_000) {
                    while (_state.value?.let { it.timelineSeekReady && it.time != s.time } != true) delay(40)
                }
            }
            val counts = try { videoEffectIndices(native.inspect()) } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) { emptyMap() }
            val current = _state.value ?: return@launch
            if (engine !== native || current.revision != s.revision || draftCount() != 0 ||
                videoLookTargets(current) != targets) return@launch
            if (targets.any { it !in counts }) {
                edit { copy(error = "Could not read the clip effects. Select the clip again.") }
                return@launch
            }
            videoLookEdits(look, targets, counts).forEachIndexed { index, edit -> drafts["hearth.video.look:$index"] = edit }
            edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
            record(CraftTracePhase.DRAFT_CHANGED, "effects.apply")
            preview()
        }
    }

    private fun stageVideoDuplicate() {
        val state = _state.value ?: return
        if (state.photo || state.busy || state.playing || !state.timelineSeekReady || draftCount() != 0 ||
            tool(CRAFT_VIDEO_MOVE_COMMAND)?.let { it.enabled && it.previewable } != true) return
        val context = state.videoMoveContext ?: return
        val plan = craftVideoDuplicatePlan(context, state.revision, state.clips, state.time) ?: return
        val item = project ?: return
        val session = nativeSessionId ?: return
        videoDuplicateDraftBase = VideoDuplicateDraftBase(item.id, session, context, state.time)
        drafts["hearth.video.duplicate"] = CraftEdit(CRAFT_VIDEO_MOVE_COMMAND, craftVideoDuplicateParams(context, plan))
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, CRAFT_VIDEO_MOVE_COMMAND)
        preview()
    }

    private fun gainDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[CRAFT_CLIP_GAIN_COMMAND]
        val base = gainDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (!CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE || (checkParameters && state.parameters[CRAFT_CLIP_GAIN_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false)) return false
        val clip = state.clips.singleOrNull { it.selected } ?: return false
        val parsed = craftClipGainDraft(clip.gainSnapshot, 1, setOf(CRAFT_CLIP_GAIN_COMMAND), entry.params.toString()) ?: return false
        val end = if (clip.start >= 0 && clip.duration > 0 && clip.start <= Long.MAX_VALUE - clip.duration) clip.start + clip.duration else return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && clip == base.clip && state.timelineSeekReady && state.time == base.time &&
            state.time in clip.start until end && clip.track.startsWith("A") && clip.gainSnapshot?.trackMuted == false &&
            drafts.size == 1 && entry.id == CRAFT_CLIP_GAIN_COMMAND && parsed.stagedDb != null && parsed.stagedDb != parsed.committedDb &&
            tool(CRAFT_CLIP_GAIN_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyGainDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (gainDraftBase == null) return
        check(gainDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The audio clip or timeline changed; review the gain again."
        }
    }

    internal fun chatSoundGeneration(): Long = generation

    internal fun chatSoundReceipt(): CraftTimelineAssistantReceipt? {
        val ui = _assistant.value
        if (!CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE || !_assistantVisible.value ||
            ui.operation != CraftAssistantOperation.IDLE || !ui.contextCurrent ||
            ui.previewCandidateId != CraftAgentToolbox.PLAN_ID || ui.selectedId != ui.previewCandidateId) return null
        return timelineReceipt?.takeIf { receipt ->
            receipt.plan === timelinePlan && receipt.plan.sessionId == nativeSessionId &&
                receipt.plan.projectId == project?.id && receipt.review.steps == ui.steps &&
                receipt.review == pendingAssistantReview && receipt.commands.any {
                    it.commandId == CRAFT_CLIP_GAIN_COMMAND || it.commandId == CRAFT_AUDIO_FADE_COMMAND
                }
        }
    }

    /** The review's composition owns this job. Backgrounding and focus loss cancel it too. */
    internal suspend fun listenToChatMix(receipt: CraftTimelineAssistantReceipt, request: CraftChatAudition) {
        val native = requireEngine()
        val state = checkNotNull(_state.value)
        val owner = checkNotNull(currentCoroutineContext()[Job])
        fun current() = engine === native && chatSoundReceipt() === receipt &&
            generation == request.generation && _state.value === state
        check(current() && gainAuditionJob == null && gainAuditionFocus == null)
        gainAuditionJob = owner
        try {
            native.transaction {
                requireCurrentTimeline(receipt.plan)
                val inspected = state.withSnapshot(native.inspect())
                check(chatAudition(inspected, receipt.commands, receipt.plan.sessionId, generation) == request)
            }
            currentCoroutineContext().ensureActive()
            check(current())
            val focus = checkNotNull(CraftVideoAudioFocus.acquire(getApplication<Application>()) { owner.cancel() })
            gainAuditionFocus = focus
            playCraftGainDraft(native, request.json, request.revision, request.start, request.end, request.rate) {
                withContext(Dispatchers.Main.immediate) { gainAuditionFocus === focus && current() }
            }
        } finally {
            if (gainAuditionJob === owner) {
                releaseGainAuditionFocus()
                gainAuditionJob = null
            }
        }
    }

    private fun currentGainAuditionPlan(state: CraftWorkspaceState): CraftGainAuditionPlan? {
        val session = nativeSessionId ?: return null
        if (!gainDraftIsCurrent(state)) return null
        val clip = state.clips.singleOrNull { it.selected } ?: return null
        return craftGainAuditionPlan(CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE, state, clip, clip.gainSnapshot, session, generation)
    }

    private fun audioTrackDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = audioTrackDraftBase
        val entry = drafts[CRAFT_AUDIO_TRACK_COMMAND]
        if (base == null || entry == null) return base == null && entry == null
        if (checkParameters && state.parameters[CRAFT_AUDIO_TRACK_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE && !state.photo &&
            project?.id == base.project && nativeSessionId == base.session &&
            state.time == base.time && state.timelineSeekReady &&
            drafts.size == 1 && entry.id == CRAFT_AUDIO_TRACK_COMMAND &&
            craftAudioTrackDraft(state, entry.params) == base.context &&
            tool(CRAFT_AUDIO_TRACK_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyAudioTrackDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (audioTrackDraftBase == null) return
        check(audioTrackDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The audio track or selected clip changed. Review the track again."
        }
    }

    private fun currentAudioTrackAuditionPlan(state: CraftWorkspaceState): CraftAudioTrackAuditionPlan<*>? {
        val session = nativeSessionId ?: return null
        if (!audioTrackDraftIsCurrent(state)) return null
        return craftAudioTrackAuditionPlan(CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE,
            state, session, generation)
    }

    private fun audioFadeDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = audioFadeDraftBase
        val entry = drafts[CRAFT_AUDIO_FADE_COMMAND]
        if (base == null || entry == null) return base == null && entry == null
        if (checkParameters && state.parameters[CRAFT_AUDIO_FADE_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE && !state.photo &&
            project?.id == base.project && nativeSessionId == base.session &&
            state.audioFadeContext == base.context && state.time == base.time && state.timelineSeekReady &&
            drafts.size == 1 && entry.id == CRAFT_AUDIO_FADE_COMMAND &&
            craftAudioFadeValid(base.context, state.revision, state.clips, state.time, entry.params.toString()) &&
            tool(CRAFT_AUDIO_FADE_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyAudioFadeDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (audioFadeDraftBase == null) return
        check(audioFadeDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The audio track or selected clip changed; review fade again."
        }
    }

    private fun currentAudioFadeAuditionPlan(state: CraftWorkspaceState): CraftAudioFadeAuditionPlan? {
        val session = nativeSessionId ?: return null
        if (!audioFadeDraftIsCurrent(state)) return null
        return craftAudioFadeAuditionPlan(CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE,
            state, state.audioFadeContext, session, generation)
    }

    private fun startGainAudition() {
        if (audioFadeDraftBase != null) {
            startAudioFadeAudition()
            return
        }
        if (audioTrackDraftBase != null) {
            startAudioTrackAudition()
            return
        }
        if (gainAuditionJob != null || !CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE) return
        val state = _state.value ?: return
        val native = engine ?: return
        val plan = currentGainAuditionPlan(state) ?: return
        gainAuditionReceipt = null
        var focusOwner: CraftVideoAudioFocus? = null
        val focus = try {
            CraftVideoAudioFocus.acquire(getApplication<Application>()) {
                if (focusOwner != null && gainAuditionFocus === focusOwner) {
                    stopGainAudition()
                    edit {
                        copy(notice = when (language) {
                            AppLanguage.EN -> "Audio audition stopped because audio focus changed."
                            AppLanguage.AR -> "توقفت معاينة الصوت بسبب تغيير تركيز الصوت."
                            AppLanguage.ZH -> "音频焦点已变化，试听已停止。"
                        })
                    }
                }
            }
        } catch (_: RuntimeException) {
            null
        }
        if (focus == null) {
            edit {
                copy(gainAuditionReviewed = false, error = when (language) {
                    AppLanguage.EN -> "Audio is unavailable. Try listening again."
                    AppLanguage.AR -> "الصوت غير متاح. حاول الاستماع مرة أخرى."
                    AppLanguage.ZH -> "音频不可用。请重试试听。"
                })
            }
            return
        }
        focusOwner = focus
        gainAuditionFocus = focus
        edit { copy(gainAuditionActive = true, gainAuditionReviewed = false, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val own = currentCoroutineContext()[Job]
            try {
                native.transaction { verifyGainDraft(native, state) }
                playCraftGainDraft(native, plan.draftJson, plan.revision.toULong(), plan.startTick, plan.endTick, plan.sampleRate) {
                    withContext(Dispatchers.Main.immediate) {
                        val now = _state.value
                        engine === native && now != null && currentGainAuditionPlan(now) == plan
                    }
                }
                native.transaction { verifyGainDraft(native, state) }
                currentCoroutineContext().ensureActive()
                val now = _state.value
                if (gainAuditionFocus === focus && engine === native && now != null && currentGainAuditionPlan(now) == plan) {
                    gainAuditionReceipt = plan
                    edit { copy(gainAuditionReviewed = true, notice = "Audio draft audition complete") }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (gainAuditionJob === own) edit { copy(error = failure.message ?: "Audio audition failed") }
            } finally {
                if (gainAuditionFocus === focus) releaseGainAuditionFocus()
                if (gainAuditionJob === own) {
                    gainAuditionJob = null
                    edit { copy(gainAuditionActive = false) }
                }
            }
        }
        gainAuditionJob = job
        job.start()
    }

    private fun startAudioTrackAudition() {
        if (gainAuditionJob != null || !CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE) return
        val state = _state.value ?: return
        val native = engine ?: return
        val plan = currentAudioTrackAuditionPlan(state) ?: return
        gainAuditionReceipt = null
        audioTrackAuditionReceipt = null
        audioFadeAuditionReceipt = null
        var focusOwner: CraftVideoAudioFocus? = null
        val focus = try {
            CraftVideoAudioFocus.acquire(getApplication<Application>()) {
                if (focusOwner != null && gainAuditionFocus === focusOwner) {
                    stopGainAudition()
                    edit { copy(notice = when (language) {
                        AppLanguage.EN -> "Audio audition stopped because audio focus changed."
                        AppLanguage.AR -> "توقفت معاينة الصوت بسبب تغيير تركيز الصوت."
                        AppLanguage.ZH -> "音频焦点已变化，试听已停止。"
                    }) }
                }
            }
        } catch (_: RuntimeException) { null }
        if (focus == null) {
            edit { copy(gainAuditionReviewed = false, error = when (language) {
                AppLanguage.EN -> "Audio is unavailable. Try listening again."
                AppLanguage.AR -> "الصوت غير متاح. حاول الاستماع مرة أخرى."
                AppLanguage.ZH -> "音频不可用。请重试试听。"
            }) }
            return
        }
        focusOwner = focus
        gainAuditionFocus = focus
        edit { copy(gainAuditionActive = true, gainAuditionReviewed = false, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val own = currentCoroutineContext()[Job]
            try {
                native.transaction { verifyAudioTrackDraft(native, state) }
                playCraftGainDraft(native, plan.draftJson, plan.revision.toULong(), plan.startTick, plan.endTick, plan.sampleRate) {
                    withContext(Dispatchers.Main.immediate) {
                        val now = _state.value
                        engine === native && now != null && currentAudioTrackAuditionPlan(now) == plan
                    }
                }
                native.transaction { verifyAudioTrackDraft(native, state) }
                currentCoroutineContext().ensureActive()
                val now = _state.value
                if (gainAuditionFocus === focus && engine === native && now != null && currentAudioTrackAuditionPlan(now) == plan) {
                    audioTrackAuditionReceipt = plan
                    edit { copy(gainAuditionReviewed = true, notice = "Audio track draft audition complete") }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (gainAuditionJob === own) edit { copy(error = failure.message ?: "Audio audition failed") }
            } finally {
                if (gainAuditionFocus === focus) releaseGainAuditionFocus()
                if (gainAuditionJob === own) {
                    gainAuditionJob = null
                    edit { copy(gainAuditionActive = false) }
                }
            }
        }
        gainAuditionJob = job
        job.start()
    }

    private fun startAudioFadeAudition() {
        if (gainAuditionJob != null || !CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE) return
        val state = _state.value ?: return
        val native = engine ?: return
        val plan = currentAudioFadeAuditionPlan(state) ?: return
        gainAuditionReceipt = null
        audioFadeAuditionReceipt = null
        var focusOwner: CraftVideoAudioFocus? = null
        val focus = try {
            CraftVideoAudioFocus.acquire(getApplication<Application>()) {
                if (focusOwner != null && gainAuditionFocus === focusOwner) {
                    stopGainAudition()
                    edit { copy(notice = when (language) {
                        AppLanguage.EN -> "Audio audition stopped because audio focus changed."
                        AppLanguage.AR -> "توقفت معاينة الصوت بسبب تغيير تركيز الصوت."
                        AppLanguage.ZH -> "音频焦点已变化，试听已停止。"
                    }) }
                }
            }
        } catch (_: RuntimeException) { null }
        if (focus == null) {
            edit { copy(gainAuditionReviewed = false, error = when (language) {
                AppLanguage.EN -> "Audio is unavailable. Try listening again."
                AppLanguage.AR -> "الصوت غير متاح. حاول الاستماع مرة أخرى."
                AppLanguage.ZH -> "音频不可用。请重试试听。"
            }) }
            return
        }
        focusOwner = focus
        gainAuditionFocus = focus
        edit { copy(gainAuditionActive = true, gainAuditionReviewed = false, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val own = currentCoroutineContext()[Job]
            try {
                native.transaction { verifyAudioFadeDraft(native, state) }
                playCraftGainDraft(native, plan.draftJson, plan.revision.toULong(), plan.startTick, plan.endTick, plan.sampleRate) {
                    withContext(Dispatchers.Main.immediate) {
                        val now = _state.value
                        engine === native && now != null && currentAudioFadeAuditionPlan(now) == plan
                    }
                }
                native.transaction { verifyAudioFadeDraft(native, state) }
                currentCoroutineContext().ensureActive()
                val now = _state.value
                if (gainAuditionFocus === focus && engine === native && now != null && currentAudioFadeAuditionPlan(now) == plan) {
                    audioFadeAuditionReceipt = plan
                    edit { copy(gainAuditionReviewed = true, notice = "Audio fade draft audition complete") }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (gainAuditionJob === own) edit { copy(error = failure.message ?: "Audio audition failed") }
            } finally {
                if (gainAuditionFocus === focus) releaseGainAuditionFocus()
                if (gainAuditionJob === own) {
                    gainAuditionJob = null
                    edit { copy(gainAuditionActive = false) }
                }
            }
        }
        gainAuditionJob = job
        job.start()
    }

    private fun releaseGainAuditionFocus() {
        val focus = gainAuditionFocus
        gainAuditionFocus = null
        focus?.close()
    }

    /** Stop only draft audio; exports and the committed project are unaffected. */
    private fun stopGainAudition() {
        gainAuditionReceipt = null
        audioTrackAuditionReceipt = null
        audioFadeAuditionReceipt = null
        gainAuditionJob?.cancel()
        releaseGainAuditionFocus()
        edit { copy(gainAuditionReviewed = false) }
    }

    private fun photoDecontaminateDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[PHOTO_COLOR_DECONTAMINATE]
        val base = photoDecontaminateDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (checkParameters && state.parameters[PHOTO_COLOR_DECONTAMINATE]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target &&
            state.photoInspectionDigest == base.digest && state.photoSelectionContext?.hasSelection == false &&
            state.canvasGeometryStable && drafts.size == 1 && entry.id == PHOTO_COLOR_DECONTAMINATE &&
            photoColorDecontaminateIsValid(entry.params) && !photoColorDecontaminateIsNeutral(entry.params) &&
            tool(PHOTO_COLOR_DECONTAMINATE)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoDecontaminateDraft(native: CraftEngine) {
        val base = photoDecontaminateDraftBase ?: return
        val raw = native.inspect()
        val snapshot = Json.parseToJsonElement(raw).jsonObject
        check(craftInspectionDigest(raw) == base.digest &&
            snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision &&
            photoCraftLayerBlendTarget(snapshot) == base.target &&
            photoCraftSelectionContext(snapshot)?.hasSelection == false) {
            "The selected layer or selection changed; review the fringe correction again."
        }
    }

    private fun photoLayerDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["layer.setProps"]
        val base = photoLayerDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["layer.setProps"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target &&
            drafts.keys.all { it == "layer.setProps" || it.startsWith("fx:") } &&
            photoLayerBlendPropsAreValid(base.target, edit.params) &&
            tool("layer.setProps")?.let { it.enabled && it.previewable } == true
    }

    /** Called inside the native transaction immediately before preview or Apply. */
    private suspend fun verifyPhotoLayerDraft(native: CraftEngine) {
        val base = photoLayerDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision &&
            photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The selected layer changed; review the layer properties again."
        }
    }

    private fun photoRenameDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["layer.renameLayer"]
        val base = photoRenameDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["layer.renameLayer"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target && drafts.size == 1 &&
            photoLayerRenameIsValid(base.target, edit.params) && !photoLayerRenameIsNeutral(base.target, edit.params) &&
            tool("layer.renameLayer")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoRenameDraft(native: CraftEngine) {
        val base = photoRenameDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision && photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The selected layer changed; review its name again."
        }
    }

    private fun photoDuplicateDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["layer.duplicate"]
        val base = photoDuplicateDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["layer.duplicate"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target && drafts.size == 1 &&
            photoLayerDuplicateIsValid(base.target, edit.params) &&
            tool("layer.duplicate")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoDuplicateDraft(native: CraftEngine) {
        val base = photoDuplicateDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision && photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The selected layer changed; review the duplicate again."
        }
    }

    private fun photoDeleteDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["layer.delete"]
        val base = photoDeleteDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["layer.delete"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target && state.layers.size > 1 && drafts.size == 1 &&
            photoLayerDeleteIsValid(base.target, edit.params) &&
            tool("layer.delete")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoDeleteDraft(native: CraftEngine) {
        val base = photoDeleteDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision && photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The selected layer changed; review the removal again."
        }
    }

    private fun photoTranslateDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["layer.translate"]
        val base = photoTranslateDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["layer.translate"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerTranslateContext == base.context &&
            state.photoLayerBlendTarget == base.context.target && drafts.size == 1 &&
            photoLayerTranslation(base.context, edit.params) != null && !photoLayerTranslateIsNeutral(base.context, edit.params) &&
            tool("layer.translate")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoTranslateDraft(native: CraftEngine) {
        val base = photoTranslateDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision &&
            photoCraftLayerTranslateContext(snapshot) == base.context) {
            "The layer or its links changed; review the move again."
        }
    }

    private fun photoMaskDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = photoMaskDraftBase
        if (base == null) return drafts.keys.none { it in photoMaskCommands }
        val entry = drafts[base.command] ?: return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerMaskContext == base.context &&
            state.photoLayerBlendTarget == base.context.target && drafts.size == 1 &&
            state.parameters[base.command]?.let { parseCraftParameters(it) == entry.params } == true &&
            photoLayerMaskParametersValid(base.context, entry.params) &&
            tool(base.command)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoMaskDraft(native: CraftEngine) {
        val base = photoMaskDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision &&
            photoCraftLayerMaskContext(snapshot) == base.context) {
            "The selected layer or its mask changed; review the mask again."
        }
    }

    private fun photoMaskPropertiesDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val entry = drafts[PHOTO_MASK_EDIT]
        val base = photoMaskPropertiesDraftBase
        if (entry == null || base == null) return entry == null && base == null
        if (checkParameters && state.parameters[PHOTO_MASK_EDIT]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoMaskPropertiesContext == base.context &&
            state.photoLayerBlendTarget == base.context.target && drafts.size == 1 &&
            photoMaskPropertiesValues(base.context, entry.params) != null && !photoMaskPropertiesAreUnchanged(base.context, entry.params) &&
            tool(PHOTO_MASK_EDIT)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoMaskPropertiesDraft(native: CraftEngine) {
        val base = photoMaskPropertiesDraftBase ?: return
        val snapshot = Json.parseToJsonElement(native.inspect()).jsonObject
        check(snapshot["revision"]?.jsonPrimitive?.contentOrNull == base.revision &&
            photoCraftMaskPropertiesContext(snapshot) == base.context) {
            "The selected layer or mask settings changed; review the mask again."
        }
    }

    private fun gradientDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["paint.gradient"]
        val base = gradientDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["paint.gradient"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target &&
            state.photoInspectionDigest == base.digest && drafts.size == 1 &&
            photoGradientIsSimple(edit.params, state.width, state.height) &&
            tool("paint.gradient")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyGradientDraft(native: CraftEngine) {
        val base = gradientDraftBase ?: return
        val raw = native.inspect()
        val snapshot = Json.parseToJsonElement(raw).jsonObject
        check(craftInspectionDigest(raw) == base.digest &&
            photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The layer or selection changed; review the gradient again."
        }
    }

    private fun photoFillDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts["edit.fill"]
        val base = photoFillDraftBase
        if (edit == null || base == null) return edit == null && base == null
        if (checkParameters && state.parameters["edit.fill"]?.let { parseCraftParameters(it) != edit.params } != false) return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoLayerBlendTarget == base.target &&
            state.photoInspectionDigest == base.digest && drafts.size == 1 &&
            photoFillIsValid(base.target, edit.params) && !photoFillIsNeutral(base.target, edit.params) &&
            tool("edit.fill")?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyPhotoFillDraft(native: CraftEngine) {
        val base = photoFillDraftBase ?: return
        val raw = native.inspect()
        val snapshot = Json.parseToJsonElement(raw).jsonObject
        check(craftInspectionDigest(raw) == base.digest && photoCraftLayerBlendTarget(snapshot) == base.target) {
            "The layer or selection changed; review the fill again."
        }
    }

    private fun selectionDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = selectionDraftBase ?: return drafts.keys.none { it in setOf("select.all", "select.deselect") }
        val entry = drafts[base.command] ?: return false
        return state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.photoInspectionDigest == base.digest &&
            state.photoSelectionContext == base.context && state.canvasGeometryStable && drafts.size == 1 &&
            entry.id == base.command && entry.params.isEmpty() &&
            (base.command != "select.deselect" || base.context.hasSelection) &&
            tool(base.command)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifySelectionDraft(native: CraftEngine) {
        val base = selectionDraftBase ?: return
        val raw = native.inspect()
        val snapshot = Json.parseToJsonElement(raw).jsonObject
        check(craftInspectionDigest(raw) == base.digest && photoCraftSelectionContext(snapshot) == base.context) {
            "The selection or channel changed; review it again."
        }
    }

    private fun flipDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val edit = drafts[CRAFT_VIDEO_FLIP_COMMAND]
        val base = flipDraftBase
        if (base == null) return true // Another effects.apply form can belong to a different workflow.
        if (edit == null) return false
        if (checkParameters && state.parameters[CRAFT_VIDEO_FLIP_COMMAND]?.let { parseCraftParameters(it) != edit.params } != false) return false
        val clip = state.clips.singleOrNull { it.selected } ?: return false
        val axis = craftVideoFlipDraft(base.clip, edit.params.toString()) ?: return false
        val inside = clip.start >= 0 && clip.duration > 0 && clip.start <= Long.MAX_VALUE - clip.duration &&
            state.time in clip.start until (clip.start + clip.duration)
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.revision && state.timelineSeekReady && state.time == base.time &&
            clip.id == base.clip && clip.track.startsWith("V") && clip.enabled == true &&
            clip.trackLocked == false && clip.trackEnabled == true && clip.flipSnapshot == base.effects &&
            !base.effects.contains(axis) && inside && drafts.size == 1 &&
            tool(CRAFT_VIDEO_FLIP_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyVideoFlipDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (flipDraftBase == null) return
        val observed = state.withSnapshot(native.inspect())
        check(flipDraftIsCurrent(observed)) { "The selected clip or its effects changed; review the flip again." }
    }

    private fun effectRemovalDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = effectRemovalDraftBase ?: return drafts.none { (id, entry) ->
            id in craftVideoEffectStackCommands || (id == CRAFT_VIDEO_STACK_PARAMETER &&
                (entry.params["effect"] as? JsonPrimitive)?.isString == false)
        }
        val entry = drafts[base.command] ?: return false
        if (base.command !in craftVideoEffectStackCommands && base.command != CRAFT_VIDEO_STACK_PARAMETER) return false
        if (checkParameters && state.parameters[base.command]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val index = craftVideoStackCommandIndex(base.command, base.context, entry.params, state.videoEffects) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.videoEffectStackContext == base.context && state.time == base.time && state.timelineSeekReady &&
            drafts.size == 1 && craftVideoEffectRemoveValid(base.context, state.revision, state.clips, state.time, index) &&
            (base.command != CRAFT_VIDEO_RESET_EFFECT || craftVideoEffectResetValid(base.context, state.revision, state.clips, state.time, index)) &&
            tool(base.command)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyEffectRemovalDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (effectRemovalDraftBase == null) return
        check(effectRemovalDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or effect stack changed. Review the edit again."
        }
    }

    private fun clearDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = clearDraftBase ?: return state.photo || drafts[CRAFT_VIDEO_CLEAR_COMMAND] == null
        val entry = drafts[CRAFT_VIDEO_CLEAR_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_VIDEO_CLEAR_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.videoMoveContext == base.context && state.time == base.time && state.timelineSeekReady &&
            drafts.size == 1 && craftVideoClearParamsValid(base.context.trim.clipId, entry.params.toString()) &&
            craftVideoClearValid(base.context, state.revision, state.clips, state.time) &&
            tool(CRAFT_VIDEO_CLEAR_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyClearDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (clearDraftBase == null) return
        check(clearDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or timeline changed; review removal again."
        }
    }

    private fun speedDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = speedDraftBase ?: return state.photo || drafts[CRAFT_CLIP_SPEED_COMMAND] == null
        val entry = drafts[CRAFT_CLIP_SPEED_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_CLIP_SPEED_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val review = craftVideoSpeedReview(state.videoSpeedImpact, state.revision, state.clips, state.time, entry.params.toString()) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.videoSpeedImpact == base.context && state.clips.singleOrNull { it.selected } == base.clip &&
            state.time == base.time && state.timelineSeekReady && drafts.size == 1 &&
            (review.draft.speedPercent != base.clip.speed?.times(100)?.toFloat() || review.draft.reverse != base.clip.reverse) &&
            tool(CRAFT_CLIP_SPEED_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifySpeedDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (speedDraftBase == null) return
        check(speedDraftIsCurrent(state.withSnapshot(native.inspect()))) { "The clip or neighboring timing changed; review speed again." }
    }

    private fun transitionRemovalDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = transitionRemovalDraftBase ?: return state.photo || drafts.keys.none { it in setOf(CRAFT_REMOVE_VIDEO_TRANSITION, CRAFT_EDIT_VIDEO_TRANSITION) }
        val entry = drafts[base.command] ?: return false
        if (checkParameters && state.parameters[base.command]?.let { parseCraftParameters(it) != entry.params } != false) return false
        val raw = entry.params.toString()
        val valid = when (base.command) {
            CRAFT_REMOVE_VIDEO_TRANSITION -> craftTransitionRemoveId(raw)?.let { craftTransitionRemoveValid(base.context, state.revision, state.clips, state.time, it) } == true
            CRAFT_EDIT_VIDEO_TRANSITION ->
                craftTransitionDurationDraft(raw)?.let { craftTransitionDurationPlan(base.context, state.revision, state.clips, state.time, it.first, it.second) } != null ||
                    craftTransitionReverseDraft(raw)?.let { craftTransitionReverseValid(base.context, state.revision, state.clips, state.time, it.first, it.second) } == true ||
                    craftTransitionDirectionDraft(raw)?.let { craftTransitionDirectionValid(base.context, state.revision, state.clips, state.time, it.first, it.second) } == true ||
                    craftTransitionWipeDraft(raw)?.let { craftTransitionWipeValid(base.context, state.revision, state.clips, state.time, it) } == true
            else -> false
        }
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.transitionRemovalContext == base.context && state.time == base.time && state.timelineSeekReady &&
            drafts.size == 1 && valid && tool(base.command)?.let { it.enabled && it.previewable } == true
    }

    private fun clipToggleDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = clipToggleDraftBase ?: return state.photo || CRAFT_CLIP_ENABLED_COMMAND !in drafts
        val entry = drafts[CRAFT_CLIP_ENABLED_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_CLIP_ENABLED_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.clipToggleContext == base.context && state.time == base.time && state.timelineSeekReady && drafts.size == 1 &&
            craftClipToggleValid(base.context, state.revision, state.clips, state.time, entry.params.toString()) &&
            tool(CRAFT_CLIP_ENABLED_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyClipToggleDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (clipToggleDraftBase == null) return
        check(clipToggleDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip changed; review its visibility again."
        }
    }

    private fun clipUnlinkDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = clipUnlinkDraftBase ?: return state.photo || CRAFT_CLIP_UNLINK_COMMAND !in drafts
        val entry = drafts[CRAFT_CLIP_UNLINK_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_CLIP_UNLINK_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.clipUnlinkContext == base.context && state.time == base.time && state.timelineSeekReady && drafts.size == 1 &&
            craftClipUnlinkValid(base.context, state.revision, state.clips, entry.params.toString()) &&
            tool(CRAFT_CLIP_UNLINK_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyClipUnlinkDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (clipUnlinkDraftBase == null) return
        check(clipUnlinkDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or its linked partners changed; review unlink again."
        }
    }

    private fun clipFitDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = clipFitDraftBase ?: return state.photo || CRAFT_CLIP_FIT_COMMAND !in drafts
        val entry = drafts[CRAFT_CLIP_FIT_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_CLIP_FIT_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.clipFitContext == base.context && state.time == base.time && state.timelineSeekReady && drafts.size == 1 &&
            craftClipFitValid(base.context, state.revision, state.clips, state.time, entry.params.toString()) &&
            tool(CRAFT_CLIP_FIT_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyClipFitDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (clipFitDraftBase == null) return
        check(clipFitDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip changed; review fit to frame again."
        }
    }

    private fun clipRenameDraftIsCurrent(state: CraftWorkspaceState, checkParameters: Boolean = true): Boolean {
        val base = clipRenameDraftBase ?: return state.photo || CRAFT_CLIP_RENAME_COMMAND !in drafts
        val entry = drafts[CRAFT_CLIP_RENAME_COMMAND] ?: return false
        if (checkParameters && state.parameters[CRAFT_CLIP_RENAME_COMMAND]?.let { parseCraftParameters(it) != entry.params } != false) return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.clipRenameContext == base.context && state.time == base.time && state.timelineSeekReady && drafts.size == 1 &&
            craftClipRenameValid(base.context, state.revision, state.clips, entry.params.toString()) &&
            tool(CRAFT_CLIP_RENAME_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyClipRenameDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (clipRenameDraftBase == null) return
        check(clipRenameDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip changed; review its name again."
        }
    }

    private suspend fun verifyTransitionRemovalDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (transitionRemovalDraftBase == null) return
        check(transitionRemovalDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or transition changed; review the change again."
        }
    }

    private fun videoCropDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = videoCropDraftBase
        val draft = videoCropDraft
        if (base == null || draft == null) return base == null && draft == null && drafts.keys.none { it.startsWith("hearth.video.crop:") }
        val plan = craftVideoCropPlan(state.videoCropContext, state.revision, state.clips, state.time, draft) ?: return false
        val expected = plan.mapIndexed { index, edit -> "hearth.video.crop:$index" to CraftEdit(edit.command, edit.parameters) }
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.revision && state.videoCropContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.entries.map { it.key to it.value } == expected &&
            listOf("effects.apply", "effects.setParam").all { id -> tool(id)?.let { it.enabled && it.previewable } == true }
    }

    private suspend fun verifyVideoCropDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (videoCropDraftBase == null) return
        check(videoCropDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or its effects changed; review the crop again."
        }
    }

    private fun videoGradeDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = videoGradeDraftBase
        val draft = videoGradeDraft
        if (base == null || draft == null) return base == null && draft == null && drafts.keys.none { it.startsWith("hearth.video.grade:") }
        val plan = craftVideoGradePlan(state.videoGradeContext, state.revision, state.clips, state.time, draft) ?: return false
        val expected = plan.mapIndexed { index, edit -> "hearth.video.grade:$index" to CraftEdit(edit.command, edit.parameters) }
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.revision && state.videoGradeContext == base.context &&
            state.timelineSeekReady && state.time == base.time && drafts.entries.map { it.key to it.value } == expected &&
            listOf("effects.apply", "effects.setParam").all { id -> tool(id)?.let { it.enabled && it.previewable } == true }
    }

    private suspend fun verifyVideoGradeDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (videoGradeDraftBase == null) return
        check(videoGradeDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The selected clip or its effects changed; review the color adjustment again."
        }
    }

    private fun videoTitleDraftIsCurrent(state: CraftWorkspaceState): Boolean {
        val base = videoTitleDraftBase
        val draft = videoTitleDraft
        val edit = drafts["hearth.video.title"]
        if (base == null || draft == null || edit == null) return base == null && draft == null && edit == null
        val plan = craftVideoTitlePlan(state.videoTitleContext, state.revision, draft) ?: return false
        return !state.photo && project?.id == base.project && nativeSessionId == base.session &&
            state.revision == base.context.revision && state.videoTitleContext == base.context &&
            state.timelineSeekReady && state.time == base.context.time && drafts.size == 1 &&
            edit == CraftEdit(plan.command, plan.parameters) &&
            tool(CRAFT_VIDEO_TITLE_COMMAND)?.let { it.enabled && it.previewable } == true
    }

    private suspend fun verifyVideoTitleDraft(native: CraftEngine, state: CraftWorkspaceState) {
        if (videoTitleDraftBase == null) return
        check(videoTitleDraftIsCurrent(state.withSnapshot(native.inspect()))) {
            "The timeline or title placement changed; review the title again."
        }
    }

    private fun setVideoTitle(draft: CraftVideoTitleDraft?) {
        val state = _state.value ?: return
        if (state.photo || state.busy || state.playing || !state.timelineSeekReady) return
        if (draft == null) {
            if (videoTitleDraft == null) return
            drafts.remove("hearth.video.title")
            videoTitleDraft = null
            videoTitleDraftBase = null
            cancelPreviewWork()
            generation++
            edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
            if (drafts.isEmpty()) operation { renderCommitted() } else preview()
            return
        }
        val context = state.videoTitleContext?.takeIf {
            it.time == state.time && it.sequenceId == state.activeVideoSequenceId
        } ?: return
        val item = project ?: return
        val session = nativeSessionId ?: return
        val plan = craftVideoTitlePlan(context, state.revision, draft) ?: return
        if (tool(CRAFT_VIDEO_TITLE_COMMAND)?.let { it.enabled && it.previewable } != true ||
            drafts.keys.any { it != "hearth.video.title" } ||
            (videoTitleDraftBase != null && !videoTitleDraftIsCurrent(state))) return
        if (videoTitleDraftBase == null) videoTitleDraftBase = TitleDraftBase(item.id, session, context)
        drafts["hearth.video.title"] = CraftEdit(plan.command, plan.parameters)
        videoTitleDraft = draft
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, CRAFT_VIDEO_TITLE_COMMAND)
        preview()
    }

    private fun setVideoCrop(draft: CraftVideoCropDraft?) {
        val state = _state.value ?: return
        if (state.photo || state.busy || state.playing || !state.timelineSeekReady) return
        if (draft == null) {
            if (videoCropDraft == null) return
            drafts.keys.filter { it.startsWith("hearth.video.crop:") }.toList().forEach(drafts::remove)
            videoCropDraft = null
            videoCropDraftBase = null
            cancelPreviewWork()
            generation++
            edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
            if (drafts.isEmpty()) operation { renderCommitted() } else preview()
            return
        }
        val context = state.videoCropContext ?: return
        val item = project ?: return
        val session = nativeSessionId ?: return
        val plan = craftVideoCropPlan(context, state.revision, state.clips, state.time, draft) ?: return
        if (listOf("effects.apply", "effects.setParam").any { id -> tool(id)?.let { it.enabled && it.previewable } != true } ||
            drafts.keys.any { !it.startsWith("hearth.video.crop:") } ||
            (videoCropDraftBase != null && !videoCropDraftIsCurrent(state))) return
        if (videoCropDraftBase == null) videoCropDraftBase = CropDraftBase(item.id, session, context, state.time)
        drafts.keys.filter { it.startsWith("hearth.video.crop:") }.toList().forEach(drafts::remove)
        plan.forEachIndexed { index, edit -> drafts["hearth.video.crop:$index"] = CraftEdit(edit.command, edit.parameters) }
        videoCropDraft = draft
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, "effects.apply")
        preview()
    }

    private fun setVideoGrade(draft: CraftVideoGradeDraft?) {
        val state = _state.value ?: return
        if (state.photo || state.busy || state.playing || !state.timelineSeekReady) return
        if (draft == null) {
            if (videoGradeDraft == null) return
            drafts.keys.filter { it.startsWith("hearth.video.grade:") }.toList().forEach(drafts::remove)
            videoGradeDraft = null
            videoGradeDraftBase = null
            cancelPreviewWork()
            generation++
            edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
            if (drafts.isEmpty()) operation { renderCommitted() } else preview()
            return
        }
        val context = state.videoGradeContext ?: return
        val item = project ?: return
        val session = nativeSessionId ?: return
        val plan = craftVideoGradePlan(context, state.revision, state.clips, state.time, draft) ?: return
        if (listOf("effects.apply", "effects.setParam").any { id -> tool(id)?.let { it.enabled && it.previewable } != true } ||
            drafts.keys.any { !it.startsWith("hearth.video.grade:") } ||
            (videoGradeDraftBase == null && (videoGradeDraft != null || drafts.isNotEmpty())) ||
            (videoGradeDraftBase != null && !videoGradeDraftIsCurrent(state))) return
        if (videoGradeDraftBase == null) videoGradeDraftBase = GradeDraftBase(item.id, session, context, state.time)
        drafts.keys.filter { it.startsWith("hearth.video.grade:") }.toList().forEach(drafts::remove)
        plan.forEachIndexed { index, edit -> drafts["hearth.video.grade:$index"] = CraftEdit(edit.command, edit.parameters) }
        videoGradeDraft = draft
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, "effects.apply")
        preview()
    }

    private fun frameHoldReviewTime(state: CraftWorkspaceState, clip: CraftClip, draft: CraftFrameHoldDraft): Long? =
        craftFrameHoldReviewTime(clip.start, clip.duration, state.time, state.videoTransitionContext?.ticksPerFrame, draft)

    private fun setVideoParameter(key: CraftVideoParameterKey, value: CraftVideoParameterValue) {
        if (frameHoldDraftBase != null || trimDraftBase != null || slipDraftBase != null || rollDraftBase != null || moveDraftBase != null || videoDuplicateDraftBase != null || gainDraftBase != null || audioTrackDraftBase != null || audioFadeDraftBase != null || flipDraftBase != null || effectRemovalDraftBase != null || clearDraftBase != null || speedDraftBase != null || transitionRemovalDraftBase != null || videoCropDraftBase != null || videoGradeDraftBase != null || videoTitleDraftBase != null || clipToggleDraftBase != null || clipUnlinkDraftBase != null || clipFitDraftBase != null || clipRenameDraftBase != null) return
        val state = _state.value ?: return
        val item = project ?: return
        val session = nativeSessionId ?: return
        val selected = state.clips.singleOrNull { it.selected } ?: return
        val baseValue = craftVideoParameterBase(key, selected) ?: return
        val params = craftVideoParameterParams(key, value) ?: return
        if (selected.duration <= 0) return
        val end = if (selected.start > Long.MAX_VALUE - selected.duration) Long.MAX_VALUE
            else selected.start + selected.duration
        if (state.photo || state.busy || state.playing || !state.timelineSeekReady ||
            state.time < selected.start || state.time >= end ||
            tool("effects.setParam")?.let { it.enabled && it.previewable } != true ||
            !craftVideoParameterDraftsCompatible(selected.id, draftCount(), videoParameterDrafts) ||
            !videoDraftIsCurrent(state)) return
        if (value == baseValue) {
            removeVideoParameter(key)
            return
        }
        if (videoDraftBase == null)
            videoDraftBase = VideoDraftBase(item.id, session, state.revision, selected.id)
        videoParameterDrafts[key] = value
        drafts[videoParameterDraftKey(key)] = CraftEdit("effects.setParam", params)
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, "effects.setParam", params)
        preview()
    }

    private fun removeVideoParameter(key: CraftVideoParameterKey) {
        if (videoParameterDrafts.remove(key) == null) return
        drafts.remove(videoParameterDraftKey(key))
        if (videoParameterDrafts.isEmpty()) videoDraftBase = null
        cancelPreviewWork()
        generation++
        edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
        if (drafts.isEmpty()) operation { renderCommitted() } else preview()
    }

    private fun removeDraft(id: String) {
        if (id == "effects.setParam" && videoParameterDrafts.isNotEmpty()) return
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        drafts.keys.filter { it == id || it == "$id:fade" || it.startsWith("$id:") }.toList().forEach { drafts.remove(it) }
        if (id == CRAFT_VIDEO_TRANSITION_COMMAND) transitionDraftBase = null
        if (id == CRAFT_FRAME_HOLD_COMMAND) frameHoldDraftBase = null
        if (id == CRAFT_VIDEO_TRIM_COMMAND) trimDraftBase = null
        if (id == CRAFT_VIDEO_SLIP_COMMAND) slipDraftBase = null
        if (id == CRAFT_VIDEO_ROLL_COMMAND) rollDraftBase = null
        if (id == CRAFT_VIDEO_MOVE_COMMAND) moveDraftBase = null
        if (id == CRAFT_CLIP_GAIN_COMMAND) { gainDraftBase = null; stopGainAudition() }
        if (id == CRAFT_AUDIO_TRACK_COMMAND) { audioTrackDraftBase = null; stopGainAudition() }
        if (id == CRAFT_AUDIO_FADE_COMMAND) { audioFadeDraftBase = null; stopGainAudition() }
        if (id == CRAFT_VIDEO_FLIP_COMMAND) flipDraftBase = null
        if (id == effectRemovalDraftBase?.command) effectRemovalDraftBase = null
        if (id == CRAFT_VIDEO_CLEAR_COMMAND) clearDraftBase = null
        if (id == CRAFT_CLIP_SPEED_COMMAND) speedDraftBase = null
        if (id == CRAFT_CLIP_ENABLED_COMMAND) clipToggleDraftBase = null
        if (id == CRAFT_CLIP_UNLINK_COMMAND) clipUnlinkDraftBase = null
        if (id == CRAFT_CLIP_FIT_COMMAND) clipFitDraftBase = null
        if (id == CRAFT_CLIP_RENAME_COMMAND) clipRenameDraftBase = null
        if (id == transitionRemovalDraftBase?.command) transitionRemovalDraftBase = null
        if (id == PHOTO_COLOR_DECONTAMINATE) photoDecontaminateDraftBase = null
        if (id == "layer.setProps") photoLayerDraftBase = null
        if (id == "layer.renameLayer") photoRenameDraftBase = null
        if (id == "layer.duplicate") photoDuplicateDraftBase = null
        if (id == "layer.delete") photoDeleteDraftBase = null
        if (id == "layer.translate") photoTranslateDraftBase = null
        if (id == photoMaskDraftBase?.command) photoMaskDraftBase = null
        if (id == PHOTO_MASK_EDIT) photoMaskPropertiesDraftBase = null
        if (id == "paint.gradient") gradientDraftBase = null
        if (id == "edit.fill") photoFillDraftBase = null
        if (id == "select.all" || id == "select.deselect") selectionDraftBase = null
        if (id == "hearth.place" && drafts.values.none { it.id == "hearth.place" }) finishPhotoPlacement()
        cancelPreviewWork()
        generation++
        edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null,
            transitionReviewStep = if (id == CRAFT_VIDEO_TRANSITION_COMMAND) 2 else transitionReviewStep,
            parameters = parameters - id - "$id:intensity") }
        if (drafts.isEmpty()) {
            if (_state.value?.photo == true) restorePhotoPreview() else operation { renderCommitted() }
        } else preview()
    }

    private fun intensity(id: String, amount: Int) {
        if ("type.create" in drafts || photoDecontaminateDraftBase != null || photoLayerDraftBase != null || photoRenameDraftBase != null || photoDuplicateDraftBase != null || photoDeleteDraftBase != null || photoTranslateDraftBase != null || photoMaskDraftBase != null || photoMaskPropertiesDraftBase != null || gradientDraftBase != null || photoFillDraftBase != null || selectionDraftBase != null) return
        val currentTool = tool(id)
        if (_state.value?.busy != false || currentTool?.enabled != true || !currentTool.previewable) return
        val value = amount.coerceIn(0, 100)
        edit { copy(parameters = parameters + ("$id:intensity" to value.toString())) }
        val neutralEffect = when (id) {
            PHOTO_GAUSSIAN_BLUR -> (parseCraftParameters(parameters(id))?.get("radius") as? JsonPrimitive)?.doubleOrNull == 0.0
            "image.adjustments.colorLookup" -> parseCraftParameters(parameters(id))?.let(::photoLookupIsNeutral) == true
            PHOTO_CAMERA_RAW -> parseCraftParameters(parameters(id))?.let(::photoCameraRawIsNeutral) == true
            PHOTO_FILTER_GALLERY -> parseCraftParameters(parameters(id))?.let(::photoGalleryIsNeutral) == true
            PHOTO_LENS_CORRECTION -> parseCraftParameters(parameters(id))?.let(::photoLensCorrectionIsNeutral) == true
            PHOTO_SHEAR -> parseCraftParameters(parameters(id))?.let(::photoShearIsNeutral) == true
            else -> false
        }
        if (value > 0 && !neutralEffect) {
            val params = parseCraftParameters(parameters(id))
            if (params == null) {
                invalidatePreview()
                return
            }
            drafts[id] =
                CraftEdit(
                    "hearth.photo.intensity",
                    buildJsonObject {
                        put("id", id)
                        put("params", params)
                        put("opacity", value)
                    },
                )
            drafts.remove("$id:fade")
        } else {
            drafts.remove(id)
            drafts.remove("$id:fade")
        }
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        record(CraftTracePhase.DRAFT_CHANGED, id, buildJsonObject { put("intensity", value) })
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        if (drafts.isEmpty()) {
            cancelPreviewWork()
            generation++
            edit { copy(previewBusy = false) }
            restorePhotoPreview()
        } else preview()
    }

    private fun parameters(id: String) =
        _state.value?.parameters?.get(id)
            ?: (if (id == PHOTO_GAUSSIAN_BLUR) PHOTO_GAUSSIAN_DRAFT_DEFAULT else null)
            ?: tool(id)?.let { craftDefaultParameters(it.parameters) }
            ?: "{}"

    private fun stage(id: String) {
        if (selectionDraftBase != null) return
        stopPlayback()
        val s = _state.value ?: return
        if (!s.photo && id == CRAFT_VIDEO_TITLE_COMMAND) {
            edit { copy(error = "Use the title control to review placement.") }
            return
        }
        if (videoTitleDraftBase != null) {
            edit { copy(error = "Apply or cancel the title before other timeline edits.") }
            return
        }
        if ("type.create" in drafts && id != "type.create") {
            edit { copy(error = "Apply or cancel the staged text before editing other layers.") }
            return
        }
        if (photoDecontaminateDraftBase != null && id != PHOTO_COLOR_DECONTAMINATE) {
            edit { copy(error = "Apply or cancel the fringe correction before other edits.") }
            return
        }
        if (photoLayerDraftBase != null && id != "layer.setProps") {
            edit { copy(error = "Apply or cancel the layer properties before other edits.") }
            return
        }
        if (photoRenameDraftBase != null && id != "layer.renameLayer") {
            edit { copy(error = "Apply or cancel the layer rename before other edits.") }
            return
        }
        if (photoDuplicateDraftBase != null && id != "layer.duplicate") {
            edit { copy(error = "Apply or cancel the duplicate before other edits.") }
            return
        }
        if (photoDeleteDraftBase != null && id != "layer.delete") {
            edit { copy(error = "Apply or cancel the layer removal before other edits.") }
            return
        }
        if (photoTranslateDraftBase != null && id != "layer.translate") {
            edit { copy(error = "Apply or cancel the layer move before other edits.") }
            return
        }
        if (photoMaskDraftBase != null && id != photoMaskDraftBase?.command) {
            edit { copy(error = "Apply or cancel the mask preview before other edits.") }
            return
        }
        if (photoMaskPropertiesDraftBase != null && id != PHOTO_MASK_EDIT) {
            edit { copy(error = "Apply or cancel the mask settings before other edits.") }
            return
        }
        if (gradientDraftBase != null && id != "paint.gradient") {
            edit { copy(error = "Apply or cancel the gradient before other edits.") }
            return
        }
        if (photoFillDraftBase != null && id != "edit.fill") {
            edit { copy(error = "Apply or cancel the fill before other edits.") }
            return
        }
        if (videoParameterDrafts.isNotEmpty()) {
            edit { copy(error = "Apply or cancel the current clip changes first") }
            return
        }
        if (transitionDraftBase != null && id != CRAFT_VIDEO_TRANSITION_COMMAND) {
            edit { copy(error = "Apply or cancel the current transition first") }
            return
        }
        if (frameHoldDraftBase != null && id != CRAFT_FRAME_HOLD_COMMAND) {
            edit { copy(error = "Apply or cancel the current frame hold first") }
            return
        }
        if (trimDraftBase != null && id != CRAFT_VIDEO_TRIM_COMMAND) {
            edit { copy(error = "Apply or cancel the current trim first") }
            return
        }
        if (slipDraftBase != null && id != CRAFT_VIDEO_SLIP_COMMAND) {
            edit { copy(error = "Apply or cancel the current slip first") }
            return
        }
        if (rollDraftBase != null && id != CRAFT_VIDEO_ROLL_COMMAND) {
            edit { copy(error = "Apply or cancel the current roll first") }
            return
        }
        if (moveDraftBase != null && id != CRAFT_VIDEO_MOVE_COMMAND) {
            edit { copy(error = "Apply or cancel the current move first") }
            return
        }
        if (gainDraftBase != null && id != CRAFT_CLIP_GAIN_COMMAND) {
            edit { copy(error = "Apply or cancel the current gain first") }
            return
        }
        if (audioTrackDraftBase != null && id != CRAFT_AUDIO_TRACK_COMMAND) {
            edit { copy(error = "Apply or cancel the current track preview first") }
            return
        }
        if (audioFadeDraftBase != null && id != CRAFT_AUDIO_FADE_COMMAND) {
            edit { copy(error = "Apply or cancel the current audio fade first") }
            return
        }
        if (id == CRAFT_CLIP_GAIN_COMMAND && !CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE) {
            edit { copy(error = "Experimental audio gain is unavailable on this build.") }
            return
        }
        if (flipDraftBase != null && id != CRAFT_VIDEO_FLIP_COMMAND) {
            edit { copy(error = "Apply or cancel the current flip first") }
            return
        }
        if (effectRemovalDraftBase != null && id != effectRemovalDraftBase?.command) {
            edit { copy(error = "Apply or cancel the effect change first") }
            return
        }
        if (clearDraftBase != null && id != CRAFT_VIDEO_CLEAR_COMMAND) {
            edit { copy(error = "Apply or cancel removing the clip first") }
            return
        }
        if (speedDraftBase != null && id != CRAFT_CLIP_SPEED_COMMAND) {
            edit { copy(error = "Apply or cancel the speed preview first") }
            return
        }
        if (transitionRemovalDraftBase != null && id != transitionRemovalDraftBase?.command) {
            edit { copy(error = "Apply or cancel the transition change first") }
            return
        }
        if (clipRenameDraftBase != null && id != CRAFT_CLIP_RENAME_COMMAND) {
            edit { copy(error = "Apply or cancel the clip name first") }
            return
        }
        if (clipFitDraftBase != null && id != CRAFT_CLIP_FIT_COMMAND) {
            edit { copy(error = "Apply or cancel the fit change first") }
            return
        }
        if (clipUnlinkDraftBase != null && id != CRAFT_CLIP_UNLINK_COMMAND) {
            edit { copy(error = "Apply or cancel the unlink first") }
            return
        }
        if (clipToggleDraftBase != null && id != CRAFT_CLIP_ENABLED_COMMAND) {
            edit { copy(error = "Apply or cancel the clip visibility change first") }
            return
        }
        if (videoCropDraftBase != null) {
            edit { copy(error = "Apply or cancel the video crop first") }
            return
        }
        if (videoGradeDraftBase != null) {
            edit { copy(error = "Apply or cancel the color adjustment first") }
            return
        }
        if (s.busy || tool(id)?.let { it.enabled && it.previewable } != true) return
        if (id == "type.create" && drafts.keys.any { it != id }) {
            edit { copy(error = "Apply or cancel the other changes before creating text.") }
            return
        }
        val params = parseCraftParameters(parameters(id))
        if (params == null) {
            invalidatePreview()
            return
        }
        if (!s.photo && id == CRAFT_CLIP_RENAME_COMMAND) {
            fun rejectRename() {
                invalidatePreview()
                edit { copy(error = "Enter a name for the selected clip and review it again.") }
            }
            val context = s.clipRenameContext ?: return rejectRename()
            val item = project ?: return rejectRename()
            val session = nativeSessionId ?: return rejectRename()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftClipRenameValid(context, s.revision, s.clips, params.toString()) ||
                (clipRenameDraftBase != null && !clipRenameDraftIsCurrent(s, checkParameters = false))) return rejectRename()
            if (clipRenameDraftBase == null) clipRenameDraftBase = ClipRenameDraftBase(item.id, session, context, s.time)
        }
        if (!s.photo && id == CRAFT_CLIP_FIT_COMMAND) {
            fun rejectFit() {
                invalidatePreview()
                edit { copy(error = "Select one video clip on an unlocked track and review fit again.") }
            }
            val context = s.clipFitContext ?: return rejectFit()
            val item = project ?: return rejectFit()
            val session = nativeSessionId ?: return rejectFit()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftClipFitValid(context, s.revision, s.clips, s.time, params.toString()) ||
                (clipFitDraftBase != null && !clipFitDraftIsCurrent(s, checkParameters = false))) return rejectFit()
            if (clipFitDraftBase == null) clipFitDraftBase = ClipFitDraftBase(item.id, session, context, s.time)
        }
        if (!s.photo && id == CRAFT_CLIP_UNLINK_COMMAND) {
            fun rejectUnlink() {
                invalidatePreview()
                edit { copy(error = "Select one linked clip on unlocked tracks and review its partners again.") }
            }
            val context = s.clipUnlinkContext ?: return rejectUnlink()
            val item = project ?: return rejectUnlink()
            val session = nativeSessionId ?: return rejectUnlink()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftClipUnlinkValid(context, s.revision, s.clips, params.toString()) ||
                (clipUnlinkDraftBase != null && !clipUnlinkDraftIsCurrent(s, checkParameters = false))) return rejectUnlink()
            if (clipUnlinkDraftBase == null) clipUnlinkDraftBase = ClipUnlinkDraftBase(item.id, session, context, s.time)
        }
        if (!s.photo && id == CRAFT_CLIP_ENABLED_COMMAND) {
            fun rejectToggle() {
                invalidatePreview()
                edit { copy(error = "Select one unlinked video clip on an unlocked track and review its visibility again.") }
            }
            val context = s.clipToggleContext ?: return rejectToggle()
            val item = project ?: return rejectToggle()
            val session = nativeSessionId ?: return rejectToggle()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftClipToggleValid(context, s.revision, s.clips, s.time, params.toString()) ||
                (clipToggleDraftBase != null && !clipToggleDraftIsCurrent(s, checkParameters = false))) return rejectToggle()
            if (clipToggleDraftBase == null) clipToggleDraftBase = ClipToggleDraftBase(item.id, session, context, s.time)
        }
        if (s.photo && id in setOf("select.all", "select.deselect")) {
            val target = s.photoSelectionContext
            val item = project
            val session = nativeSessionId
            val digest = s.photoInspectionDigest
            if (target == null || item == null || session == null || digest == null ||
                !s.canvasGeometryStable || drafts.isNotEmpty() || params.isNotEmpty() ||
                (id == "select.deselect" && !target.hasSelection)) {
                edit { copy(error = "Apply or cancel other edits and use the composite view before changing the selection.") }
                return
            }
            selectionDraftBase = SelectionDraftBase(item.id, session, s.revision, target, digest, id)
        }
        if (s.photo && id == PHOTO_COLOR_DECONTAMINATE) {
            fun rejectDecontaminate() {
                invalidatePreview()
                edit { copy(error = "Select one pixel layer, clear the selection and review the fringe correction again.") }
            }
            val target = s.photoLayerBlendTarget?.takeIf { it.kind == "Pixel" } ?: return rejectDecontaminate()
            val item = project ?: return rejectDecontaminate()
            val session = nativeSessionId ?: return rejectDecontaminate()
            val digest = s.photoInspectionDigest ?: return rejectDecontaminate()
            if (s.photoSelectionContext?.hasSelection != false || !s.canvasGeometryStable ||
                !photoColorDecontaminateIsValid(params) || photoColorDecontaminateIsNeutral(params) ||
                drafts.keys.any { it != id } ||
                (photoDecontaminateDraftBase != null && !photoDecontaminateDraftIsCurrent(s, checkParameters = false))) return rejectDecontaminate()
            if (photoDecontaminateDraftBase == null)
                photoDecontaminateDraftBase = PhotoDecontaminateDraftBase(item.id, session, s.revision, target, digest)
        }
        if (s.photo && id == "layer.setProps") {
            fun rejectLayer() {
                invalidatePreview()
                edit { copy(error = "The selected layer changed. Review its properties again.") }
            }
            val target = s.photoLayerBlendTarget ?: return rejectLayer()
            val item = project ?: return rejectLayer()
            val session = nativeSessionId ?: return rejectLayer()
            if (!photoLayerBlendPropsAreValid(target, params) || drafts.keys.any { it != id && !it.startsWith("fx:") } ||
                (photoLayerDraftBase != null && !photoLayerDraftIsCurrent(s, checkParameters = false))) return rejectLayer()
            photoLayerDraftBase = PhotoLayerDraftBase(item.id, session, s.revision, target)
        }
        if (s.photo && id == "layer.renameLayer") {
            fun rejectRename() {
                invalidatePreview()
                edit { copy(error = "Enter a valid name for the selected layer and review it again.") }
            }
            val target = s.photoLayerBlendTarget ?: return rejectRename()
            val item = project ?: return rejectRename()
            val session = nativeSessionId ?: return rejectRename()
            if (!photoLayerRenameIsValid(target, params) || photoLayerRenameIsNeutral(target, params) || drafts.keys.any { it != id } ||
                (photoRenameDraftBase != null && !photoRenameDraftIsCurrent(s, checkParameters = false))) return rejectRename()
            photoRenameDraftBase = PhotoRenameDraftBase(item.id, session, s.revision, target)
        }
        if (s.photo && id == "layer.duplicate") {
            fun rejectDuplicate() {
                invalidatePreview()
                edit { copy(error = "The selected layer changed. Review the duplicate again.") }
            }
            val target = s.photoLayerBlendTarget ?: return rejectDuplicate()
            val item = project ?: return rejectDuplicate()
            val session = nativeSessionId ?: return rejectDuplicate()
            if (!photoLayerDuplicateIsValid(target, params) || drafts.keys.any { it != id } ||
                (photoDuplicateDraftBase != null && !photoDuplicateDraftIsCurrent(s, checkParameters = false))) return rejectDuplicate()
            photoDuplicateDraftBase = PhotoDuplicateDraftBase(item.id, session, s.revision, target)
        }
        if (s.photo && id == "layer.delete") {
            fun rejectDelete() {
                invalidatePreview()
                edit { copy(error = "Select one removable layer and review the removal again.") }
            }
            val target = s.photoLayerBlendTarget ?: return rejectDelete()
            val item = project ?: return rejectDelete()
            val session = nativeSessionId ?: return rejectDelete()
            if (s.layers.size <= 1 || !photoLayerDeleteIsValid(target, params) || drafts.keys.any { it != id } ||
                (photoDeleteDraftBase != null && !photoDeleteDraftIsCurrent(s, checkParameters = false))) return rejectDelete()
            photoDeleteDraftBase = PhotoDeleteDraftBase(item.id, session, s.revision, target)
        }
        if (s.photo && id == "layer.translate") {
            fun rejectTranslate() {
                invalidatePreview()
                edit { copy(error = "Select an unlinked layer and review the move again.") }
            }
            val context = s.photoLayerTranslateContext ?: return rejectTranslate()
            val item = project ?: return rejectTranslate()
            val session = nativeSessionId ?: return rejectTranslate()
            if (s.photoLayerBlendTarget != context.target || photoLayerTranslation(context, params) == null ||
                photoLayerTranslateIsNeutral(context, params) || drafts.keys.any { it != id } ||
                (photoTranslateDraftBase != null && !photoTranslateDraftIsCurrent(s, checkParameters = false))) return rejectTranslate()
            photoTranslateDraftBase = PhotoTranslateDraftBase(item.id, session, s.revision, context)
        }
        if (s.photo && id in photoMaskCommands) {
            fun rejectMask() {
                invalidatePreview()
                edit { copy(error = "Select an unlocked layer without a mask and review again.") }
            }
            val context = s.photoLayerMaskContext ?: return rejectMask()
            val item = project ?: return rejectMask()
            val session = nativeSessionId ?: return rejectMask()
            if (s.photoLayerBlendTarget != context.target || !photoLayerMaskParametersValid(context, params) ||
                drafts.keys.any { it != id } ||
                (photoMaskDraftBase != null && !photoMaskDraftIsCurrent(s))) return rejectMask()
            photoMaskDraftBase = PhotoMaskDraftBase(item.id, session, s.revision, context, id)
        }
        if (s.photo && id == PHOTO_MASK_EDIT) {
            fun rejectMaskProperties() {
                invalidatePreview()
                edit { copy(error = "Select the same enabled mask and review its settings again.") }
            }
            val context = s.photoMaskPropertiesContext ?: return rejectMaskProperties()
            val item = project ?: return rejectMaskProperties()
            val session = nativeSessionId ?: return rejectMaskProperties()
            if (s.photoLayerBlendTarget != context.target || photoMaskPropertiesValues(context, params) == null ||
                photoMaskPropertiesAreUnchanged(context, params) || drafts.keys.any { it != id } ||
                (photoMaskPropertiesDraftBase != null && !photoMaskPropertiesDraftIsCurrent(s, checkParameters = false))) return rejectMaskProperties()
            photoMaskPropertiesDraftBase = PhotoMaskPropertiesDraftBase(item.id, session, s.revision, context)
        }
        if (s.photo && id == "paint.gradient") {
            fun rejectGradient() {
                invalidatePreview()
                edit { copy(error = "The layer or selection changed. Review the gradient again.") }
            }
            val target = s.photoLayerBlendTarget?.takeIf { it.kind == "Pixel" } ?: return rejectGradient()
            val item = project ?: return rejectGradient()
            val session = nativeSessionId ?: return rejectGradient()
            val digest = s.photoInspectionDigest ?: return rejectGradient()
            if (!photoGradientIsSimple(params, s.width, s.height) || drafts.keys.any { it != id } ||
                (gradientDraftBase != null && !gradientDraftIsCurrent(s, checkParameters = false))) return rejectGradient()
            gradientDraftBase = GradientDraftBase(item.id, session, s.revision, target, digest)
        }
        if (s.photo && id == "edit.fill") {
            fun rejectFill() {
                invalidatePreview()
                edit { copy(error = "The layer or selection changed. Review the fill again.") }
            }
            val target = s.photoLayerBlendTarget?.takeIf { it.kind == "Pixel" } ?: return rejectFill()
            val item = project ?: return rejectFill()
            val session = nativeSessionId ?: return rejectFill()
            val digest = s.photoInspectionDigest ?: return rejectFill()
            if (!photoFillIsValid(target, params) || photoFillIsNeutral(target, params) || drafts.keys.any { it != id } ||
                (photoFillDraftBase != null && !photoFillDraftIsCurrent(s, checkParameters = false))) return rejectFill()
            photoFillDraftBase = PhotoFillDraftBase(item.id, session, s.revision, target, digest)
        }
        if (id == CRAFT_VIDEO_TRANSITION_COMMAND) {
            fun rejectTransition() {
                invalidatePreview()
                edit { copy(error = "The transition or cut changed. Review the cut again.") }
            }
            val selected = s.clips.singleOrNull { it.selected }
                ?: return rejectTransition()
            val candidate = craftVideoTransitionDraft(params.toString(), selected.id)
                ?: return rejectTransition()
            val plan = craftVideoTransitionPlan(s.videoTransitionContext, s.revision, s.clips, selected.id, candidate.edge, candidate.frames)
                ?: return rejectTransition()
            val session = nativeSessionId ?: return rejectTransition()
            val item = project ?: return rejectTransition()
            if (s.photo || s.playing || !s.timelineSeekReady ||
                drafts.keys.any { it != CRAFT_VIDEO_TRANSITION_COMMAND } ||
                (transitionDraftBase != null && !transitionDraftIsCurrent(s, checkParameters = false)))
                return rejectTransition()
            transitionDraftBase = TransitionDraftBase(item.id, session, s.revision, plan, s.time)
        }
        if (id == CRAFT_FRAME_HOLD_COMMAND) {
            fun rejectHold() {
                invalidatePreview()
                edit { copy(error = "The clip or playhead changed. Review the frame hold again.") }
            }
            val selected = s.clips.singleOrNull { it.selected } ?: return rejectHold()
            val draft = craftFrameHoldDraft(selected.id, params.toString()) ?: return rejectHold()
            val session = nativeSessionId ?: return rejectHold()
            val item = project ?: return rejectHold()
            val end = if (selected.start >= 0 && selected.duration > 0 && selected.start <= Long.MAX_VALUE - selected.duration)
                selected.start + selected.duration else return rejectHold()
            if (s.photo || s.playing || !s.timelineSeekReady || !selected.track.startsWith("V") ||
                selected.enabled != true || selected.trackLocked != false || selected.trackEnabled != true ||
                s.time !in selected.start until end ||
                (draft is CraftFrameHoldDraft.Hold && draft.sequenceTime != s.time) || frameHoldReviewTime(s, selected, draft) == null ||
                drafts.keys.any { it != CRAFT_FRAME_HOLD_COMMAND } ||
                (frameHoldDraftBase != null && !frameHoldDraftIsCurrent(s, checkParameters = false)))
                return rejectHold()
            frameHoldDraftBase = FrameHoldDraftBase(item.id, session, s.revision, selected.id, s.time)
        }
        if (id == CRAFT_VIDEO_TRIM_COMMAND && !s.photo) {
            fun rejectTrim() {
                invalidatePreview()
                edit { copy(error = "The selected clip or timeline changed. Review the trim again.") }
            }
            val context = s.videoTrimContext ?: return rejectTrim()
            val draft = craftVideoTrimDraft(params.toString(), context.clipId, context.audioPartnerId) ?: return rejectTrim()
            val item = project ?: return rejectTrim()
            val session = nativeSessionId ?: return rejectTrim()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != CRAFT_VIDEO_TRIM_COMMAND } ||
                craftVideoTrimPlan(context, s.revision, s.clips, draft) == null ||
                (trimDraftBase != null && !trimDraftIsCurrent(s, checkParameters = false))) return rejectTrim()
            trimDraftBase = TrimDraftBase(item.id, session, context, s.time)
        }
        if (id == CRAFT_VIDEO_SLIP_COMMAND && !s.photo) {
            fun rejectSlip() {
                invalidatePreview()
                edit { copy(error = "The selected source or timeline changed. Review the slip again.") }
            }
            val context = s.videoSlipContext ?: return rejectSlip()
            val draft = craftVideoSlipDraft(params.toString(), context.trim.clipId) ?: return rejectSlip()
            val item = project ?: return rejectSlip()
            val session = nativeSessionId ?: return rejectSlip()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != CRAFT_VIDEO_SLIP_COMMAND } ||
                !craftVideoSlipPlan(context, s.revision, s.clips, s.time, draft) ||
                (slipDraftBase != null && !slipDraftIsCurrent(s, checkParameters = false))) return rejectSlip()
            if (slipDraftBase == null) slipDraftBase = SlipDraftBase(item.id, session, context, s.time)
        }
        if (id == CRAFT_VIDEO_ROLL_COMMAND && !s.photo) {
            fun rejectSlip() {
                invalidatePreview()
                edit { copy(error = "The selected source or timeline changed. Review the roll again.") }
            }
            val context = s.videoRollContext ?: return rejectSlip()
            val draft = craftVideoRollDraft(params.toString(), context.trim.clipId, context.rightClip.id) ?: return rejectSlip()
            val item = project ?: return rejectSlip()
            val session = nativeSessionId ?: return rejectSlip()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != CRAFT_VIDEO_ROLL_COMMAND } ||
                craftVideoRollPlan(context, s.revision, s.clips, s.time, draft) == null ||
                (rollDraftBase != null && !rollDraftIsCurrent(s, checkParameters = false))) return rejectSlip()
            if (rollDraftBase == null) rollDraftBase = RollDraftBase(item.id, session, context, s.time)
        }
        if (id == CRAFT_VIDEO_MOVE_COMMAND && !s.photo) {
            fun rejectMove() {
                invalidatePreview()
                edit { copy(error = "The selected clip or destination changed. Review the move again.") }
            }
            val context = s.videoMoveContext ?: return rejectMove()
            val draft = craftVideoMoveDraft(params.toString(), context) ?: return rejectMove()
            val item = project ?: return rejectMove()
            val session = nativeSessionId ?: return rejectMove()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != CRAFT_VIDEO_MOVE_COMMAND } ||
                craftVideoMovePlan(context, s.revision, s.clips, s.time, draft) == null ||
                (moveDraftBase != null && !moveDraftIsCurrent(s, checkParameters = false))) return rejectMove()
            if (moveDraftBase == null) moveDraftBase = MoveDraftBase(item.id, session, context, s.time)
        }
        if (id == CRAFT_AUDIO_FADE_COMMAND && !s.photo) {
            fun rejectAudioFade() {
                invalidatePreview()
                edit { copy(error = "Select an unmuted audio clip and review the fade again.") }
            }
            val context = s.audioFadeContext ?: return rejectAudioFade()
            val item = project ?: return rejectAudioFade()
            val session = nativeSessionId ?: return rejectAudioFade()
            if (!CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE || s.playing || !s.timelineSeekReady ||
                drafts.keys.any { it != id } ||
                !craftAudioFadeValid(context, s.revision, s.clips, s.time, params.toString()) ||
                (audioFadeDraftBase != null && !audioFadeDraftIsCurrent(s, checkParameters = false))) return rejectAudioFade()
            if (audioFadeDraftBase == null) audioFadeDraftBase = AudioFadeDraftBase(item.id, session, context, s.time)
            audioFadeAuditionReceipt = null
        }
        if (id == CRAFT_AUDIO_TRACK_COMMAND && !s.photo) {
            fun rejectAudioTrack() {
                invalidatePreview()
                edit { copy(error = "Select an audio clip on an unlocked track and review the track again.") }
            }
            val context = craftAudioTrackDraft(s, params) ?: return rejectAudioTrack()
            val item = project ?: return rejectAudioTrack()
            val session = nativeSessionId ?: return rejectAudioTrack()
            if (!CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE || s.playing || !s.timelineSeekReady ||
                drafts.keys.any { it != id } ||
                (audioTrackDraftBase != null && audioTrackDraftBase?.context != context) ||
                (audioTrackDraftBase != null && !audioTrackDraftIsCurrent(s, checkParameters = false))) return rejectAudioTrack()
            if (audioTrackDraftBase == null) audioTrackDraftBase = AudioTrackDraftBase(item.id, session, context, s.time)
            audioTrackAuditionReceipt = null
            audioFadeAuditionReceipt = null
        }
        if (id == CRAFT_CLIP_GAIN_COMMAND && !s.photo) {
            fun rejectGain() {
                invalidatePreview()
                edit { copy(error = "Select one unmuted audio clip and review its gain again.") }
            }
            val clip = s.clips.singleOrNull { it.selected } ?: return rejectGain()
            val snapshot = clip.gainSnapshot ?: return rejectGain()
            val draft = craftClipGainDraft(snapshot, 1, setOf(id), params.toString()) ?: return rejectGain()
            val item = project ?: return rejectGain()
            val session = nativeSessionId ?: return rejectGain()
            val end = if (clip.start >= 0 && clip.duration > 0 && clip.start <= Long.MAX_VALUE - clip.duration) clip.start + clip.duration else return rejectGain()
            if (s.playing || !s.timelineSeekReady || s.time !in clip.start until end || !clip.track.startsWith("A") || snapshot.trackMuted ||
                drafts.keys.any { it != id } || draft.stagedDb == null || draft.stagedDb == draft.committedDb ||
                (gainDraftBase != null && !gainDraftIsCurrent(s, checkParameters = false))) return rejectGain()
            if (gainDraftBase == null) gainDraftBase = GainDraftBase(item.id, session, s.revision, clip, s.time)
            gainAuditionReceipt = null
        }
        if (id in setOf(CRAFT_REMOVE_VIDEO_TRANSITION, CRAFT_EDIT_VIDEO_TRANSITION) && !s.photo) {
            fun rejectTransitionRemoval() {
                invalidatePreview()
                edit { copy(error = "Select a supported transition and review the change again.") }
            }
            val context = s.transitionRemovalContext ?: return rejectTransitionRemoval()
            val valid = when (id) {
                CRAFT_REMOVE_VIDEO_TRANSITION -> craftTransitionRemoveId(params.toString())?.let { craftTransitionRemoveValid(context, s.revision, s.clips, s.time, it) } == true
                CRAFT_EDIT_VIDEO_TRANSITION ->
                    craftTransitionDurationDraft(params.toString())?.let { craftTransitionDurationPlan(context, s.revision, s.clips, s.time, it.first, it.second) } != null ||
                        craftTransitionReverseDraft(params.toString())?.let { craftTransitionReverseValid(context, s.revision, s.clips, s.time, it.first, it.second) } == true ||
                        craftTransitionDirectionDraft(params.toString())?.let { craftTransitionDirectionValid(context, s.revision, s.clips, s.time, it.first, it.second) } == true ||
                        craftTransitionWipeDraft(params.toString())?.let { craftTransitionWipeValid(context, s.revision, s.clips, s.time, it) } == true
                else -> false
            }
            val item = project ?: return rejectTransitionRemoval()
            val session = nativeSessionId ?: return rejectTransitionRemoval()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !valid ||
                (transitionRemovalDraftBase != null && !transitionRemovalDraftIsCurrent(s, checkParameters = false))) return rejectTransitionRemoval()
            transitionRemovalDraftBase = TransitionRemovalDraftBase(item.id, session, context, s.time, id)
        }
        if (id == CRAFT_CLIP_SPEED_COMMAND && !s.photo) {
            fun rejectSpeed() {
                invalidatePreview()
                edit { copy(error = "Select an unlocked video clip with matching audio timing and review speed again.") }
            }
            val context = s.videoSpeedImpact ?: return rejectSpeed()
            val clip = s.clips.singleOrNull { it.selected } ?: return rejectSpeed()
            val item = project ?: return rejectSpeed()
            val session = nativeSessionId ?: return rejectSpeed()
            val review = craftVideoSpeedReview(context, s.revision, s.clips, s.time, params.toString()) ?: return rejectSpeed()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                (review.draft.speedPercent == clip.speed?.times(100)?.toFloat() && review.draft.reverse == clip.reverse) ||
                (speedDraftBase != null && !speedDraftIsCurrent(s, checkParameters = false))) return rejectSpeed()
            if (speedDraftBase == null) speedDraftBase = SpeedDraftBase(item.id, session, context, clip, s.time, s.image)
        }
        if (id == CRAFT_VIDEO_CLEAR_COMMAND && !s.photo) {
            fun rejectClear() {
                invalidatePreview()
                edit { copy(error = "Select one unlinked video clip and review removal again.") }
            }
            val context = s.videoMoveContext ?: return rejectClear()
            val item = project ?: return rejectClear()
            val session = nativeSessionId ?: return rejectClear()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftVideoClearParamsValid(context.trim.clipId, params.toString()) ||
                !craftVideoClearValid(context, s.revision, s.clips, s.time) ||
                (clearDraftBase != null && !clearDraftIsCurrent(s, checkParameters = false))) return rejectClear()
            clearDraftBase = ClearDraftBase(item.id, session, context, s.time)
        }
        // Clip transforms use a string selector. A numeric effect selector edits a saved stack instance.
        val stackParameter = id == CRAFT_VIDEO_STACK_PARAMETER &&
            ((params["effect"] as? JsonPrimitive)?.isString == false || effectRemovalDraftBase != null)
        if ((id in craftVideoEffectStackCommands || stackParameter) && !s.photo) {
            fun rejectRemoval() {
                invalidatePreview()
                edit { copy(error = "Select an effect on the current clip and review again.") }
            }
            val context = s.videoEffectStackContext ?: return rejectRemoval()
            val index = craftVideoStackCommandIndex(id, context, params, s.videoEffects) ?: return rejectRemoval()
            val item = project ?: return rejectRemoval()
            val session = nativeSessionId ?: return rejectRemoval()
            if (s.playing || !s.timelineSeekReady || drafts.keys.any { it != id } ||
                !craftVideoEffectRemoveValid(context, s.revision, s.clips, s.time, index) ||
                (id == CRAFT_VIDEO_RESET_EFFECT && !craftVideoEffectResetValid(context, s.revision, s.clips, s.time, index)) ||
                (effectRemovalDraftBase != null && !effectRemovalDraftIsCurrent(s, checkParameters = false))) return rejectRemoval()
            effectRemovalDraftBase = EffectRemovalDraftBase(item.id, session, context, s.time, id)
        }
        if (id == CRAFT_VIDEO_FLIP_COMMAND && !s.photo) {
            val selected = s.clips.singleOrNull { it.selected }
            val axis = selected?.let { craftVideoFlipDraft(it.id, params.toString()) }
            if (axis != null || flipDraftBase != null) {
                fun rejectFlip() {
                    invalidatePreview()
                    edit { copy(error = "The selected clip or its effects changed. Review the flip again.") }
                }
                val clip = selected ?: return rejectFlip()
                val value = axis ?: return rejectFlip()
                val effects = clip.flipSnapshot ?: return rejectFlip()
                val item = project ?: return rejectFlip()
                val session = nativeSessionId ?: return rejectFlip()
                val end = if (clip.start >= 0 && clip.duration > 0 && clip.start <= Long.MAX_VALUE - clip.duration)
                    clip.start + clip.duration else return rejectFlip()
                if (s.playing || !s.timelineSeekReady || s.time !in clip.start until end ||
                    !clip.track.startsWith("V") || clip.enabled != true || clip.trackLocked != false ||
                    clip.trackEnabled != true || effects.contains(value) || drafts.keys.any { it != id } ||
                    (flipDraftBase != null && !flipDraftIsCurrent(s, checkParameters = false))) return rejectFlip()
                flipDraftBase = FlipDraftBase(item.id, session, s.revision, clip.id, s.time, effects)
            }
        }
        drafts[id] = CraftEdit(id, params)
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        edit { copy(draftCount = draftCount(), previewReady = false, error = null, notice = null) }
        record(CraftTracePhase.DRAFT_CHANGED, id, params)
        preview()
    }

    private fun invalidatePreview() {
        cancelPreviewWork()
        generation++
        edit {
            copy(
                previewBusy = false,
                previewReady = false,
                error = "Enter valid parameters before applying",
                notice = null,
            )
        }
    }

    private fun preview(preserveError: Boolean = false) {
        playbackCompletion = null
        cancelPreviewWork()
        val ticket = ++generation
        val entries = drafts.values.toList()
        val s = _state.value ?: return
        if (!clipRenameDraftIsCurrent(s) || !clipFitDraftIsCurrent(s) || !clipUnlinkDraftIsCurrent(s) || !clipToggleDraftIsCurrent(s) || !videoDraftIsCurrent(s) || !transitionDraftIsCurrent(s) || !frameHoldDraftIsCurrent(s) || !trimDraftIsCurrent(s) || !slipDraftIsCurrent(s) || !rollDraftIsCurrent(s) || !moveDraftIsCurrent(s) || !videoDuplicateDraftIsCurrent(s) || !gainDraftIsCurrent(s) || !audioTrackDraftIsCurrent(s) || !audioFadeDraftIsCurrent(s) || !photoDecontaminateDraftIsCurrent(s) || !photoLayerDraftIsCurrent(s) || !photoRenameDraftIsCurrent(s) || !photoDuplicateDraftIsCurrent(s) || !photoDeleteDraftIsCurrent(s) || !photoTranslateDraftIsCurrent(s) || !photoMaskDraftIsCurrent(s) || !photoMaskPropertiesDraftIsCurrent(s) || !flipDraftIsCurrent(s) || !effectRemovalDraftIsCurrent(s) || !clearDraftIsCurrent(s) || !speedDraftIsCurrent(s) || !transitionRemovalDraftIsCurrent(s) || !videoCropDraftIsCurrent(s) || !videoGradeDraftIsCurrent(s) || !gradientDraftIsCurrent(s) || !photoFillDraftIsCurrent(s) || !selectionDraftIsCurrent(s) || !videoTitleDraftIsCurrent(s)) {
            invalidatePreview()
            return
        }
        // A different tool can start a new preview while an existing draft's form is invalid.
        // Never make that old draft applicable by silently rendering its previous parameters.
        if (drafts.entries.any { (draftKey, entry) ->
                val id =
                    if (entry.id == "hearth.photo.intensity") entry.params["id"]?.jsonPrimitive?.contentOrNull
                    else entry.id
                !draftKey.startsWith("hearth.video.parameter:") && !draftKey.startsWith("hearth.video.crop:") && !draftKey.startsWith("hearth.video.grade:") &&
                    !draftKey.startsWith("fx:") &&
                    draftKey != "hearth.video.title" && draftKey != "hearth.video.duplicate" && id != null &&
                    s.parameters[id]?.let { parseCraftParameters(it) == null } == true
            }) {
            invalidatePreview()
            return
        }
        val transitionFrame = transitionDraftBase?.let { base ->
            craftVideoTransitionReviewFrame(base.plan, s.videoTransitionContext?.ticksPerFrame ?: 0, s.transitionReviewStep)
        }
        if (transitionDraftBase != null && transitionFrame == null) {
            invalidatePreview()
            return
        }
        edit { copy(previewBusy = true, previewReady = false, draftBeforeImage = null) }
        previewJob = viewModelScope.launch {
            // Coalesce rapid typing before rendering both sides of the title comparison.
            delay(if (videoTitleDraftBase != null) 120L else 35L)
            val token = CraftPreviewCancellation(photo = s.photo)
            previewToken = token
            try {
                val native = requireEngine()
                val comparison = if (transitionFrame != null) {
                    native.transaction {
                        verifyTransitionDraft(native, s)
                        val before = native.frame(transitionFrame, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), transitionFrame, 720, token).asImageBitmap()
                        verifyTransitionDraft(native, s)
                        before to after
                    }
                } else if (videoTitleDraftBase != null) {
                    native.transaction {
                        verifyVideoTitleDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyVideoTitleDraft(native, s)
                        before to after
                    }
                } else if (videoCropDraftBase != null) {
                    native.transaction {
                        verifyVideoCropDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyVideoCropDraft(native, s)
                        before to after
                    }
                } else if (videoGradeDraftBase != null) {
                    native.transaction {
                        verifyVideoGradeDraft(native, s)
                        val sample = s.videoGradeContext?.let { s.videoGradeDraft?.keyframeReviewTime(it) } ?: s.time
                        val before = native.frame(sample, 720, token).asImageBitmap()
                        // A zero-strength look or neutral set of keys has no edits to save.
                        val after = if (entries.isEmpty()) before else native.preview(entries, s.revision.toULong(), sample, 720, token).asImageBitmap()
                        verifyVideoGradeDraft(native, s)
                        before to after
                    }
                } else if (videoDuplicateDraftBase != null) {
                    val plan = requireNotNull(craftVideoDuplicatePlan(s.videoMoveContext, s.revision, s.clips, s.time))
                    native.transaction {
                        verifyVideoDuplicateDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), plan.reviewTime, 720, token).asImageBitmap()
                        verifyVideoDuplicateDraft(native, s)
                        before to after
                    }
                } else if (moveDraftBase != null) {
                    val base = requireNotNull(moveDraftBase)
                    val entry = requireNotNull(drafts[CRAFT_VIDEO_MOVE_COMMAND])
                    val move = requireNotNull(craftVideoMoveDraft(entry.params.toString(), base.context))
                    val plan = requireNotNull(craftVideoMovePlan(s.videoMoveContext, s.revision, s.clips, s.time, move))
                    native.transaction {
                        verifyMoveDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), plan.reviewTime, 720, token).asImageBitmap()
                        verifyMoveDraft(native, s)
                        before to after
                    }
                } else if (rollDraftBase != null) {
                    val base = requireNotNull(rollDraftBase)
                    val entry = requireNotNull(drafts[CRAFT_VIDEO_ROLL_COMMAND])
                    val roll = requireNotNull(craftVideoRollDraft(entry.params.toString(), base.context.trim.clipId, base.context.rightClip.id))
                    val plan = requireNotNull(craftVideoRollPlan(s.videoRollContext, s.revision, s.clips, s.time, roll))
                    val reviewTime = minOf(plan.beforeCut, plan.afterCut)
                    native.transaction {
                        verifyRollDraft(native, s)
                        val before = native.frame(reviewTime, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), reviewTime, 720, token).asImageBitmap()
                        verifyRollDraft(native, s)
                        before to after
                    }
                } else if (slipDraftBase != null) {
                    native.transaction {
                        verifySlipDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifySlipDraft(native, s)
                        before to after
                    }
                } else if (trimDraftBase != null) {
                    val base = requireNotNull(trimDraftBase)
                    val edit = requireNotNull(drafts[CRAFT_VIDEO_TRIM_COMMAND])
                    val trim = requireNotNull(craftVideoTrimDraft(edit.params.toString(), base.context.clipId, base.context.audioPartnerId))
                    val plan = requireNotNull(craftVideoTrimPlan(s.videoTrimContext, s.revision, s.clips, trim))
                    native.transaction {
                        val before = native.frame(plan.beforeTime, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), plan.reviewTime, 720, token).asImageBitmap()
                        before to after
                    }
                } else if (clipRenameDraftBase != null) {
                    native.transaction {
                        verifyClipRenameDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyClipRenameDraft(native, s)
                        before to after
                    }
                } else if (clipFitDraftBase != null) {
                    native.transaction {
                        verifyClipFitDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyClipFitDraft(native, s)
                        before to after
                    }
                } else if (clipUnlinkDraftBase != null) {
                    native.transaction {
                        verifyClipUnlinkDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyClipUnlinkDraft(native, s)
                        before to after
                    }
                } else if (clipToggleDraftBase != null) {
                    native.transaction {
                        verifyClipToggleDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyClipToggleDraft(native, s)
                        before to after
                    }
                } else if (transitionRemovalDraftBase != null) {
                    native.transaction {
                        verifyTransitionRemovalDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyTransitionRemovalDraft(native, s)
                        before to after
                    }
                } else if (speedDraftBase != null) {
                    val entry = requireNotNull(drafts[CRAFT_CLIP_SPEED_COMMAND])
                    val review = requireNotNull(craftVideoSpeedReview(s.videoSpeedImpact, s.revision, s.clips, s.time, entry.params.toString()))
                    native.transaction {
                        verifySpeedDraft(native, s)
                        val before = speedDraftBase?.original ?: native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), review.reviewTime, 720, token).asImageBitmap()
                        verifySpeedDraft(native, s)
                        before to after
                    }
                } else if (clearDraftBase != null) {
                    native.transaction {
                        verifyClearDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyClearDraft(native, s)
                        before to after
                    }
                } else if (effectRemovalDraftBase != null) {
                    native.transaction {
                        verifyEffectRemovalDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyEffectRemovalDraft(native, s)
                        before to after
                    }
                } else if (flipDraftBase != null) {
                    native.transaction {
                        verifyVideoFlipDraft(native, s)
                        val before = native.frame(s.time, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                        verifyVideoFlipDraft(native, s)
                        before to after
                    }
                } else if (frameHoldDraftBase != null) {
                    val selected = s.clips.single { it.selected }
                    val edit = requireNotNull(drafts[CRAFT_FRAME_HOLD_COMMAND])
                    val hold = requireNotNull(craftFrameHoldDraft(selected.id, edit.params.toString()))
                    val reviewTime = requireNotNull(frameHoldReviewTime(s, selected, hold))
                    native.transaction {
                        val before = native.frame(reviewTime, 720, token).asImageBitmap()
                        val after = native.preview(entries, s.revision.toULong(), reviewTime, 720, token).asImageBitmap()
                        before to after
                    }
                } else null
                val image = comparison?.second ?: if (gainDraftBase != null || audioTrackDraftBase != null || audioFadeDraftBase != null || photoDecontaminateDraftBase != null || photoLayerDraftBase != null || photoRenameDraftBase != null || photoDuplicateDraftBase != null || photoDeleteDraftBase != null || photoTranslateDraftBase != null || photoMaskDraftBase != null || photoMaskPropertiesDraftBase != null || flipDraftBase != null || gradientDraftBase != null || photoFillDraftBase != null || selectionDraftBase != null) native.transaction {
                    verifyGainDraft(native, s)
                    verifyAudioTrackDraft(native, s)
                    verifyAudioFadeDraft(native, s)
                    verifyPhotoDecontaminateDraft(native)
                    verifyPhotoLayerDraft(native)
                    verifyPhotoRenameDraft(native)
                    verifyPhotoDuplicateDraft(native)
                    verifyPhotoDeleteDraft(native)
                    verifyPhotoTranslateDraft(native)
                    verifyPhotoMaskDraft(native)
                    verifyPhotoMaskPropertiesDraft(native)
                    verifyVideoFlipDraft(native, s)
                    verifyGradientDraft(native)
                    verifyPhotoFillDraft(native)
                    verifySelectionDraft(native)
                    val rendered = native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                    verifyGainDraft(native, s)
                    verifyAudioTrackDraft(native, s)
                    verifyAudioFadeDraft(native, s)
                    verifyPhotoDecontaminateDraft(native)
                    verifyPhotoLayerDraft(native)
                    verifyPhotoRenameDraft(native)
                    verifyPhotoDuplicateDraft(native)
                    verifyPhotoDeleteDraft(native)
                    verifyPhotoTranslateDraft(native)
                    verifyPhotoMaskDraft(native)
                    verifyPhotoMaskPropertiesDraft(native)
                    verifyVideoFlipDraft(native, s)
                    verifyGradientDraft(native)
                    verifyPhotoFillDraft(native)
                    verifySelectionDraft(native)
                    rendered
                } else native.preview(entries, s.revision.toULong(), s.time, 720, token).asImageBitmap()
                if (ticket == generation) {
                    lastGestureDraftKeys = emptyList()
                    edit {
                        copy(
                            image = image,
                            draftBeforeImage = comparison?.first,
                            previewReady = entries.isNotEmpty(),
                            error = if (preserveError) error else null,
                            notice = if (preserveError) null else notice,
                        )
                    }
                    record(CraftTracePhase.PREVIEW_RENDERED)
                    persistWorkspaceDraftAsync()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (ticket == generation) {
                    val rolledBack = lastGestureDraftKeys.takeIf { keys -> keys.isNotEmpty() && keys.all { it in drafts } }
                    lastGestureDraftKeys = emptyList()
                    val msg = e.message ?: "This preview could not be rendered"
                    val failingCmdId = Regex("`([a-zA-Z0-9_.-]+)`").find(msg)?.groupValues?.getOrNull(1)
                    // A typed group must remain intact. Dropping only its parameter commands
                    // invalidates the group, hides the native error and breaks subsequent retries.
                    val matchingKeys = if (hasBaseTrackedDraft() || (!s.photo && entries.size > 1)) emptyList()
                    else if (rolledBack == null && failingCmdId != null) {
                        drafts.entries.filter { (_, entry) -> entry.id == failingCmdId }.map { it.key }
                    } else emptyList()
                    val keysToDrop = rolledBack ?: matchingKeys.takeIf { it.isNotEmpty() }
                    if (keysToDrop != null) {
                        keysToDrop.forEach { drafts.remove(it) }
                        edit {
                            copy(
                                draftCount = draftCount(),
                                error = msg,
                                notice = null,
                                previewReady = false,
                            )
                        }
                        if (drafts.isEmpty()) {
                            if (_state.value?.photo == true) restorePhotoPreview()
                        } else {
                            preview(preserveError = true)
                        }
                    } else {
                        edit {
                            copy(
                                error = msg,
                                notice = null,
                                previewReady = false,
                            )
                        }
                    }
                    record(
                        CraftTracePhase.PREVIEW_FAILED,
                        details = buildJsonObject { put("error", e.message ?: "Preview failed") },
                    )
                }
            } finally {
                if (previewToken === token) previewToken = null
                token?.close()
                if (ticket == generation) edit { copy(previewBusy = false) }
            }
        }
    }

    private fun cancelPreviewWork() {
        previewToken?.cancel()
        previewJob?.cancel()
    }

    /** Restore the unchanged photo without blocking subsequent slider events. */
    private fun restorePhotoPreview() {
        if (drafts.isEmpty()) clearWorkspaceDraftAsync()
        cancelPreviewWork()
        val ticket = ++generation
        val state = _state.value ?: return
        val native = engine ?: return
        val projectId = project?.id ?: return
        val session = nativeSessionId ?: return
        val cached = state.committedImage?.takeIf { state.committedFrameRevision == state.revision }
        if (cached != null) {
            edit { copy(image = cached, draftBeforeImage = null, previewBusy = false) }
            return
        }
        edit { copy(previewBusy = true) }
        previewJob = viewModelScope.launch {
            try {
                val image = native.frame(0, 1440).asImageBitmap()
                if (ticket == generation && engine === native && project?.id == projectId &&
                    nativeSessionId == session && _state.value?.revision == state.revision && drafts.isEmpty()) {
                    edit { copy(image = image, committedImage = image, committedFrameRevision = state.revision, draftBeforeImage = null) }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (ticket == generation) edit { copy(error = e.message ?: "Could not restore the photo preview") }
            } finally {
                if (ticket == generation) edit { copy(previewBusy = false) }
            }
        }
    }

    private fun seek(time: Long, preserveError: Boolean = false, completion: PlaybackCompletion? = null,
        playAfterSeek: Boolean = false) {
        val playSession = if (playAfterSeek) playbackHost.session else null
        playbackCompletion = null
        cancelPreviewWork()
        val ticket = ++generation
        edit { copy(previewBusy = true, timelineSeekReady = false) }
        previewJob = viewModelScope.launch {
            delay(25)
            var token: CraftPreviewCancellation? = null
            try {
                token = CraftPreviewCancellation(photo = false)
                previewToken = token
                val response = requireEngine().execute("playhead.set", "{\"time\":$time}")
                val snapped =
                    Json.parseToJsonElement(response).jsonObject["time"]?.jsonPrimitive?.longOrNull
                        ?: error("FilmCraft did not return the playhead position")
                require(snapped >= 0) { "FilmCraft returned an invalid playhead position" }
                val bitmap = requireEngine().frame(snapped, 720, token)
                if (ticket == generation) {
                    if (completion != null && project?.id == completion.projectId && nativeSessionId == completion.sessionId &&
                        _state.value?.revision == completion.revision)
                        playbackCompletion = completion.copy(time = snapped)
                    edit {
                        copy(image = bitmap.asImageBitmap(), time = snapped, timelineSeekReady = true,
                            videoTitleContext = videoTitleContext?.copy(time = snapped),
                            error = if (preserveError) error else null)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (ticket == generation) edit { copy(error = e.message ?: "Could not seek") }
            } finally {
                if (previewToken === token) previewToken = null
                token?.close()
                if (ticket == generation) edit { copy(previewBusy = false) }
            }
            if (playbackHost.canPlay(playSession) && ticket == generation && _state.value?.timelineSeekReady == true &&
                !_assistantVisible.value && playback?.isActive != true) togglePlayback(explicitSeek = true)
        }
    }

    private fun apply(afterCommit: () -> Unit = {}) {
        val s = _state.value ?: return
        if (s.busy || !s.previewReady || s.previewBusy || drafts.isEmpty()) return
        if (gainDraftBase != null && (gainAuditionJob != null || gainAuditionReceipt == null || currentGainAuditionPlan(s) != gainAuditionReceipt)) {
            edit { copy(error = "Listen to the current gain preview before applying.") }
            return
        }
        if (audioTrackDraftBase != null && (gainAuditionJob != null || audioTrackAuditionReceipt == null ||
                currentAudioTrackAuditionPlan(s) != audioTrackAuditionReceipt)) {
            edit { copy(error = "Listen to the current track preview before applying.") }
            return
        }
        if (audioFadeDraftBase != null && (gainAuditionJob != null || audioFadeAuditionReceipt == null ||
                currentAudioFadeAuditionPlan(s) != audioFadeAuditionReceipt)) {
            edit { copy(error = "Listen to the current fade preview before applying.") }
            return
        }
        if (videoParameterDrafts.isNotEmpty() && !s.timelineSeekReady) {
            invalidatePreview()
            return
        }
        if (!clipRenameDraftIsCurrent(s) || !clipFitDraftIsCurrent(s) || !clipUnlinkDraftIsCurrent(s) || !clipToggleDraftIsCurrent(s) || !videoDraftIsCurrent(s) || !transitionDraftIsCurrent(s) || !frameHoldDraftIsCurrent(s) || !trimDraftIsCurrent(s) || !slipDraftIsCurrent(s) || !rollDraftIsCurrent(s) || !moveDraftIsCurrent(s) || !videoDuplicateDraftIsCurrent(s) || !gainDraftIsCurrent(s) || !audioTrackDraftIsCurrent(s) || !audioFadeDraftIsCurrent(s) || !photoDecontaminateDraftIsCurrent(s) || !photoLayerDraftIsCurrent(s) || !photoRenameDraftIsCurrent(s) || !photoDuplicateDraftIsCurrent(s) || !photoDeleteDraftIsCurrent(s) || !photoTranslateDraftIsCurrent(s) || !photoMaskDraftIsCurrent(s) || !photoMaskPropertiesDraftIsCurrent(s) || !flipDraftIsCurrent(s) || !effectRemovalDraftIsCurrent(s) || !clearDraftIsCurrent(s) || !speedDraftIsCurrent(s) || !transitionRemovalDraftIsCurrent(s) || !videoCropDraftIsCurrent(s) || !videoGradeDraftIsCurrent(s) || !gradientDraftIsCurrent(s) || !photoFillDraftIsCurrent(s) || !selectionDraftIsCurrent(s) || !videoTitleDraftIsCurrent(s)) {
            invalidatePreview()
            return
        }
        val reviewedPlayhead = moveDraftBase?.let { base ->
            val entry = requireNotNull(drafts[CRAFT_VIDEO_MOVE_COMMAND])
            val move = requireNotNull(craftVideoMoveDraft(entry.params.toString(), base.context))
            requireNotNull(craftVideoMovePlan(s.videoMoveContext, s.revision, s.clips, s.time, move)).reviewTime
        } ?: speedDraftBase?.let {
            val params = requireNotNull(drafts[CRAFT_CLIP_SPEED_COMMAND]).params
            craftVideoSpeedReview(s.videoSpeedImpact, s.revision, s.clips, s.time, params.toString())
                ?.reviewTime?.takeIf { it != s.time }
        }
        val entries = drafts.values.toList()
        operation {
            val native = requireEngine()
            native.transaction {
                verifyPhotoDecontaminateDraft(native)
                verifyPhotoLayerDraft(native)
                verifyPhotoRenameDraft(native)
                verifyPhotoDuplicateDraft(native)
                verifyPhotoDeleteDraft(native)
                verifyPhotoTranslateDraft(native)
                verifyPhotoMaskDraft(native)
                verifyPhotoMaskPropertiesDraft(native)
                verifyVideoFlipDraft(native, s)
                verifyEffectRemovalDraft(native, s)
                verifyClearDraft(native, s)
                verifySpeedDraft(native, s)
                verifyClipToggleDraft(native, s)
                verifyClipUnlinkDraft(native, s)
                verifyClipFitDraft(native, s)
                verifyClipRenameDraft(native, s)
                verifyTransitionDraft(native, s)
                verifyTransitionRemovalDraft(native, s)
                verifySlipDraft(native, s)
                verifyRollDraft(native, s)
                verifyMoveDraft(native, s)
                verifyVideoDuplicateDraft(native, s)
                verifyGainDraft(native, s)
                verifyAudioTrackDraft(native, s)
                verifyAudioFadeDraft(native, s)
                verifyVideoCropDraft(native, s)
                verifyVideoGradeDraft(native, s)
                verifyGradientDraft(native)
                verifyPhotoFillDraft(native)
                verifySelectionDraft(native)
                verifyVideoTitleDraft(native, s)
                native.apply(entries, s.revision.toULong())
            }
            if (entries.any { it.id == "hearth.place" }) finishPhotoPlacement()
            drafts.clear()
            clearWorkspaceDraftAsync()
            undoneDrafts.clear()
            lastGestureDraftKeys = emptyList()
            videoParameterDrafts.clear()
            videoDraftBase = null
            transitionDraftBase = null
            frameHoldDraftBase = null
            trimDraftBase = null
            slipDraftBase = null
            rollDraftBase = null
            moveDraftBase = null
            videoDuplicateDraftBase = null
            gainDraftBase = null
            audioTrackDraftBase = null
            audioFadeDraftBase = null
            gainAuditionReceipt = null
            audioTrackAuditionReceipt = null
            audioFadeAuditionReceipt = null
            photoDecontaminateDraftBase = null
            photoLayerDraftBase = null
            photoRenameDraftBase = null
            photoDuplicateDraftBase = null
            photoDeleteDraftBase = null
            photoTranslateDraftBase = null
            photoMaskDraftBase = null
            photoMaskPropertiesDraftBase = null
            flipDraftBase = null
            effectRemovalDraftBase = null
            clearDraftBase = null
            speedDraftBase = null
            transitionRemovalDraftBase = null
            clipToggleDraftBase = null
            clipUnlinkDraftBase = null
            clipFitDraftBase = null
            clipRenameDraftBase = null
            videoCropDraftBase = null
            videoCropDraft = null
            videoGradeDraftBase = null
            videoGradeDraft = null
            gradientDraftBase = null
            photoFillDraftBase = null
            selectionDraftBase = null
            videoTitleDraftBase = null
            videoTitleDraft = null
            edit {
                copy(
                    draftCount = 0,
                    transitionReviewStep = 2,
                    previewReady = false,
                    parameters = emptyMap(),
                    photoLaneA = null,
                    notice = "Edits saved by ${if(photo)"PhotoCraft" else "FilmCraft"}",
                )
            }
            // Keep the reviewed source frame visible even when the old position is now a gap.
            // The edit is already committed. A seek failure must not restore the draft.
            if (reviewedPlayhead != null) {
                try {
                    native.execute("playhead.set", "{\"time\":$reviewedPlayhead}")
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    edit { copy(error = "Edit saved. Could not seek to the reviewed frame.") }
                }
            }
            refresh()
            entries.singleOrNull()?.takeIf { !s.photo && it.id == "timeline.razor" }?.let { razor ->
                val source = (razor.params["clip"] as? JsonPrimitive)?.longOrNull ?: return@let
                val cut = (razor.params["time"] as? JsonPrimitive)?.longOrNull ?: return@let
                val now = _state.value ?: return@let
                if (now.time != cut || now.activeVideoSequenceId != s.activeVideoSequenceId) return@let
                val right = craftClipAfterSplit(s.clips, now.clips, source.toString(), cut) ?: return@let
                try {
                    selectSingleClip(right)
                    refresh()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    edit { copy(error = "Split saved. Tap the new clip to select it.") }
                }
            }
            project?.let {
                trace.record(
                    it,
                    s.revision,
                    CraftTracePhase.APPLIED,
                    details =
                        buildJsonObject { put("commands", JsonArray(entries.map { it.json() })) },
                    after = _state.value?.revision,
                )
            }
            renderCommitted()
            touch()
            afterCommit()
        }
    }

    private fun cancel() {
        record(CraftTracePhase.CANCELLED)
        cancelPhotoCropView()
        cancelPreviewWork()
        generation++
        drafts.clear()
        clearWorkspaceDraftAsync()
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        videoParameterDrafts.clear()
        videoDraftBase = null
        transitionDraftBase = null
        frameHoldDraftBase = null
        trimDraftBase = null
        slipDraftBase = null
        rollDraftBase = null
        moveDraftBase = null
        videoDuplicateDraftBase = null
        gainDraftBase = null
        audioTrackDraftBase = null
        audioFadeDraftBase = null
        stopGainAudition()
        photoDecontaminateDraftBase = null
        photoLayerDraftBase = null
        photoRenameDraftBase = null
        photoDuplicateDraftBase = null
        photoDeleteDraftBase = null
        photoTranslateDraftBase = null
        photoMaskDraftBase = null
        photoMaskPropertiesDraftBase = null
        flipDraftBase = null
        effectRemovalDraftBase = null
        clearDraftBase = null
        speedDraftBase = null
        transitionRemovalDraftBase = null
        clipToggleDraftBase = null
        clipUnlinkDraftBase = null
        clipFitDraftBase = null
        clipRenameDraftBase = null
        videoCropDraftBase = null
        videoCropDraft = null
        videoGradeDraftBase = null
        videoGradeDraft = null
        gradientDraftBase = null
        photoFillDraftBase = null
        selectionDraftBase = null
        videoTitleDraftBase = null
        videoTitleDraft = null
        finishPhotoPlacement()
        edit {
            copy(
                draftCount = 0,
                transitionReviewStep = 2,
                previewBusy = false,
                previewReady = false,
                parameters = emptyMap(),
                notice = if (photo) null else notice,
                photoLaneA = null,
                error = null,
            )
        }
        operation {
            refresh()
            renderCommitted()
        }
    }

    private suspend fun selectSingleClip(clip: CraftClip) {
        requireEngine().execute("timeline.select", buildJsonObject {
            put("clips", buildJsonArray { add(idValue(clip.id)) })
            put("linked", false)
        }.toString())
    }

    /** Import may select both linked strips. Inspectors target exactly one clip. */
    private suspend fun focusImportedClip() {
        val current = _state.value ?: return
        val selected = current.clips.filter { it.selected }
        val clip = selected.singleOrNull() ?: selected.singleOrNull { it.track.startsWith("V") }
            ?: current.clips.singleOrNull { selected.isEmpty() && it.track.startsWith("V") } ?: return
        val native = requireEngine()
        if (selected.size != 1) selectSingleClip(clip)
        if (!craftVideoClipContains(clip.start, clip.duration, current.time)) {
            native.execute("playhead.set", "{\"time\":${clip.start}}")
        }
        refresh()
    }

    private fun runCommand(id: String, raw: String = parameters(id), seekTo: Long? = null) {
        if (_state.value?.photo == false && id == CRAFT_VIDEO_ROLL_COMMAND) {
            edit { copy(error = "Use the dedicated rolling edit control.") }
            return
        }
        if (_state.value?.photo == false && id == CRAFT_AUDIO_FADE_COMMAND) {
            edit { copy(error = "Use the dedicated audio fade control.") }
            return
        }
        if (draftCount() != 0) {
            edit { copy(error = "Apply or cancel the current preview first") }
            return
        }
        if (parseCraftParameters(raw) == null) {
            edit { copy(error = "Enter valid parameters before running this tool") }
            return
        }
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        operation {
            val before = _state.value?.revision ?: "0"
            val result = requireEngine().execute(id, raw)
            if (seekTo != null) requireEngine().execute("playhead.set", "{\"time\":$seekTo}")
            edit { copy(result = result, error = null) }
            refresh()
            project?.let { item ->
                trace.record(
                    item,
                    before,
                    CraftTracePhase.APPLIED,
                    id,
                    buildJsonObject {
                        put(
                            "parameters",
                            runCatching { Json.parseToJsonElement(raw) }.getOrDefault(JsonNull),
                        )
                    },
                    _state.value?.revision,
                )
            }
            renderCommitted()
            touch()
        }
    }

    private suspend fun refresh() {
        replayFrames = null
        val native = requireEngine()
        val owner = ownedSession
        val item = project
        val nativeSession = nativeSessionId
        val writer = owner?.traceWriter
        val catalogSession = if (item != null && writer != null && owner != null && owner.traceProjectId == item.id)
            trace.catalogSession(item.id, writer) else null
        val snapshot = native.inspect()
        val commands = native.commands()
        // A suspended catalog read must never authorize command names for a later session.
        if (engine !== native || ownedSession !== owner || project?.id != item?.id || nativeSessionId != nativeSession) return
        val baseline = _state.value ?: return
        val previewState = withContext(Dispatchers.Default) { baseline.withSnapshot(snapshot) }
        if (engine !== native || ownedSession !== owner || project?.id != item?.id || nativeSessionId != nativeSession) return
        val activeLayer = if (item?.photo == true) previewState.layers.firstOrNull { it.selected } else null
        val typeInfo = if (activeLayer?.type.equals("Type", ignoreCase = true)) {
            runCatching { parseActiveTypeInfo(activeLayer!!.id, native.execute("type.info", "{}")) }.getOrNull()
        } else null
        val shapeInfo = if (activeLayer?.type.equals("Shape", ignoreCase = true)) {
            runCatching { parseActiveShapeInfo(activeLayer!!.id, native.execute("shape.info", "{}")) }.getOrNull()
        } else null
        val activeSvgInfo = if (item?.photo == true && activeLayer?.type.equals("Smart Object", ignoreCase = true)) {
            runCatching { native.inspectActiveSvgLayer() }.getOrNull()
        } else null
        val projectDirForSvg = if (item?.photo == true) store.directory(item.id) else null
        val savedLayerMetas =
            if (projectDirForSvg != null) {
                withContext(Dispatchers.IO) { CraftSvgTraceStore.listLayerMetas(projectDirForSvg) }
            } else emptyList()
        val activeLayerCheckpoint =
            if (activeSvgInfo?.isSvgLayer == true && !activeSvgInfo.layerId.isBlank()) {
                savedLayerMetas.firstOrNull { it.layerId == activeSvgInfo.layerId }
            } else null
        if (engine !== native || ownedSession !== owner || project?.id != item?.id || nativeSessionId != nativeSession) return
        if (item != null && writer != null && catalogSession != null && owner != null && owner.traceWriter === writer &&
            owner.traceProjectId == item.id) {
            trace.setTrustedCommands(item.id, writer, catalogSession, commands.map { it.id })
        }
        edit {
            // Preserve concurrent UI changes if the inspector selection changed during a read.
            val updated = if (this === baseline) previewState else withSnapshot(snapshot)
            val liveLayerIds = updated.layers.map { it.id }.toSet()
            val resumableMeta =
                savedLayerMetas.firstOrNull { meta ->
                    val lid = meta.layerId
                    !lid.isNullOrBlank() && lid in liveLayerIds && !meta.complete && meta.canContinue
                }
            val svgPalette =
                if (activeSvgInfo?.isSvgLayer == true) parseSvgPaletteJson(activeSvgInfo.paletteJson)
                else emptyList()
            updated
                .copy(
                    activeTypeInfo = typeInfo,
                    activeShapeInfo = shapeInfo,
                    svgStudio =
                        updated.svgStudio.copy(
                            activeLayerIsSvg = activeSvgInfo?.isSvgLayer == true,
                            activeLayerId = activeSvgInfo?.layerId?.takeIf { activeSvgInfo.isSvgLayer },
                            activeLayerName = activeSvgInfo?.layerName?.takeIf { activeSvgInfo.isSvgLayer },
                            activeLayerSvg = activeSvgInfo?.svg?.takeIf { activeSvgInfo.isSvgLayer },
                            activeLayerPalette = svgPalette,
                            activeLayerElements = activeSvgInfo?.elementCount?.toInt() ?: 0,
                            activeLayerBytes = activeSvgInfo?.byteCount?.toInt() ?: 0,
                            activeLayerHasCheckpoint = activeLayerCheckpoint != null,
                            activeLayerTraceComplete = activeLayerCheckpoint?.complete == true,
                            activeLayerCanContinue = activeLayerCheckpoint?.canContinue == true,
                            activeLayerStopReason = activeLayerCheckpoint?.stopReason,
                            activeLayerTokens = activeLayerCheckpoint?.streamedTokens ?: 0,
                            activeLayerContextUsed = activeLayerCheckpoint?.contextUsed ?: 0,
                            activeLayerContextMax = activeLayerCheckpoint?.contextMax ?: 16_384,
                            activeLayerStripBackground = activeLayerCheckpoint?.stripBackground ?: true,
                            activeLayerSimplifyPaths = activeLayerCheckpoint?.simplifyPaths ?: true,
                            resumableLayerId = resumableMeta?.layerId,
                            resumableLayerName = resumableMeta?.layerName,
                            resumableLayerElements = resumableMeta?.elementCount ?: 0,
                        ),
                    parameters = if (photo && photoRenameDraftBase == null && photoLayerBlendTarget != updated.photoLayerBlendTarget)
                        updated.parameters - "layer.renameLayer" else updated.parameters,
                    tools =
                        commands.map {
                            CraftTool(
                                it.id,
                                it.label,
                                it.family,
                                it.menu.joinToString(" / "),
                                it.parameters,
                                it.enabled,
                                it.disabledReason,
                                it.previewable,
                            )
                        }
                )
        }
    }

    private suspend fun renderCommitted() {
        val s = _state.value ?: return
        val native = requireEngine()
        val item = project ?: return
        val session = nativeSessionId ?: return
        // Keep the previous frame visible, but do not enable timeline actions until the
        // committed frame for this revision and playhead has actually rendered.
        if (!s.photo) edit { copy(timelineSeekReady = false) }
        val bitmap = native.frame(s.time, 1440)
        if (engine !== native || project?.id != item.id || nativeSessionId != session ||
            _state.value?.revision != s.revision || (!s.photo && _state.value?.time != s.time)) return
        val rendered = bitmap.asImageBitmap()
        edit { copy(image = rendered, committedImage = rendered, committedFrameRevision = s.revision,
            draftBeforeImage = null, previewBusy = false,
            timelineSeekReady = if (s.photo) timelineSeekReady else true) }
        // Persist thumbnail off the busy critical path so Apply/Undo/Open unlock the editor immediately.
        val projectId = item.id
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val target = File(store.directory(projectId), "thumbnail.png")
                val atomic = android.util.AtomicFile(target)
                val out = atomic.startWrite()
                try {
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 84, out))
                    atomic.finishWrite(out)
                } catch (e: Exception) {
                    atomic.failWrite(out)
                    throw e
                }
            }
        }
    }

    private fun operation(block: suspend () -> Unit) {
        if (_state.value?.busy == true) return
        stopPlayback()
        edit { copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                _state.value
                    ?.takeIf { !it.photo }
                    ?.let { requireEngine().execute("playhead.set", "{\"time\":${it.time}}") }
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                edit { copy(error = e.message ?: "Craft could not finish this operation") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private suspend fun touch() {
        project?.let {
            val next = it.copy(updated = System.currentTimeMillis())
            project = next
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { store.save(next) }
                refreshLibrary()
            }
        }
    }

    private fun publicationJournal(projectId: String) =
        synchronized(publicationJournalLock) {
            publicationJournals.getOrPut(projectId) {
                CraftPublicationJournal(store.exportDirectory(projectId), CraftPublicationAtomicFileWriter)
            }
        }

    private fun publicationActive(projectId: String) =
        synchronized(publicationJournalLock) { projectId in activePublicationProjects }

    private fun CraftPublicationRecovery.pendingPublication(): CraftPublication? =
        when (this) {
            is CraftPublicationRecovery.Ready ->
                CraftPublication(file = stagedFile, mime = record.mime, name = record.displayName, record = record)
            is CraftPublicationRecovery.Copying ->
                CraftPublication(file = stagedFile, mime = record.mime, name = record.displayName, record = record)
            else -> null
        }

    private suspend fun restorePublication(item: CraftProject) {
        val recovery = withContext(Dispatchers.IO) {
            synchronized(publicationJournalLock) {
                if (item.id in activePublicationProjects) null else publicationJournal(item.id).inspect()
            }
        }
        if (recovery == null || publicationActive(item.id)) {
            retryPublication = null
            edit { copy(exportRetryAvailable = false, notice = "Saving the export is still in progress.") }
            return
        }
        retryPublication = recovery.pendingPublication()
        when (recovery) {
            is CraftPublicationRecovery.Ready ->
                edit { copy(exportRetryAvailable = true, notice = "A rendered export is ready to save again.") }
            is CraftPublicationRecovery.Copying ->
                edit { copy(exportRetryAvailable = true, notice = "The previous save was interrupted. Its destination may be incomplete; choose a new destination to retry.") }
            is CraftPublicationRecovery.Incident ->
                edit { copy(error = "Export recovery needs attention: ${recovery.message}") }
            CraftPublicationRecovery.None -> edit { copy(exportRetryAvailable = false) }
        }
    }

    private fun retryExport() {
        val pending = retryPublication ?: return
        if (_state.value?.busy == true || project?.id != pending.record.projectId ||
            publicationActive(pending.record.projectId)) return
        edit { copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val ready = withContext(NonCancellable + Dispatchers.IO) {
                    val journal = publicationJournal(pending.record.projectId)
                    when (pending.record.phase) {
                        CraftPublicationPhase.READY -> {
                            check((journal.inspect() as? CraftPublicationRecovery.Ready)?.record == pending.record) {
                                "The pending export changed or needs recovery"
                            }
                            pending.record
                        }
                        CraftPublicationPhase.COPYING -> journal.retryUncertain(pending.record)
                    }
                }
                retryPublication = null
                edit { copy(exportRetryAvailable = false) }
                _publication.value = pending.copy(token = UUID.randomUUID().toString(), record = ready)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                withContext(NonCancellable) {
                    if (project?.id == pending.record.projectId)
                        runCatching { restorePublication(requireNotNull(project)) }
                }
                edit { copy(error = e.message ?: "Could not retry this export") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private fun discardExport() {
        val pending = retryPublication ?: return
        if (_state.value?.busy == true || project?.id != pending.record.projectId ||
            publicationActive(pending.record.projectId)) return
        edit { copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    val journal = publicationJournal(pending.record.projectId)
                    val ready = if (pending.record.phase == CraftPublicationPhase.COPYING)
                        journal.retryUncertain(pending.record) else pending.record
                    journal.cancelReady(ready)
                    pending.file.delete()
                }
                retryPublication = null
                edit { copy(exportRetryAvailable = false, notice = "Pending export discarded") }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                withContext(NonCancellable) {
                    if (project?.id == pending.record.projectId)
                        runCatching { restorePublication(requireNotNull(project)) }
                }
                edit { copy(error = e.message ?: "Could not discard the pending export") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    fun batchPickerDone(token: String?, uris: List<Uri>, failure: String? = null) {
        val request = _batchPicker.value ?: return
        if (request.token != token) return
        _batchPicker.value = null
        if (request.project != project?.id || request.session != nativeSessionId || project?.photo != true) return
        if (failure != null) {
            edit { copy(error = failure) }
            return
        }
        if (uris.isEmpty()) return
        if (uris.size > PHOTO_BATCH_LIMIT || uris.any { it.scheme != "content" }) {
            edit { copy(error = "Choose up to $PHOTO_BATCH_LIMIT photos from the system picker.") }
            return
        }
        export("batch_zip", "{}", batch = request.config, batchUris = uris.distinct())
    }

    private fun export(
        format: String, options: String, trimTransparent: Boolean = false, visibleOnly: Boolean = true,
        batch: PhotoBatchConfig? = null, batchUris: List<Uri> = emptyList(),
    ) {
        if (draftCount() != 0) {
            edit { copy(error = "Apply or cancel the preview before export") }
            return
        }
        if (_state.value?.busy == true || exportJob?.isActive == true) return
        if (retryPublication != null || _publication.value != null ||
            project?.id?.let(::publicationActive) == true) {
            edit { copy(error = "Finish or retry the pending export first") }
            return
        }
        val item = project ?: return
        UnlimitedSvgVectorizeHost.start(
            context = getApplication(),
            title = if (item.photo) "Exporting photo" else "Exporting video",
            targetTokens = 0,
            subtitle = "Rendering ${item.title.ifBlank { "project" }}…",
            showPauseAction = false,
            cancel = { action(CraftAction.CancelExport) },
        )
        exportJob = viewModelScope.launch {
            var target: File? = null
            var retainedOutput: File? = null
            var videoGuard: CraftVideoExportGuard? = null
            var exportOwner: OwnedSession? = null
            var exportStatusJob: Job? = null
            var exportSucceeded = false
            var exportFailureMsg: String? = null
            try {
                edit {
                    copy(
                        busy = true,
                        exportActive = true,
                        exportCancelling = false,
                        exportProgress = null,
                        error = null,
                    )
                }
                val journal = withContext(Dispatchers.IO) { publicationJournal(item.id) }
                check(withContext(Dispatchers.IO) { journal.inspect() } == CraftPublicationRecovery.None) {
                    "An earlier export needs attention before starting another"
                }
                val resolved =
                    if (item.photo) null
                    else Json.parseToJsonElement(requireEngine().resolveVideoExport(options)).jsonObject
                val extension =
                    resolved?.get("extension")?.jsonPrimitive?.contentOrNull
                        ?: if (item.photo) craftExtension(format) else error("Missing export extension")
                require(extension.matches(Regex("[a-z0-9]+"))) { "Invalid export extension" }
                val mime =
                    resolved?.get("mimeType")?.jsonPrimitive?.contentOrNull
                        ?: if (item.photo) craftMime(extension) else error("Missing export MIME type")
                val dir = store.exportDirectory(item.id)
                val output = File(dir, UUID.randomUUID().toString() + ".$extension")
                target = output
                currentCoroutineContext().ensureActive()
                val native = requireEngine()
                var trimmedExportNotice: String? = null
                val result = if (item.photo && batch != null) {
                    val app = getApplication<Application>()
                    val inputs = withContext(Dispatchers.IO) {
                        batchUris.map { uri ->
                            PhotoBatchInput(store.title(uri), openSource = {
                                requireNotNull(app.contentResolver.openInputStream(uri)) { "Cannot read selected photo" }
                            })
                        }
                    }
                    val report = runPhotoBatchToZip(inputs, batch, app.cacheDir, output) { done, total, name ->
                        edit { copy(exportProgress = done.toFloat() / total) }
                        UnlimitedSvgVectorizeHost.update(
                            subtitle = "Photo $done/$total · $name", tokens = done, targetTokens = total,
                        )
                    }.getOrThrow()
                    check(report.failures.isEmpty() && report.succeeded == inputs.size) {
                        val first = report.failures.firstOrNull()
                        "Batch incomplete (${report.succeeded}/${inputs.size}). ${first?.displayName.orEmpty()} ${first?.reason.orEmpty()}"
                    }
                    trimmedExportNotice = "Processed ${report.succeeded} photos. Save the ZIP to keep the results."
                    buildJsonObject { put("format", "zip"); put("photos", report.succeeded) }
                } else if (item.photo) {
                    val svgStudio = _state.value?.svgStudio
                    val layerZip = format.equals("layers_zip", ignoreCase = true)
                    Json.parseToJsonElement(withContext(if (layerZip) currentCoroutineContext() else NonCancellable) {
                        if (layerZip) {
                            val currentLayers = _state.value?.layers.orEmpty()
                            val zipResult = exportAllLayersToZip(
                                engine = native,
                                layers = currentLayers,
                                projectDir = store.directory(item.id),
                                outputZip = output,
                                revision = requireNotNull(_state.value).revision.toULong(),
                                visibleOnly = visibleOnly,
                                onProgress = { done, total, layerName ->
                                    val fraction = if (total > 0) done.toFloat() / total.toFloat() else 0f
                                    edit { copy(exportProgress = fraction) }
                                    UnlimitedSvgVectorizeHost.update(
                                        subtitle = "Layer $done/$total · $layerName",
                                        tokens = done,
                                        targetTokens = total,
                                    )
                                },
                            )
                            val count = zipResult.getOrThrow()
                            trimmedExportNotice = "Exported $count layers into ZIP archive."
                            """{"format":"zip","layers":$count,"warnings":[]}"""
                        } else if (format == "svg_png" || format == "svg") {
                            val svg = craftCurrentSvg(svgStudio?.processedSvg, svgStudio?.activeLayerSvg)
                            if (format == "svg") native.exportSvgFile(output.absolutePath, svg)
                            else native.exportSvgPngFile(output.absolutePath, svg, maxSide = 2048)
                        } else if (trimTransparent) {
                            val report = native.exportPhotoSnapshot(
                                output.absolutePath, format, options, requireNotNull(_state.value).revision.toULong(),
                                trim = true,
                            )
                            val fitted = Json.parseToJsonElement(report).jsonObject
                            trimmedExportNotice = "Exported artwork at ${fitted["width"]} × ${fitted["height"]} px (canvas unchanged)."
                            report
                        } else {
                            native.export(output.absolutePath, format, options)
                        }
                    }) as? JsonObject
                } else {
                    val owner = requireNotNull(ownedSession)
                    exportOwner = owner
                    val guard = synchronized(owner.publicationLock) {
                        check(owner.current.get() === native && !owner.stopping.get()) { "The video session is closing" }
                        CraftVideoExportGuard.start(native, output.absolutePath, options).also { owner.videoExport.set(it) }
                    }
                    videoGuard = guard
                    // Observe the independently owned native job even after the UI requests
                    // cancellation, until native work is known to have stopped.
                    exportStatusJob = viewModelScope.launch {
                        guard.status.collect { status ->
                            if (status is CraftVideoExportStatus.Waiting)
                                edit { copy(error = "Export status is uncertain; the project and temporary file are being kept: ${status.message}") }
                            else if (status is CraftVideoExportStatus.Running) {
                                edit { copy(error = null, exportProgress = status.progress) }
                            }
                        }
                    }
                    guard.awaitQuiescent()
                    val terminal = when (val status = guard.status.value) {
                        is CraftVideoExportStatus.Finished -> status
                        is CraftVideoExportStatus.Rejected -> error(status.message)
                        CraftVideoExportStatus.CancelledBeforeStart -> error("Export cancelled")
                        else -> error("The export did not complete")
                    }
                    edit { copy(error = null) }
                    val record = terminal.record
                    val failure = (record["result"] as? JsonObject)?.get("error")?.jsonPrimitive?.contentOrNull
                    if (failure != null) error(failure)
                    val offline = record["offlineMedia"] as? JsonArray
                    if (!offline.isNullOrEmpty()) error("Export contains ${offline.size} missing or unreadable media item(s). Relink the media before exporting.")
                    record
                }
                val warnings =
                    (result?.get("warnings") as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        .orEmpty()
                val allNotices = listOfNotNull(trimmedExportNotice) + warnings
                if (allNotices.isNotEmpty()) edit { copy(notice = allNotices.joinToString("\n")) }
                currentCoroutineContext().ensureActive()
                require(output.isFile && output.length() > 0) {
                    "The engine did not produce an export file"
                }
                if (item.photo && (format == "svg" || format == "svg_png")) {
                    checkCraftSvgExport(extension, output.length(), result)
                }
                val publicationRecord =
                    CraftPublicationRecord(
                        item.id,
                        output.name,
                        mime,
                        if (batch != null) "Hearth Photos.zip" else craftExportName(item.title, extension),
                        CraftPublicationPhase.READY,
                    )
                // Once rendering succeeds, retain the output even if recording recovery fails.
                target = null
                retainedOutput = output
                withContext(Dispatchers.IO) { journal.prepare(publicationRecord) }
                _publication.value =
                    CraftPublication(
                        file = output,
                        mime = mime,
                        name = publicationRecord.displayName,
                        record = publicationRecord,
                    )
                record(
                    CraftTracePhase.EXPORTED,
                    details = buildJsonObject { put("format", format) },
                )
                retainedOutput = null
                exportSucceeded = true
            } catch (e: Exception) {
                if (e is CancellationException) {
                    videoGuard?.requestCancel()
                    // A cancellation after journal.prepare can leave a ready render. Restore the
                    // retry action immediately instead of blocking export until the next reopen.
                    if (retainedOutput != null && project?.id == item.id) {
                        withContext(NonCancellable) { runCatching { restorePublication(item) } }
                    }
                    return@launch
                }
                exportFailureMsg = e.message ?: "Export failed"
                edit {
                    copy(error = (e.message ?: "Export failed") +
                        if (retainedOutput != null) ". The rendered file was kept for recovery." else "")
                }
            } finally {
                UnlimitedSvgVectorizeHost.finish(
                    context = getApplication(),
                    completionTitle =
                        when {
                            exportSucceeded -> if (item.photo) "Photo export ready" else "Video export ready"
                            exportFailureMsg != null -> "Export interrupted"
                            else -> null
                        },
                    completionBody =
                        when {
                            exportSucceeded -> "Open Hearth Editor to save “${item.title.ifBlank { "project" }}”."
                            exportFailureMsg != null -> exportFailureMsg?.take(120)
                            else -> null
                        },
                )
                videoGuard?.let { guard ->
                    withContext(NonCancellable) { guard.awaitQuiescent() }
                    exportOwner?.videoExport?.compareAndSet(guard, null)
                }
                exportStatusJob?.cancel()
                target?.delete()
                edit {
                    copy(
                        busy = false,
                        exportActive = false,
                        exportCancelling = false,
                        exportProgress = null,
                    )
                }
            }
        }
    }

    fun published(token: String, uri: Uri?, pickerFailure: String? = null) {
        val pending = _publication.value?.takeIf { it.token == token }
        if (pending == null) {
            if (uri != null) {
                val notice = "The save request was interrupted. Reopen the project to retry; the chosen destination may be empty."
                if (_state.value == null) saved["craftPublicationNotice"] = notice
                else edit { copy(notice = notice) }
            }
            return
        }
        if (uri == null) {
            _publication.value = null
            if (project?.id == pending.record.projectId) {
                retryPublication = pending
                edit {
                    copy(
                        exportRetryAvailable = true,
                        error = pickerFailure,
                        notice = if (pickerFailure == null) "Save cancelled. The rendered export is available to retry or discard."
                            else "The rendered export is available to retry or discard.",
                    )
                }
            }
            return
        }
        val started = synchronized(publicationJournalLock) {
            activePublicationProjects.add(pending.record.projectId)
        }
        if (!started) return
        val owner = ownedSession
        val copyDone = CompletableDeferred<Unit>()
        val registered = owner != null && synchronized(owner.publicationLock) {
            if (owner.stopping.get()) false else {
                owner.publications.add(copyDone)
                true
            }
        }
        if (!registered) {
            synchronized(publicationJournalLock) { activePublicationProjects.remove(pending.record.projectId) }
            return
        }
        _publication.value = null
        val copyJob = viewModelScope.launch {
            var committed = false
            edit {
                copy(
                    busy = true, exportActive = true, exportSaving = true, exportProgress = 0f,
                    exportCancelling = false, exportRetryAvailable = false, error = null, notice = null,
                )
            }
            try {
                withContext(Dispatchers.IO) {
                    publicationJournal(pending.record.projectId).publishExport(
                        pending.record,
                        pending.file,
                        openDestination = { getApplication<Application>().contentResolver.openCraftExportDestination(uri) },
                    ) { fraction ->
                        withContext(Dispatchers.Main) {
                            if (ownedSession === owner) edit { copy(exportProgress = fraction) }
                        }
                    }
                    // The destination closed and the journal cleared. Cancellation while returning
                    // to Main must not report failure or ask the user to duplicate a finished copy.
                    committed = true
                }
            } catch (failure: Exception) {
                if (!committed) {
                    // Resume on Main under NonCancellable too. Returning directly from
                    // an IO dispatch into a cancelled job can drop the retry action.
                    val recovery = withContext(NonCancellable) {
                        withContext(Dispatchers.IO) {
                            runCatching { publicationJournal(pending.record.projectId).inspect() }.getOrNull()
                        }
                    }
                    if (ownedSession === owner) {
                        retryPublication = recovery?.pendingPublication()
                        val message = if (retryPublication != null)
                            "The rendered export is kept. The destination may be incomplete. Choose a new destination to retry."
                        else "Reopen the project to check the export. The destination may be incomplete."
                        edit {
                            copy(
                                exportRetryAvailable = retryPublication != null,
                                error = if (failure is CancellationException) null else failure.message ?: "Could not save the export",
                                notice = message,
                            )
                        }
                        _messages.tryEmit(message)
                    }
                }
            } finally {
                if (ownedSession === owner) {
                    if (committed) {
                        edit { copy(exportRetryAvailable = false, notice = "Export saved") }
                        _messages.tryEmit("Export saved")
                    }
                    edit {
                        copy(
                            busy = false, exportActive = false, exportSaving = false,
                            exportCancelling = false, exportProgress = null,
                        )
                    }
                }
            }
        }
        exportJob = copyJob
        copyJob.invokeOnCompletion {
            synchronized(publicationJournalLock) { activePublicationProjects.remove(pending.record.projectId) }
            copyDone.complete(Unit)
            synchronized(owner!!.publicationLock) { owner.publications.remove(copyDone) }
        }
    }

    fun back() {
        if (openingProject || processingPickerToken != null || _state.value?.busy == true) return
        if (draftCount() != 0) _exit.value = true else leave()
    }

    fun keepEditing() {
        _exit.value = false
    }

    fun discardAndLeave() {
        if (_state.value?.busy == true || _assistantVisible.value) return
        _exit.value = false
        clearWorkspaceDraftAsync()
        project?.let { item ->
            val dir = store.directory(item.id)
            craftDraftPersistScope.launch { CraftSvgTraceStore.clearDraft(dir) }
        }
        finishPhotoPlacement()
        leave()
    }

    private fun leave() {
        closeEngine()
        project = null
        activePhotoDockName = null
        _state.value = null
        saved.remove<String>("craftProject")
        saved.remove<String>("craftPanel")
        saved.remove<String>("craftDock")
        saved.remove<String>("craftSelectedTool")
        refreshLibrary()
    }

    private fun buildPersistableWorkspaceDraft(): CraftPersistedWorkspaceDraft? {
        val currentState = _state.value ?: return null
        if (drafts.isEmpty()) return null
        // Never persist external placed-image drafts (owned by CraftPendingPickerJournal)
        // or base-tracked video drafts (which require live audition receipts / clip bases).
        if (!currentState.photo && hasBaseTrackedDraft()) return null
        if (drafts.values.any { it.id == "hearth.place" }) return null
        val entries =
            drafts.entries.map { (k, edit) ->
                CraftPersistedDraftEntry(
                    key = k,
                    id = edit.id,
                    paramsJson = edit.params.toString(),
                )
            }
        return CraftPersistedWorkspaceDraft(
            revision = currentState.revision,
            panel = currentState.panel.name,
            dockItem = activePhotoDockName,
            selectedTool = currentState.selectedTool,
            parameters = currentState.parameters,
            drafts = entries,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun persistWorkspaceDraftAsync() {
        val item = project ?: return
        val dir = store.directory(item.id)
        val snapshot = buildPersistableWorkspaceDraft()
        craftDraftPersistScope.launch {
            if (snapshot != null) {
                runCatching { CraftWorkspaceDraftStore.save(dir, snapshot) }
            } else {
                runCatching { CraftWorkspaceDraftStore.clear(dir) }
            }
        }
    }

    private fun clearWorkspaceDraftAsync() {
        val item = project ?: return
        val dir = store.directory(item.id)
        craftDraftPersistScope.launch {
            runCatching { CraftWorkspaceDraftStore.clear(dir) }
        }
    }

    private suspend fun restoreWorkspaceDraftOnOpen(item: CraftProject): Boolean {
        val currentState = _state.value ?: return false
        val dir = store.directory(item.id)
        val persisted = withContext(Dispatchers.IO) { CraftWorkspaceDraftStore.load(dir) } ?: return false
        if (persisted.revision != currentState.revision || persisted.drafts.isEmpty()) {
            withContext(Dispatchers.IO) { CraftWorkspaceDraftStore.clear(dir) }
            return false
        }
        val parsedEntries = mutableListOf<Pair<String, CraftEdit>>()
        for (entry in persisted.drafts) {
            if (entry.id == "hearth.place") return false
            val params = parseCraftParameters(entry.paramsJson) ?: continue
            parsedEntries.add(entry.key to CraftEdit(entry.id, params))
        }
        if (parsedEntries.isEmpty()) return false
        drafts.clear()
        undoneDrafts.clear()
        parsedEntries.forEach { (k, v) -> drafts[k] = v }
        val restoredPanel =
            persisted.panel?.let { raw -> CraftPanel.entries.firstOrNull { it.name == raw } }
                ?: currentState.panel
        val restoredDock = persisted.dockItem
        activePhotoDockName = restoredDock
        val secondary =
            buildMap<String, String> {
                drafts.forEach { (k, v) ->
                    if (k.startsWith("fx:")) put(k, v.params.toString())
                }
            }
        val count = draftCount()
        val label = if (count == 1) "1 unsaved edit" else "$count unsaved edits"
        edit {
            copy(
                panel = restoredPanel,
                selectedTool = persisted.selectedTool ?: selectedTool,
                parameters = persisted.parameters.ifEmpty { parameters },
                draftCount = count,
                stagedTools = drafts.values.mapTo(linkedSetOf()) { it.id },
                secondaryDrafts = secondary,
                previewReady = false,
                restoredDockName = restoredDock ?: restoredDockName,
                restoredDockToken =
                    if (!restoredDock.isNullOrBlank()) restoredDockToken + 1 else restoredDockToken,
                notice = "Restored $label from your last session — keep working or tap Apply.",
            )
        }
        preview()
        return true
    }

    fun onHostStarted() = playbackHost.onStart()

    /** Persist on every stop, but keep playback and focus across activity recreation. */
    fun onHostStopped(changingConfigurations: Boolean) {
        playbackHost.onStop(changingConfigurations)
        // Persist ALL active workspace drafts (Draw/Sketch/Pen/Shapes/Text/Heal/Adjust/Filters/Crop)
        // AND any active/paused SVG trace checkpoint to disk immediately when leaving the app.
        val currentState = _state.value
        val curSvg = currentState?.svgStudio
        val item = project
        if (currentState != null) {
            saved["craftPanel"] = currentState.panel.name
            activePhotoDockName?.let { saved["craftDock"] = it }
            currentState.selectedTool?.let { saved["craftSelectedTool"] = it }
        }
        if (item != null) {
            persistWorkspaceDraftAsync()
        }
        if (item != null && curSvg != null) {
            val rawToPersist = if (curSvg.running) svgLatestRawSnapshot else curSvg.rawSvg
            val geom = curSvg.geometryJson
            if (!rawToPersist.isNullOrBlank() && !geom.isNullOrBlank() && (curSvg.running || curSvg.linkedLayerId == null)) {
                val dir = store.directory(item.id)
                val meta =
                    CraftSvgTraceCheckpointMeta(
                        layerId = curSvg.linkedLayerId,
                        layerName = curSvg.linkedLayerName ?: defaultVectorLayerName(curSvg.mode),
                        modeId = curSvg.mode.id,
                        scopeId = curSvg.scope.id,
                        budgetId = curSvg.budget.id,
                        temperature = curSvg.temperature,
                        stripBackground = curSvg.stripBackground,
                        simplifyPaths = curSvg.simplifyPaths,
                        geometryJson = geom,
                        streamedTokens = curSvg.streamedTokens,
                        elementCount = curSvg.elementCount,
                        byteCount = rawToPersist.length,
                        complete = curSvg.complete,
                        stopReason = curSvg.stopReason ?: "user_paused",
                        canContinue = !curSvg.complete,
                        contextUsed = curSvg.contextUsed.coerceAtLeast(curSvg.streamedTokens + 280),
                        contextMax = curSvg.contextMax,
                    )
                val pngSnapshot = svgPreparedPngBytes
                val procSnapshot = curSvg.processedSvg
                craftDraftPersistScope.launch {
                    CraftSvgTraceStore.saveDraft(
                        projectDir = dir,
                        meta = meta,
                        rawSvg = rawToPersist,
                        processedSvg = procSnapshot,
                        inputPngBytes = pngSnapshot,
                    )
                }
            }
            // When NOT actively tracing (where UnlimitedSvgVectorizeService keeps the process alive),
            // trim warm vision projector memory so Android is much less likely to evict our process.
            if (!curSvg.running) {
                UnlimitedSvgLocalRuntime.trimMemory()
            }
        }
        // A resident decision model is hundreds of megabytes; do not hold it in the background.
        photoPanelRanker.context(null)
        timelinePanelRanker.context(null)
        assistantWarmJob?.cancel()
        assistantDecision.release()
        if (gainAuditionJob != null || gainAuditionReceipt != null || audioTrackAuditionReceipt != null || audioFadeAuditionReceipt != null) stopGainAudition()
        if (!playbackHost.canPlay() && playback?.isActive == true) {
            stopPlayback()
            _state.value?.time?.let { seek(it) }
        }
    }

    private fun togglePlayback(explicitSeek: Boolean = false) {
        if (playback?.isActive == true) {
            stopPlayback()
            _state.value?.time?.let { seek(it) }
            return
        }
        val s = _state.value ?: return
        if (!playbackHost.canPlay() || s.busy || s.previewBusy || !s.timelineSeekReady || draftCount() != 0 || s.duration <= 0) return
        val native = engine ?: return
        val session = nativeSessionId ?: return
        val projectId = project?.id ?: return
        val restart = playbackCompletion?.let {
            it.projectId == projectId && it.sessionId == session && it.revision == s.revision && it.time == s.time
        } == true
        var focusOwner: CraftVideoAudioFocus? = null
        val focus = try {
            CraftVideoAudioFocus.acquire(getApplication<Application>()) {
                if (focusOwner != null && playbackFocus === focusOwner && playback?.isActive == true) {
                    stopPlayback()
                    _state.value?.time?.let { seek(it) }
                    edit {
                        copy(notice = when (language) {
                            AppLanguage.EN -> "Playback paused because audio focus changed."
                            AppLanguage.AR -> "تم إيقاف التشغيل مؤقتاً بسبب تغيير تركيز الصوت."
                            AppLanguage.ZH -> "音频焦点已变化，播放已暂停。"
                        })
                    }
                }
            }
        } catch (_: RuntimeException) {
            null
        }
        if (focus == null) {
            edit {
                copy(error = when (language) {
                    AppLanguage.EN -> "Audio is unavailable. Try playing again."
                    AppLanguage.AR -> "الصوت غير متاح. حاول التشغيل مرة أخرى."
                    AppLanguage.ZH -> "音频不可用。请重试播放。"
                })
            }
            return
        }
        focusOwner = focus
        playbackFocus = focus
        playbackCompletion = null
        edit { copy(playing = true, timelineSeekReady = false, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val ownJob = currentCoroutineContext()[Job]
            var completed = false
            var failed = false
            try {
                val started = android.os.SystemClock.elapsedRealtime()
                var delivered = 0
                playCraft(
                    native,
                    playbackStartTick(s.time, s.duration, s.videoTransitionContext?.ticksPerFrame, restart, explicitSeek),
                    s.duration,
                    s.sampleRate,
                    s.videoTransitionContext?.ticksPerFrame,
                    replay = playbackCache(session, s),
                ) { time, bitmap ->
                    delivered++
                    edit { copy(time = time, image = bitmap.asImageBitmap()) }
                }
                if (BuildConfig.DEBUG) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - started
                    android.util.Log.d("CraftTiming", "playback ms=$elapsed frames=$delivered")
                }
                completed = true
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    failed = true
                    edit { copy(error = e.message ?: "Playback failed") }
                }
            } finally {
                if (playbackFocus === focus) releasePlaybackFocus()
                if (playback === ownJob && engine === native && nativeSessionId == session && project?.id == projectId) {
                    playback = null
                    edit { copy(playing = false) }
                    if (currentCoroutineContext().isActive && (completed || failed)) {
                        val lastTick = (s.duration - 1).coerceAtLeast(0)
                        val frame = s.videoTransitionContext?.ticksPerFrame?.takeIf { it > 0 }
                        val finalFrame = if (frame == null) lastTick else lastTick / frame * frame
                        seek(
                            if (completed) finalFrame else (_state.value?.time ?: s.time),
                            preserveError = failed,
                            completion = if (completed) PlaybackCompletion(projectId, session, s.revision, finalFrame) else null,
                        )
                    }
                }
            }
        }
        playback = job
        job.start()
    }

    private fun stopPlayback() {
        playbackCompletion = null
        playback?.cancel()
        playback = null
        releasePlaybackFocus()
        edit { copy(playing = false) }
    }

    private fun releasePlaybackFocus() {
        val focus = playbackFocus
        playbackFocus = null
        focus?.close()
    }

    private fun closeEngine() {
        replayFrames = null
        projectEditJob?.cancel()
        projectEditJob = null
        clearVideoCopy()
        _batchPicker.value = null
        workshop.close()
        photoPanelRanker.context(null)
        timelinePanelRanker.context(null)
        cancelTimelineStrips()
        cancelThumbnails()
        cancelPhotoCropView()
        svgStreamJob?.cancel()
        svgStreamJob = null
        svgPreviewJob?.cancel()
        svgPreviewJob = null
        svgStopKeepFlag.set(false)
        svgPreparedPngBytes = null
        svgBeforeLayerBitmap = null
        svgLatestRawSnapshot = null
        svgLastCheckpointPersistMs = 0L
        UnlimitedSvgVectorizeHost.finish(getApplication())
        stopPlayback()
        cancelPreviewWork()
        exportJob?.cancel()
        generation++
        drafts.clear()
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        videoParameterDrafts.clear()
        videoDraftBase = null
        transitionDraftBase = null
        frameHoldDraftBase = null
        trimDraftBase = null
        slipDraftBase = null
        rollDraftBase = null
        moveDraftBase = null
        videoDuplicateDraftBase = null
        gainDraftBase = null
        audioTrackDraftBase = null
        audioFadeDraftBase = null
        stopGainAudition()
        photoDecontaminateDraftBase = null
        photoLayerDraftBase = null
        photoRenameDraftBase = null
        photoDuplicateDraftBase = null
        photoDeleteDraftBase = null
        photoTranslateDraftBase = null
        photoMaskDraftBase = null
        photoMaskPropertiesDraftBase = null
        flipDraftBase = null
        effectRemovalDraftBase = null
        clearDraftBase = null
        speedDraftBase = null
        transitionRemovalDraftBase = null
        clipToggleDraftBase = null
        clipUnlinkDraftBase = null
        clipFitDraftBase = null
        clipRenameDraftBase = null
        videoCropDraftBase = null
        videoCropDraft = null
        videoGradeDraftBase = null
        videoGradeDraft = null
        gradientDraftBase = null
        photoFillDraftBase = null
        selectionDraftBase = null
        videoTitleDraftBase = null
        videoTitleDraft = null
        retryPublication = null
        _publication.value = null
        val lease = projectLease
        projectLease = null
        ownedSession?.let { owner ->
            val id = owner.traceProjectId
            val writer = owner.traceWriter
            if (id != null && writer != null) {
                trace.detach(id, writer)
                owner.traceRetirement = writer.retire()
            }
        }
        if (lease != null) {
            lease.retire().invokeOnCompletion { failure ->
                if (failure != null) _messages.tryEmit("The previous project remains locked because its session could not close safely.")
            }
        } else engine?.close()
        ownedSession = null
        engine = null
        nativeSessionId = null
    }

    private suspend fun acquireProjectOwnership(item: CraftProject, importing: Boolean): OwnedSession {
        check(projectLease == null && engine == null)
        val canonical = withContext(Dispatchers.IO) { store.directory(item.id).canonicalPath }
        val lease = CraftProjectOwnership.acquire(canonical)
        val owner = OwnedSession()
        projectLease = lease
        ownedSession = owner
        if (!importing) owner.importing.complete(Unit)
        lease.bindTeardown(
            stop = {
                val export = synchronized(owner.publicationLock) {
                    owner.stopping.set(true)
                    owner.videoExport.get()
                }
                if (export != null) export.requestCancel() else owner.current.get()?.close()
            },
            await = {
                owner.importing.await()
                if (owner.waitForViewModel.get()) owner.viewModelDrained.await()
                synchronized(owner.publicationLock) { owner.publications.toList() }.forEach { it.await() }
                owner.videoExport.get()?.awaitQuiescent()
                try {
                    (owner.traceRetirement ?: owner.traceWriter?.retire())?.await()
                } catch (failure: Exception) {
                    // The writer reports its failure through its incident callback before
                    // completing exceptionally; do not create a duplicate record here.
                    _messages.tryEmit("The local editing record could not be fully saved: ${failure.message}")
                }
                synchronized(owner.publicationLock) { owner.incidentJobs.toList() }.forEach { it.join() }
                val overflow = owner.incidentOverflow.getAndSet(0)
                if (overflow > 0) {
                    val id = owner.traceProjectId
                    val directory = owner.traceDirectory
                    if (id != null && directory != null) {
                        val result = CraftTraceIncidentStore.shared.record(id, directory, "$overflow additional trace warnings were coalesced")
                        if (result is CraftTraceIncidentWrite.Unrecorded)
                            _messages.tryEmit("The trace warning summary could not be recorded: ${result.reason}")
                    }
                }
                owner.constructed.await()?.closeAndAwait()
            },
        )
        if (!importing) {
            try {
                attachProjectTrace(item)
            } catch (failure: Throwable) {
                owner.constructed.complete(null)
                closeEngine()
                throw failure
            }
        }
        return owner
    }

    /** Fresh imports must initialize their empty folder before the trace file is created. */
    private fun attachProjectTrace(item: CraftProject) {
        val owner = requireNotNull(ownedSession)
        val directory = store.directory(item.id)
        val writer = CraftProjectTraceWriter.open(directory) { message -> recordTraceIncident(owner, item.id, directory, message) }
        owner.traceProjectId = item.id
        owner.traceWriter = writer
        owner.traceDirectory = directory
        trace.attach(item.id, writer)
    }

    private fun recordTraceIncident(owner: OwnedSession, id: String, directory: File, message: String) {
        _messages.tryEmit(message)
        val job = synchronized(owner.publicationLock) {
            val incidentMessage = if (owner.incidentJobs.size >= 8) {
                owner.incidentOverflow.incrementAndGet()
                if (owner.incidentOverflowReported.compareAndSet(false, true))
                    "Additional trace warnings were coalesced while incident storage was busy"
                else null
            } else message
            if (incidentMessage == null) null else {
                craftTraceIncidentScope.launch(start = CoroutineStart.LAZY) {
                    when (val result = CraftTraceIncidentStore.shared.record(id, directory, incidentMessage)) {
                        is CraftTraceIncidentWrite.Persisted -> Unit
                        is CraftTraceIncidentWrite.InMemory -> _messages.tryEmit("Trace warning retained in memory only: ${result.reason}")
                        is CraftTraceIncidentWrite.Unrecorded -> _messages.tryEmit("Trace warning could not be recorded: ${result.reason}")
                    }
                }.also { owner.incidentJobs.add(it) }
            }
        }
        job?.invokeOnCompletion { synchronized(owner.publicationLock) { owner.incidentJobs.remove(job) } }
        job?.start()
    }

    private suspend fun loadTraceIncidents(item: CraftProject) {
        val report = withContext(Dispatchers.IO) { CraftTraceIncidentStore.shared.inspect(item.id, store.directory(item.id)) }
        if (report.incidents.isEmpty() && report.problems.isEmpty() && !report.moreOnDisk) return
        val latest = report.incidents.lastOrNull()?.message ?: report.problems.firstOrNull() ?: "More records are available"
        edit { copy(notice = listOfNotNull(notice, "Local editing record warning: $latest").joinToString("\n")) }
    }

    /** Bind teardown before construction so cancellation cannot release a still-creating engine. */
    private suspend fun constructOwnedEngine(item: CraftProject) {
        val lease = requireNotNull(projectLease)
        val owner = requireNotNull(ownedSession)
        try {
            val created = withContext(NonCancellable + Dispatchers.Default) {
                var result: CraftEngine? = null
                try {
                    if (item.photo) ensurePhotoFontsRegistered()
                    val native = CraftEngine(item.photo, store.directory(item.id).absolutePath)
                    result = native
                    owner.current.set(native)
                    if (owner.stopping.get() && owner.videoExport.get() == null) native.close()
                    native
                } finally {
                    owner.constructed.complete(result)
                }
            }
            currentCoroutineContext().ensureActive()
            check(projectLease === lease && !owner.stopping.get()) { "The project session was closed" }
            engine = created
        } catch (failure: Throwable) {
            owner.constructed.complete(null)
            lease.retire()
            if (projectLease === lease) projectLease = null
            throw failure
        }
    }

    // ---- Photo lane A: adjust and crop ----
    private data class PhotoCropViewRequest(
        val projectId: String,
        val revision: String,
        val view: PhotoCropView,
        val edits: List<CraftEdit>,
    )

    private var cropViewRequest: PhotoCropViewRequest? = null
    private var cropViewJob: Job? = null
    private var cropViewToken: CraftPreviewCancellation? = null

    private fun photoLaneAAction(action: PhotoLaneAAction) {
        val state = _state.value ?: return
        if (!state.photo || state.busy) return
        if (action == PhotoLaneAAction.ResetAdjust) {
            replacePhotoLaneDrafts(::isPhotoAdjustment, emptyList())
            return
        }
        if (action is PhotoLaneAAction.Auto) {
            if (photoLaneABlockedReason(state, geometry = false) != null) return
            val edits = if (action.on) photoAutoCommands.map { CraftEdit(it) } else emptyList()
            if (!photoLaneToolsAvailable(state, edits)) return
            replacePhotoLaneDrafts({ it.substringBefore(':') in photoAutoCommands }, edits)
            return
        }
        if (state.panel != CraftPanel.CROP || state.selectedTool != PHOTO_CROP_COMMAND ||
            photoLaneABlockedReason(state, geometry = true) != null || state.width <= 0 || state.height <= 0
        ) return
        val geometry = state.photoLiveGeometry()
        if (action == PhotoLaneAAction.CropView) {
            renderPhotoCropView(state, geometry)
            return
        }
        val next = when (action) {
            is PhotoLaneAAction.Rotate -> geometry.turnedQuarter(action.clockwise, state.width, state.height)
            is PhotoLaneAAction.Flip -> geometry.mirrored(action.horizontal, state.width, state.height)
            is PhotoLaneAAction.Straighten -> geometry.leveled(action.degrees, state.width, state.height)
            is PhotoLaneAAction.Aspect -> geometry.withAspect(action.aspect, state.width, state.height)
            is PhotoLaneAAction.Frame -> geometry.withFrame(action.frame, state.width, state.height)
            PhotoLaneAAction.ResetGeometry -> PhotoGeometry(revision = state.revision)
            else -> return
        }
        if (next == geometry) return
        val edits = photoGeometryCommands(next, state.width, state.height).map { (id, params) -> CraftEdit(id, params) }
        if (!photoLaneToolsAvailable(state, edits)) {
            edit { copy(error = aiText(language, "This crop change is unavailable.", "تغيير القص هذا غير متاح.", "此裁剪更改不可用。")) }
            return
        }
        replacePhotoLaneDrafts({ it.substringBefore(':') in photoGeometryCommandIds }, edits, next)
    }

    private fun photoLaneToolsAvailable(state: CraftWorkspaceState, edits: List<CraftEdit>): Boolean =
        edits.all { edit -> state.tools.any { it.id == edit.id && it.enabled && it.previewable } }

    private fun replacePhotoLaneDrafts(
        owns: (String) -> Boolean,
        edits: List<CraftEdit>,
        geometry: PhotoGeometry? = null,
    ) {
        val next = linkedMapOf<String, CraftEdit>()
        val first = drafts.keys.firstOrNull(owns)
        drafts.forEach { (key, edit) ->
            if (key == first) edits.forEach { next[it.id] = it }
            if (!owns(key)) next[key] = edit
        }
        if (first == null) edits.forEach { next[it.id] = it }
        val changed = drafts.toList() != next.toList()
        drafts.clear()
        drafts.putAll(next)
        edit {
            copy(
                parameters = parameters.filterKeys { !owns(it) } + edits.associate { it.id to it.params.toString() },
                photoLaneA = if (geometry == null) photoLaneA else (photoLaneA ?: PhotoLaneAState()).copy(geometry = geometry),
                draftCount = draftCount(),
                previewReady = previewReady && !changed,
                error = null,
            )
        }
        if (!changed) return
        edits.forEach { record(CraftTracePhase.DRAFT_CHANGED, it.id, it.params) }
        if (drafts.isEmpty()) restorePhotoPreview() else preview()
    }

    private fun cancelPhotoCropView() {
        cropViewToken?.cancel()
        cropViewJob?.cancel()
        cropViewRequest = null
    }

    private fun renderPhotoCropView(state: CraftWorkspaceState, geometry: PhotoGeometry) {
        val native = engine ?: return
        val cropId = drafts.keys.firstOrNull { it in photoGeometryCommandIds }
        val orientation = photoGeometryViewCommands(geometry).map { (id, params) -> CraftEdit(id, params) }
        val frameEdits = buildList {
            drafts.forEach { (key, edit) ->
                if (key == cropId) addAll(orientation)
                if (key.substringBefore(':') !in photoGeometryCommandIds) add(edit)
            }
            if (cropId == null) addAll(orientation)
        }
        val request = PhotoCropViewRequest(state.projectId, state.revision, geometry.view, frameEdits)
        if (cropViewRequest == request) return
        cancelPhotoCropView()
        cropViewRequest = request
        fun show(frame: androidx.compose.ui.graphics.ImageBitmap) {
            edit {
                val lane = photoLaneA ?: PhotoLaneAState(geometry)
                copy(photoLaneA = lane.copy(frame = frame, frameView = request.view, frameRevision = request.revision))
            }
        }
        val cached = state.committedImage?.takeIf { frameEdits.isEmpty() && state.committedFrameRevision == state.revision }
        if (cached != null) {
            show(cached)
            return
        }
        cropViewJob = viewModelScope.launch {
            delay(40)
            val token = CraftPreviewCancellation()
            cropViewToken = token
            try {
                val bitmap = if (frameEdits.isEmpty()) native.frame(0, 720)
                    else native.preview(frameEdits, request.revision.toULong(), 0, 720, token)
                val current = _state.value
                if (cropViewRequest === request && engine === native && current?.projectId == request.projectId &&
                    current.revision == request.revision && current.selectedTool == PHOTO_CROP_COMMAND
                ) show(bitmap.asImageBitmap())
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                if (cropViewRequest === request) cropViewRequest = null
            } finally {
                if (cropViewToken === token) cropViewToken = null
                token.close()
            }
        }
    }
    // ---- end of photo lane A ----

    private fun ensurePhotoFontsRegistered() {
        if (!craftPhotoFontsRegistered.compareAndSet(false, true)) return
        runCatching {
            val app = getApplication<Application>()
            val bundledDir = File(app.filesDir, "fonts/bundled").apply { mkdirs() }
            val importedDir = File(app.filesDir, "fonts/imported").apply { mkdirs() }
            val assetNames = app.assets.list("fonts").orEmpty()
            for (name in assetNames) {
                val lower = name.lowercase()
                if (!lower.endsWith(".ttf") && !lower.endsWith(".otf") && !lower.endsWith(".ttc")) continue
                val dest = File(bundledDir, name)
                if (!dest.isFile || dest.length() == 0L) {
                    app.assets.open("fonts/$name").use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            CraftEngine.registerFontDir(bundledDir.absolutePath)
            CraftEngine.registerFontDir(importedDir.absolutePath)
        }.onFailure {
            craftPhotoFontsRegistered.set(false)
        }
    }

    private fun loadFonts() {
        val native = engine ?: return
        if (_state.value?.photo != true) return
        viewModelScope.launch {
            val families = withContext(Dispatchers.IO) {
                ensurePhotoFontsRegistered()
                runCatching {
                    val raw = native.execute("type.fonts", "{}")
                    val obj = Json.parseToJsonElement(raw).jsonObject
                    (obj["families"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(String::isNotBlank) }
                        ?.distinct()
                        ?.sortedWith(String.CASE_INSENSITIVE_ORDER)
                        .orEmpty()
                }.getOrDefault(emptyList())
            }
            if (engine === native) edit { copy(availableFonts = families) }
        }
    }

    private fun loadBrushPresets() {
        val native = engine ?: return
        if (_state.value?.photo != true) return
        viewModelScope.launch {
            val presets = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = native.execute("brush.presets.list", """{"full":false}""")
                    val obj = Json.parseToJsonElement(raw).jsonObject
                    val arr = obj["presets"] as? JsonArray ?: return@runCatching emptyList()
                    val custom = mutableListOf<String>()
                    val builtin = mutableListOf<String>()
                    for (entry in arr) {
                        val item = entry as? JsonObject ?: continue
                        val name = (item["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank) ?: continue
                        val isBuiltin = (item["builtin"] as? JsonPrimitive)?.booleanOrNull == true
                        if (isBuiltin) builtin.add(name) else custom.add(name)
                    }
                    (custom + builtin).distinct()
                }.getOrDefault(emptyList())
            }
            if (engine === native) edit { copy(brushPresets = presets) }
        }
    }

    private fun stageSecondary(key: String, id: String, json: String) {
        if (_state.value?.busy == true || _state.value?.photo != true) return
        val params = parseCraftParameters(json) ?: return invalidatePreview()
        stopPlayback()
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        drafts[key] = CraftEdit(id, params)
        edit { copy(draftCount = draftCount(), previewReady = false, error = null) }
        record(CraftTracePhase.DRAFT_CHANGED, id, params)
        preview()
    }

    private fun removeSecondary(key: String) {
        if (_state.value?.busy == true || _state.value?.photo != true) return
        if (drafts.remove(key) == null) return
        undoneDrafts.clear()
        lastGestureDraftKeys = emptyList()
        cancelPreviewWork()
        generation++
        edit { copy(draftCount = draftCount(), previewReady = false, previewBusy = false, error = null) }
        if (drafts.isEmpty()) restorePhotoPreview() else preview()
    }

    /** Sample an exact pixel color natively via PhotoCraft's `document.sampleColor`. */
    private fun sampleCanvasColor(request: CraftAction.SampleColor) {
        val native = engine ?: return
        val s = _state.value ?: return
        if (!s.photo || s.busy) return
        viewModelScope.launch {
            val hex = withContext(Dispatchers.IO) {
                runCatching {
                    val payload = buildJsonObject {
                        put("x", request.x)
                        put("y", request.y)
                        put("size", 3)
                        put("sampleLayer", "all")
                    }.toString()
                    val resp = native.execute("document.sampleColor", payload)
                    val arr = Json.parseToJsonElement(resp).jsonArray
                    val r = ((arr.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
                    val g = ((arr.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
                    val b = ((arr.getOrNull(2)?.jsonPrimitive?.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
                    String.format(java.util.Locale.US, "#%02x%02x%02x", r, g, b)
                }.getOrNull()
            } ?: return@launch
            if (engine !== native) return@launch
            edit { copy(sampledColorHex = hex, notice = "Picked $hex") }
            when (request.targetToolId) {
                "fx:type_style" -> {
                    val existing = drafts["fx:type_style"]?.params?.toMutableMap() ?: mutableMapOf()
                    existing["color"] = JsonPrimitive(hex)
                    stageSecondary("fx:type_style", "type.setStyle", JsonObject(existing).toString())
                }
                "fx:shape_edit" -> {
                    val existing = drafts["fx:shape_edit"]?.params?.toMutableMap() ?: mutableMapOf()
                    if (request.colorField == "fill") {
                        existing["fill"] = JsonPrimitive(hex)
                    } else {
                        val curW = ((existing["stroke"] as? JsonObject)?.get("width") as? JsonPrimitive)?.intOrNull
                            ?: _state.value?.activeShapeInfo?.strokeWidth?.toInt()?.coerceAtLeast(4)
                            ?: 6
                        existing["stroke"] = buildJsonObject {
                            put("width", curW.coerceAtLeast(4))
                            put("color", hex)
                        }
                    }
                    stageSecondary("fx:shape_edit", "shape.edit", JsonObject(existing).toString())
                }
                else -> {
                    val cur = _state.value?.parameters?.get(request.targetToolId)?.let(::parseCraftParameters)?.toMutableMap()
                        ?: mutableMapOf()
                    cur[request.colorField] = JsonPrimitive(hex)
                    if (request.targetToolId == "shape.create" && request.colorField == "strokeColor") {
                        val w = (cur["strokeWidth"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                        if (w < 1.0) cur["strokeWidth"] = JsonPrimitive(6)
                    }
                    action(CraftAction.Parameters(request.targetToolId, JsonObject(cur).toString()))
                }
            }
        }
    }

    private fun parseColorToHex(el: JsonElement?): String? {
        if (el == null || el is JsonNull) return null
        if (el is JsonPrimitive && el.isString) {
            val s = el.content.trim()
            if (s.matches(Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"))) return s.take(7).lowercase()
        }
        if (el is JsonArray && el.size >= 3) {
            val r = ((el[0].jsonPrimitive.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
            val g = ((el[1].jsonPrimitive.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
            val b = ((el[2].jsonPrimitive.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0) * 255.0).toInt()
            return String.format(java.util.Locale.US, "#%02x%02x%02x", r, g, b)
        }
        if (el is JsonObject) {
            el["solid"]?.let { return parseColorToHex(it) }
            el["color"]?.let { return parseColorToHex(it) }
            val r = el["r"]?.jsonPrimitive?.doubleOrNull
            val g = el["g"]?.jsonPrimitive?.doubleOrNull
            val b = el["b"]?.jsonPrimitive?.doubleOrNull
            if (r != null && g != null && b != null) {
                return String.format(
                    java.util.Locale.US,
                    "#%02x%02x%02x",
                    (r.coerceIn(0.0, 1.0) * 255.0).toInt(),
                    (g.coerceIn(0.0, 1.0) * 255.0).toInt(),
                    (b.coerceIn(0.0, 1.0) * 255.0).toInt(),
                )
            }
        }
        return null
    }

    private fun parseActiveTypeInfo(layerId: String, raw: String): CraftActiveTypeInfo? {
        val obj = Json.parseToJsonElement(raw).jsonObject
        val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: return null
        val firstRun = (obj["runs"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("style")?.jsonObject
        val firstPara = (obj["paragraphs"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("style")?.jsonObject
        val font = firstRun?.get("font_family")?.jsonPrimitive?.contentOrNull
            ?: firstRun?.get("fontFamily")?.jsonPrimitive?.contentOrNull
            ?: "Amiri"
        val size = (firstRun?.get("size_pt")?.jsonPrimitive?.doubleOrNull
            ?: firstRun?.get("sizePt")?.jsonPrimitive?.doubleOrNull
            ?: 64.0).toFloat()
        val color = parseColorToHex(firstRun?.get("color")) ?: "#ffffff"
        val align = firstPara?.get("align")?.jsonPrimitive?.contentOrNull?.lowercase() ?: "center"
        val direction = firstPara?.get("direction")?.jsonPrimitive?.contentOrNull?.lowercase() ?: "auto"
        val fauxBold = firstRun?.get("faux_bold")?.jsonPrimitive?.booleanOrNull == true
        val fauxItalic = firstRun?.get("faux_italic")?.jsonPrimitive?.booleanOrNull == true
        val underline = firstRun?.get("underline")?.jsonPrimitive?.booleanOrNull == true
        val strikethrough = firstRun?.get("strikethrough")?.jsonPrimitive?.booleanOrNull == true
        val tracking = (firstRun?.get("tracking")?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat()
        val leading = firstRun?.get("leading")?.jsonPrimitive?.doubleOrNull?.toFloat()
        return CraftActiveTypeInfo(
            layerId = layerId,
            text = text,
            font = font,
            size = size,
            color = color,
            align = align,
            direction = direction,
            fauxBold = fauxBold,
            fauxItalic = fauxItalic,
            underline = underline,
            strikethrough = strikethrough,
            tracking = tracking,
            leading = leading,
        )
    }

    private fun parseActiveShapeInfo(layerId: String, raw: String): CraftActiveShapeInfo? {
        val obj = Json.parseToJsonElement(raw).jsonObject
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "rect"
        val fillHex = parseColorToHex(obj["fill"])
        val strokeObj = obj["stroke"] as? JsonObject
        val strokeHex = parseColorToHex(strokeObj?.get("fill") ?: strokeObj?.get("color"))
        val strokeWidth = (strokeObj?.get("width")?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat()
        val live = obj["live"] as? JsonObject
        val radii = (live?.get("radii") as? JsonArray)?.firstOrNull()?.jsonPrimitive?.doubleOrNull
            ?: live?.get("cornerRadius")?.jsonPrimitive?.doubleOrNull
            ?: live?.get("corner_radius")?.jsonPrimitive?.doubleOrNull
            ?: 0.0
        val sides = live?.get("sides")?.jsonPrimitive?.intOrNull ?: 5
        val starRatio = (live?.get("starRatio")?.jsonPrimitive?.doubleOrNull
            ?: live?.get("star_ratio")?.jsonPrimitive?.doubleOrNull
            ?: 0.48).toFloat()
        return CraftActiveShapeInfo(
            layerId = layerId,
            kind = kind,
            fillHex = fillHex,
            strokeHex = strokeHex,
            strokeWidth = strokeWidth,
            cornerRadius = radii.toFloat(),
            sides = sides.coerceIn(3, 24),
            starRatio = starRatio.coerceIn(0.1f, 1f),
        )
    }

    fun auxPickerDone(kind: CraftAuxiliaryImport, uri: Uri?) {
        _auxPicker.value = null
        if (uri == null) return
        val native = engine ?: return
        if (_state.value?.photo != true) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val rawName = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported"
            val safeName = rawName.replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF ]"), "_").trim().ifEmpty { "imported" }
            val baseName = safeName.substringBeforeLast('.', safeName).ifBlank { "Custom" }

            when (kind) {
                CraftAuxiliaryImport.SVG -> reviewImportedSvg(native, app, uri)
                CraftAuxiliaryImport.FONT -> {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val ext = safeName.substringAfterLast('.', "").lowercase()
                            val finalName = if (ext in setOf("ttf", "otf", "ttc")) safeName else "$safeName.ttf"
                            val importedDir = File(app.filesDir, "fonts/imported").apply { mkdirs() }
                            val dest = File(importedDir, finalName)
                            val maxBytes = 32L * 1024L * 1024L
                            app.contentResolver.openInputStream(uri)?.use { input ->
                                dest.outputStream().use { out ->
                                    val buf = ByteArray(16384)
                                    var total = 0L
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        total += n
                                        if (total > maxBytes) error("Font file exceeds 32 MB limit")
                                        out.write(buf, 0, n)
                                    }
                                }
                            } ?: error("Could not read font file")
                            CraftEngine.registerFontFile(dest.absolutePath)
                        }
                    }
                    result.onSuccess { addedFamilies ->
                        loadFonts()
                        val chosen = addedFamilies.firstOrNull()
                        if (chosen != null) {
                            val curType = _state.value?.parameters?.get("type.create")?.let(::parseCraftParameters)?.toMutableMap() ?: mutableMapOf()
                            curType["font"] = JsonPrimitive(chosen)
                            action(CraftAction.Parameters("type.create", JsonObject(curType).toString()))
                            edit { copy(notice = "Imported font: $chosen", error = null) }
                        } else {
                            edit { copy(notice = "Font registered ($safeName)", error = null) }
                        }
                    }.onFailure { err ->
                        edit { copy(error = err.message ?: "Could not import font file") }
                    }
                }

                CraftAuxiliaryImport.BRUSH_IMAGE -> {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val bytes = readBoundedUriBytes(app, uri, 16 * 1024 * 1024)
                            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                            val payload = buildJsonObject {
                                put("data", b64)
                                put("fileName", safeName)
                                put("name", baseName)
                                put("select", true)
                            }.toString()
                            val resp = native.execute("brush.presets.importImage", payload)
                            val obj = Json.parseToJsonElement(resp).jsonObject
                            (obj["name"] as? JsonPrimitive)?.content ?: baseName
                        }
                    }
                    result.onSuccess { presetName ->
                        loadBrushPresets()
                        val curPaint = _state.value?.parameters?.get("paint.stroke")?.let(::parseCraftParameters)?.toMutableMap() ?: mutableMapOf()
                        curPaint["preset"] = JsonPrimitive(presetName)
                        curPaint.remove("brush")
                        edit {
                            copy(
                                parameters = parameters + ("paint.stroke" to JsonObject(curPaint).toString()),
                                notice = "Imported brush stamp: $presetName",
                                error = null,
                            )
                        }
                    }.onFailure { err ->
                        edit { copy(error = err.message ?: "Could not import brush stamp image") }
                    }
                }

                CraftAuxiliaryImport.BRUSH_ABR -> {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val bytes = readBoundedUriBytes(app, uri, 32 * 1024 * 1024)
                            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                            val payload = buildJsonObject {
                                put("data", b64)
                                put("group", baseName)
                                put("select", true)
                            }.toString()
                            val resp = native.execute("brush.presets.importAbr", payload)
                            val obj = Json.parseToJsonElement(resp).jsonObject
                            (obj["imported"] as? JsonPrimitive)?.intOrNull ?: 1
                        }
                    }
                    result.onSuccess { count ->
                        loadBrushPresets()
                        edit { copy(notice = "Imported $count brush preset(s) from $baseName", error = null) }
                    }.onFailure { err ->
                        edit { copy(error = err.message ?: "Could not import .ABR brush pack") }
                    }
                }
            }
        }
    }

    private suspend fun reviewImportedSvg(native: CraftEngine, app: Application, uri: Uri) {
        val state = _state.value ?: return
        if (engine !== native || state.busy || state.draftCount != 0 || state.svgStudio.running ||
            !state.svgStudio.processedSvg.isNullOrBlank()) return
        val original = state.committedImage ?: return
        edit { copy(busy = true, error = null, notice = null) }
        try {
            val raw = withContext(Dispatchers.IO) {
                readCraftSvg(readBoundedUriBytes(app, uri, 8 * 1024 * 1024))
            }
            // Artwork from disk is already in document coordinates. Never unpad it as model output.
            val result = withContext(Dispatchers.Default) {
                CraftEngine.processSvg(raw, "", false, false, 0, false)
            }
            require(result.complete && result.elementCount > 0u) { "No complete vector artwork in this file." }
            val report = withContext(Dispatchers.Default) { CraftEngine.inspectSvgEditability(result.svg) }
            val preview = native.previewSvgOverlay(result.svg, "", maxSide = 1080, isolated = true)
            if (engine !== native || _state.value?.revision != state.revision) return
            svgPreparedPngBytes = null
            svgBeforeLayerBitmap = original
            edit {
                copy(
                    draftBeforeImage = original,
                    image = preview.asImageBitmap(),
                    svgStudio = svgStudio.copy(
                        rawSvg = raw, processedSvg = result.svg, geometryJson = "",
                        elementCount = result.elementCount.toInt(), byteCount = result.byteCount.toInt(),
                        stripBackground = false, simplifyPaths = false, isolatedGridPreview = true,
                        complete = true, stopReason = "import", canContinue = false, streamedTokens = 0,
                        linkedLayerId = null, linkedLayerName = null, linkedLayerPreexisting = false,
                        recoveredFromDraft = false, selectedSwatchHex = null,
                        palette = parseSvgPaletteJson(result.paletteJson),
                        editabilityEditableShapes = report.editableShapes.toInt(),
                        editabilityRasterizedLayers = report.rasterizedLayers.toInt(),
                        editabilityGroupCount = report.groupCount.toInt(), editabilityWarnings = report.warnings,
                        openPanelToken = svgStudio.openPanelToken + 1,
                    ),
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (engine === native) edit { copy(error = e.message ?: "Could not open SVG.") }
        } finally {
            if (engine === native) edit { copy(busy = false) }
        }
    }

    private fun readBoundedUriBytes(app: Application, uri: Uri, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        app.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(16384)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) error("File exceeds ${maxBytes / (1024 * 1024)} MB limit")
                out.write(buf, 0, n)
            }
        } ?: error("Could not open selected file")
        return out.toByteArray()
    }

    private fun requireEngine() = requireNotNull(engine) { "The Craft engine is not open" }

    private fun record(
        phase: CraftTracePhase,
        command: String? = null,
        details: JsonObject = buildJsonObject {},
    ) {
        project?.let { trace.record(it, _state.value?.revision ?: "0", phase, command, details) }
    }

    private fun recordAssistant(phase: CraftTracePhase, candidateId: String?) {
        project?.let {
            trace.record(it, _state.value?.revision ?: "0", phase,
                details = buildJsonObject { if (candidateId != null) put("candidate", candidateId) },
                origin = CraftTraceOrigin.ASSISTANT)
        }
    }

    private fun recordPanelSuggestion(basis: CraftPanelOfferBasis<*>, source: String, outcome: String) {
        val item = project?.takeIf { it.id == basis.projectId } ?: return
        trace.record(item, basis.revision, CraftTracePhase.PANEL_SUGGESTION, details = buildJsonObject {
            put("source", source)
            put("outcome", outcome)
            putJsonArray("panels") { basis.candidates.forEach { add(it.id) } }
        }, origin = if (source == "d3" || source == "gemma2") CraftTraceOrigin.ASSISTANT else CraftTraceOrigin.USER)
    }

    private fun edit(block: CraftWorkspaceState.() -> CraftWorkspaceState) {
        _state.update { state ->
            state
                ?.block()
                ?.copy(
                    videoParameterDrafts = videoParameterDrafts.toMap(),
                    videoCropDraft = videoCropDraft,
                    videoGradeDraft = videoGradeDraft,
                    videoDuplicateDraft = videoDuplicateDraftBase != null,
                    gainAuditionExperimentalAvailable = CRAFT_GAIN_AUDITION_EXPERIMENTAL_AVAILABLE,
                    gainAuditionReviewed = if (audioFadeDraftBase != null) audioFadeAuditionReceipt != null
                        else if (audioTrackDraftBase != null) audioTrackAuditionReceipt != null
                        else gainAuditionReceipt != null,
                    videoTitleDraft = videoTitleDraft,
                    canUndoDraft = drafts.isNotEmpty(),
                    canRedoDraft = undoneDrafts.isNotEmpty(),
                    secondaryDrafts = drafts.filterKeys { it.startsWith("fx:") }.mapValues { it.value.params.toString() },
                    stagedTools = drafts.values.mapNotNull {
                        if (it.id == "hearth.photo.intensity") it.params["id"]?.jsonPrimitive?.contentOrNull
                        else it.id.takeUnless { id -> id == "edit.fade" || id == "layer.new.layer" }
                    }.toSet(),
                    canvasGeometryStable =
                        drafts.values.none { edit ->
                            val id = edit.id.lowercase()
                            id.startsWith("image.crop") ||
                                id.startsWith("image.imagesize") ||
                                id.startsWith("image.canvassize") ||
                                id.startsWith("image.imagerotation.") ||
                                id.startsWith("image.rotation.") ||
                                id.contains("rotatecanvas") ||
                                id.contains("perspectivecrop") ||
                                id.startsWith("edit.transform")
                        }
                )
        }
    }

    // ---- Unlimited-SVG Studio (Photo Vectorize, Live Streaming Preview, Palette Recolor, FX, Video Overlays & Workshop AI) ----

    private fun openVectorizeStudio(action: CraftAction.OpenVectorizeStudio) {
        val current = _state.value ?: return
        val nextMode = action.mode ?: current.svgStudio.mode
        val nextScope = action.scope ?: current.svgStudio.scope
        val nextTemp = if (action.mode != null) nextMode.defaultTemp else current.svgStudio.temperature
        val nextStrip =
            if (nextScope == CraftVectorizeScope.CUTOUT) true
            else if (action.mode != null) nextMode.autoStripBg
            else current.svgStudio.stripBackground
        edit {
            copy(
                svgStudio =
                    svgStudio.copy(
                        mode = nextMode,
                        scope = nextScope,
                        temperature = nextTemp,
                        stripBackground = nextStrip,
                        openPanelToken = svgStudio.openPanelToken + 1,
                    )
            )
        }
        val svgReady =
            workshopCredentials.unlimitedSvg.value.isReady(
                UnlimitedSvgLocalStore.state.value.installed
            )
        if (action.autoStart && svgReady && current.photo) {
            startPhotoVectorize(
                mode = nextMode,
                scope = nextScope,
                temperature = nextTemp,
                stripBackground = nextStrip,
                simplifyPaths = current.svgStudio.simplifyPaths,
            )
        }
    }

    private fun defaultVectorLayerName(mode: CraftVectorizeMode): String =
        when (mode) {
            CraftVectorizeMode.LOGO -> "Vector Logo"
            CraftVectorizeMode.DIAGRAM -> "Vector Diagram"
            CraftVectorizeMode.SKETCH -> "Vector Sketch"
            CraftVectorizeMode.POSTER -> "Vector Poster"
        }

    private suspend fun restoreSavedSvgDraftOnOpen(item: CraftProject, native: CraftEngine) {
        val projectDir = store.directory(item.id)
        val draft = withContext(Dispatchers.IO) { CraftSvgTraceStore.loadDraft(projectDir) }
        if (draft == null) {
            val resumable = _state.value?.svgStudio
            if (resumable != null && !resumable.resumableLayerId.isNullOrBlank()) {
                val name = resumable.resumableLayerName.orEmpty().ifBlank { "Vectorized SVG" }
                edit {
                    copy(
                        notice =
                            notice
                                ?: "Saved SVG layer “$name” (${resumable.resumableLayerElements} els) paused — open Vectorize or Layers to continue."
                    )
                }
            }
            return
        }
        val geomJson = draft.meta.geometryJson.ifBlank { return }
        val mode = CraftVectorizeMode.entries.firstOrNull { it.id == draft.meta.modeId } ?: CraftVectorizeMode.LOGO
        val scope = CraftVectorizeScope.entries.firstOrNull { it.id == draft.meta.scopeId } ?: CraftVectorizeScope.CANVAS
        val budget = CraftVectorizeBudget.entries.firstOrNull { it.id == draft.meta.budgetId } ?: mode.defaultBudget
        val processed =
            runCatching {
                withContext(Dispatchers.Default) {
                    CraftEngine.processSvg(
                        rawText = draft.rawSvg,
                        geometryJson = geomJson,
                        stripBackground = draft.meta.stripBackground,
                        simplifyDecimals = draft.meta.simplifyPaths,
                        minPathLen = if (draft.meta.simplifyPaths) 10 else 0,
                        partial = !draft.meta.complete,
                    )
                }
            }.getOrNull() ?: return
        if (processed.elementCount == 0u) return
        val palette = parseSvgPaletteJson(processed.paletteJson)
        val editability =
            withContext(Dispatchers.Default) {
                runCatching { CraftEngine.inspectSvgEditability(processed.svg) }.getOrNull()
            }
        val beforeBmp = _state.value?.committedImage
        val previewBmp =
            runCatching {
                native.previewSvgOverlay(
                    processed.svg,
                    geomJson,
                    maxSide = 1080,
                    isolated = false,
                )
            }.getOrNull() ?: return
        svgPreparedPngBytes = draft.inputPngBytes
        svgBeforeLayerBitmap = beforeBmp
        val linkedId = draft.meta.layerId?.takeIf { lid -> _state.value?.layers?.any { it.id == lid } == true }
        edit {
            copy(
                image = previewBmp.asImageBitmap(),
                draftBeforeImage = beforeBmp,
                notice = "Recovered interrupted vector trace (${processed.elementCount} els) — tap Continue Tracing or Save as Layer.",
                svgStudio =
                    svgStudio.copy(
                        running = false,
                        continuing = false,
                        earlyStopping = false,
                        statusText = null,
                        mode = mode,
                        scope = scope,
                        budget = budget,
                        temperature = draft.meta.temperature,
                        stripBackground = draft.meta.stripBackground,
                        simplifyPaths = draft.meta.simplifyPaths,
                        streamedTokens = draft.meta.streamedTokens,
                        elementCount = processed.elementCount.toInt(),
                        byteCount = processed.byteCount.toInt(),
                        complete = processed.complete,
                        stopReason = draft.meta.stopReason ?: "user_paused",
                        canContinue = !processed.complete,
                        contextUsed = draft.meta.contextUsed,
                        contextMax = draft.meta.contextMax,
                        rawSvg = draft.rawSvg,
                        processedSvg = processed.svg,
                        geometryJson = geomJson,
                        linkedLayerId = linkedId,
                        linkedLayerName = draft.meta.layerName,
                        linkedLayerPreexisting = linkedId != null,
                        recoveredFromDraft = true,
                        palette = palette,
                        selectedSwatchHex = null,
                        editabilityEditableShapes = editability?.editableShapes?.toInt() ?: 0,
                        editabilityRasterizedLayers = editability?.rasterizedLayers?.toInt() ?: 0,
                        editabilityGroupCount = editability?.groupCount?.toInt() ?: 0,
                        editabilityWarnings = editability?.warnings.orEmpty(),
                        openPanelToken = svgStudio.openPanelToken + 1,
                    ),
            )
        }
    }

    private fun finishSvgVectorizeReview() {
        val currentSvg = _state.value?.svgStudio ?: return
        val item = project
        svgPreviewJob?.cancel()
        svgPreviewJob = null
        svgBeforeLayerBitmap = null
        if (item != null) {
            viewModelScope.launch(Dispatchers.IO) {
                CraftSvgTraceStore.clearDraft(store.directory(item.id))
            }
        }
        edit {
            copy(
                image = committedImage ?: image,
                draftBeforeImage = null,
                notice =
                    currentSvg.linkedLayerName?.let {
                        "Saved as layer “$it” — select it anytime to Continue Tracing."
                    } ?: notice,
                svgStudio =
                    svgStudio.copy(
                        running = false,
                        continuing = false,
                        earlyStopping = false,
                        statusText = null,
                        rawSvg = null,
                        processedSvg = null,
                        geometryJson = null,
                        linkedLayerId = null,
                        linkedLayerName = null,
                        linkedLayerPreexisting = false,
                        recoveredFromDraft = false,
                        palette = emptyList(),
                        selectedSwatchHex = null,
                        editabilityEditableShapes = 0,
                        editabilityRasterizedLayers = 0,
                        editabilityGroupCount = 0,
                        editabilityWarnings = emptyList(),
                    ),
            )
        }
    }

    private fun cancelSvgVectorize() {
        val prevState = _state.value
        val prevSvg = prevState?.svgStudio
        val wasRunning = prevSvg?.running == true
        val linkedId = prevSvg?.linkedLayerId
        val wasPreexisting = prevSvg?.linkedLayerPreexisting == true
        val item = project
        val native = engine

        svgStreamJob?.cancel()
        svgStreamJob = null
        svgPreviewJob?.cancel()
        svgPreviewJob = null
        svgStopKeepFlag.set(false)
        svgPreparedPngBytes = null
        svgBeforeLayerBitmap = null
        svgLatestRawSnapshot = null
        svgLastCheckpointPersistMs = 0L
        UnlimitedSvgVectorizeHost.finish(getApplication())

        if (item != null) {
            val dir = store.directory(item.id)
            viewModelScope.launch(Dispatchers.IO) { CraftSvgTraceStore.clearDraft(dir) }
        }

        // If user explicitly deletes a freshly auto-saved SVG layer during review, remove it cleanly.
        if (!wasRunning && !linkedId.isNullOrBlank() && !wasPreexisting && native != null && item != null) {
            val dir = store.directory(item.id)
            viewModelScope.launch {
                edit { copy(busy = true, error = null) }
                try {
                    runCatching {
                        native.execute("layer.select", buildJsonObject { put("layer", idValue(linkedId)) }.toString())
                        native.execute("layer.delete", "{}")
                    }
                    withContext(Dispatchers.IO) {
                        CraftSvgTraceStore.deleteLayerCheckpoint(dir, linkedId)
                    }
                    edit {
                        copy(
                            draftBeforeImage = null,
                            svgStudio =
                                svgStudio.copy(
                                    running = false,
                                    continuing = false,
                                    earlyStopping = false,
                                    statusText = null,
                                    streamedTokens = 0,
                                    liveTokPerSec = 0.0,
                                    elementCount = 0,
                                    byteCount = 0,
                                    complete = false,
                                    stopReason = null,
                                    canContinue = false,
                                    contextUsed = 0,
                                    rawSvg = null,
                                    processedSvg = null,
                                    geometryJson = null,
                                    linkedLayerId = null,
                                    linkedLayerName = null,
                                    linkedLayerPreexisting = false,
                                    recoveredFromDraft = false,
                                    palette = emptyList(),
                                    selectedSwatchHex = null,
                                    editabilityEditableShapes = 0,
                                    editabilityRasterizedLayers = 0,
                                    editabilityGroupCount = 0,
                                    editabilityWarnings = emptyList(),
                                ),
                        )
                    }
                    refresh()
                    renderCommitted()
                    edit { copy(notice = "Deleted vector layer.") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    edit { copy(error = e.message ?: "Could not delete vector layer.") }
                } finally {
                    edit { copy(busy = false) }
                }
            }
            return
        }

        edit {
            copy(
                image = committedImage ?: image,
                draftBeforeImage = null,
                svgStudio =
                    svgStudio.copy(
                        running = false,
                        continuing = false,
                        earlyStopping = false,
                        statusText = null,
                        streamedTokens = 0,
                        liveTokPerSec = 0.0,
                        elementCount = 0,
                        byteCount = 0,
                        complete = false,
                        stopReason = null,
                        canContinue = false,
                        contextUsed = 0,
                        rawSvg = null,
                        processedSvg = null,
                        geometryJson = null,
                        linkedLayerId = null,
                        linkedLayerName = null,
                        linkedLayerPreexisting = false,
                        recoveredFromDraft = false,
                        palette = emptyList(),
                        selectedSwatchHex = null,
                        editabilityEditableShapes = 0,
                        editabilityRasterizedLayers = 0,
                        editabilityGroupCount = 0,
                        editabilityWarnings = emptyList(),
                    ),
            )
        }
    }

    private fun startPhotoVectorize(
        mode: CraftVectorizeMode,
        scope: CraftVectorizeScope,
        temperature: Float,
        stripBackground: Boolean,
        simplifyPaths: Boolean,
        maxTokens: Int = mode.defaultBudget.tokens,
        onCompleted: (suspend (processedSvg: String, geometryJson: String) -> Unit)? = null,
    ) {
        val state = _state.value ?: return
        if (!state.photo || state.busy) return
        val cfg = workshopCredentials.unlimitedSvg.value
        val localBundle = UnlimitedSvgLocalStore.currentInstalled(getApplication())
        if (!cfg.isReady(localBundle)) {
            edit {
                copy(
                    notice =
                        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI)
                            "Download or import Unlimited-SVG GGUF in Settings → AI models."
                        else "Configure your Unlimited-SVG server in Settings → AI models."
                )
            }
            _openAiModelsEvents.tryEmit(Unit)
            return
        }
        val native = engine ?: return
        val sessionToken = nativeSessionId
        svgStreamJob?.cancel()
        svgPreviewJob?.cancel()
        svgStopKeepFlag.set(false)
        svgBeforeLayerBitmap = _state.value?.committedImage
        svgLatestRawSnapshot = null
        svgLastCheckpointPersistMs = 0L
        val clampedBudget = maxTokens.coerceIn(1_024, 30_000)
        val notifTitle = "Vectorizing “${state.title.ifBlank { "Photo" }}”"
        UnlimitedSvgVectorizeHost.start(
            context = getApplication(),
            title = notifTitle,
            targetTokens = clampedBudget,
            pauseAndSave = { action(CraftAction.StopVectorizeKeep) },
            cancel = { action(CraftAction.CancelVectorize) },
        )

        svgStreamJob =
            viewModelScope.launch {
                try {
                    edit {
                        copy(
                            error = null,
                            notice = null,
                            draftBeforeImage = svgBeforeLayerBitmap,
                            svgStudio =
                                svgStudio.copy(
                                    running = true,
                                    continuing = false,
                                    earlyStopping = false,
                                    statusText =
                                        if (scope == CraftVectorizeScope.CUTOUT)
                                            "Cutting out subject & padding to 2048 px…"
                                        else "Preparing 2048 px input in Rust…",
                                    streamedTokens = 0,
                                    passTargetTokens = clampedBudget,
                                    liveTokPerSec = 0.0,
                                    elementCount = 0,
                                    byteCount = 0,
                                    complete = false,
                                    stopReason = null,
                                    canContinue = false,
                                    contextUsed = 0,
                                    mode = mode,
                                    scope = scope,
                                    temperature = temperature,
                                    stripBackground = stripBackground,
                                    simplifyPaths = simplifyPaths,
                                    rawSvg = null,
                                    processedSvg = null,
                                    geometryJson = null,
                                    linkedLayerId = null,
                                    linkedLayerName = null,
                                    linkedLayerPreexisting = false,
                                    recoveredFromDraft = false,
                                    palette = emptyList(),
                                    selectedSwatchHex = null,
                                    editabilityEditableShapes = 0,
                                    editabilityRasterizedLayers = 0,
                                    editabilityGroupCount = 0,
                                    editabilityWarnings = emptyList(),
                                ),
                        )
                    }
                    val prepared = native.prepareSvgInput(scope.id)
                    if (engine !== native || nativeSessionId != sessionToken) return@launch
                    val geomJson = prepared.geometryJson
                    svgPreparedPngBytes = prepared.pngBytes

                    edit {
                        copy(
                            svgStudio =
                                svgStudio.copy(
                                    statusText =
                                        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI)
                                            "Encoding image & tracing SVG on-device…"
                                        else "Streaming vector paths from ${cfg.hostLabel}…",
                                    geometryJson = geomJson,
                                )
                        )
                    }

                    val streamResult =
                        unlimitedSvgClient.streamVectorize(
                            paddedPngBytes = prepared.pngBytes,
                            temperature = temperature,
                            maxTokens = clampedBudget,
                            stopKeepFlag = svgStopKeepFlag,
                            onProgress = { progress ->
                                UnlimitedSvgVectorizeHost.update(
                                    subtitle = if (progress.tokens > 0) "Tracing vector paths…" else null,
                                    tokens = progress.tokens,
                                    targetTokens = clampedBudget,
                                    elements = progress.elements,
                                    tokPerSec = progress.tokPerSec,
                                )
                                edit {
                                    copy(
                                        svgStudio =
                                            svgStudio.copy(
                                                statusText =
                                                    if (svgStudio.earlyStopping) svgStudio.statusText
                                                    else if (progress.tokens > 0) "Tracing vector paths…"
                                                    else svgStudio.statusText,
                                                streamedTokens = progress.tokens,
                                                liveTokPerSec =
                                                    if (progress.tokPerSec > 0.1) progress.tokPerSec
                                                    else svgStudio.liveTokPerSec,
                                                elementCount = progress.elements,
                                                byteCount = progress.bytes,
                                                complete = progress.complete,
                                            )
                                    )
                                }
                            },
                            onRawSnapshot = { rawSnapshot, progress ->
                                launchLiveSvgPreview(
                                    native = native,
                                    sessionToken = sessionToken,
                                    rawSnapshot = rawSnapshot,
                                    geomJson = geomJson,
                                    stripBackground = stripBackground,
                                    progressElements = progress.elements,
                                    progressTokens = progress.tokens,
                                )
                            },
                        )

                    finalizeSvgStreamResult(
                        native = native,
                        sessionToken = sessionToken,
                        streamResult = streamResult,
                        geomJson = geomJson,
                        stripBackground = stripBackground,
                        simplifyPaths = simplifyPaths,
                        wasContinuation = false,
                        targetLayerId = null,
                        targetLayerName = defaultVectorLayerName(mode),
                        wasPreexistingLayer = false,
                        onCompleted = onCompleted,
                    )
                } catch (cancelled: CancellationException) {
                    UnlimitedSvgVectorizeHost.finish(getApplication())
                    throw cancelled
                } catch (failure: Exception) {
                    UnlimitedSvgVectorizeHost.finish(
                        getApplication(),
                        completionTitle = "Vectorize interrupted",
                        completionBody = failure.message?.take(120) ?: "Open Hearth Editor to retry.",
                    )
                    edit {
                        copy(
                            image = committedImage ?: image,
                            draftBeforeImage = null,
                            error = failure.message ?: "Unlimited-SVG vectorization failed.",
                            svgStudio =
                                svgStudio.copy(
                                    running = false,
                                    continuing = false,
                                    earlyStopping = false,
                                    statusText = null,
                                ),
                        )
                    }
                }
            }
    }

    private fun continueSavedSvgLayer(layerId: String?, additionalTokens: Int) {
        val state = _state.value ?: return
        val item = project ?: return
        val native = engine ?: return
        if (!state.photo || state.busy || state.svgStudio.running) return
        val targetId = layerId ?: state.svgStudio.activeLayerId ?: state.svgStudio.resumableLayerId ?: return
        val cfg = workshopCredentials.unlimitedSvg.value
        val localBundle = UnlimitedSvgLocalStore.currentInstalled(getApplication())
        if (!cfg.isReady(localBundle)) {
            edit {
                copy(
                    notice =
                        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI)
                            "Download or import Unlimited-SVG GGUF in Settings → AI models."
                        else "Configure your Unlimited-SVG server in Settings → AI models."
                )
            }
            _openAiModelsEvents.tryEmit(Unit)
            return
        }

        viewModelScope.launch {
            edit { copy(busy = true, error = null) }
            try {
                if (_state.value?.svgStudio?.activeLayerId != targetId) {
                    runCatching {
                        native.execute("layer.select", buildJsonObject { put("layer", idValue(targetId)) }.toString())
                    }
                    refresh()
                    renderCommitted()
                }
                val projectDir = store.directory(item.id)
                val checkpoint =
                    withContext(Dispatchers.IO) {
                        CraftSvgTraceStore.loadLayerCheckpoint(projectDir, targetId)
                    }
                val activeInfo = runCatching { native.inspectActiveSvgLayer() }.getOrNull()
                val layerName =
                    checkpoint?.meta?.layerName
                        ?: activeInfo?.layerName?.ifBlank { null }
                        ?: "Vectorized SVG"

                if (checkpoint != null) {
                    val mode =
                        CraftVectorizeMode.entries.firstOrNull { it.id == checkpoint.meta.modeId }
                            ?: CraftVectorizeMode.LOGO
                    val scope =
                        CraftVectorizeScope.entries.firstOrNull { it.id == checkpoint.meta.scopeId }
                            ?: CraftVectorizeScope.CANVAS
                    val budget =
                        CraftVectorizeBudget.entries.firstOrNull { it.id == checkpoint.meta.budgetId }
                            ?: mode.defaultBudget
                    svgPreparedPngBytes = checkpoint.inputPngBytes
                    svgBeforeLayerBitmap = null
                    edit {
                        copy(
                            svgStudio =
                                svgStudio.copy(
                                    mode = mode,
                                    scope = scope,
                                    budget = budget,
                                    temperature = checkpoint.meta.temperature,
                                    stripBackground = checkpoint.meta.stripBackground,
                                    simplifyPaths = checkpoint.meta.simplifyPaths,
                                    streamedTokens = checkpoint.meta.streamedTokens,
                                    elementCount = checkpoint.meta.elementCount,
                                    byteCount = checkpoint.meta.byteCount,
                                    complete = false,
                                    stopReason = checkpoint.meta.stopReason ?: "user_paused",
                                    canContinue = true,
                                    contextUsed = checkpoint.meta.contextUsed,
                                    contextMax = checkpoint.meta.contextMax,
                                    rawSvg = checkpoint.rawSvg,
                                    processedSvg = checkpoint.processedSvg ?: activeInfo?.svg,
                                    geometryJson = checkpoint.meta.geometryJson,
                                    linkedLayerId = targetId,
                                    linkedLayerName = layerName,
                                    linkedLayerPreexisting = true,
                                    recoveredFromDraft = false,
                                    openPanelToken = svgStudio.openPanelToken + 1,
                                )
                        )
                    }
                } else {
                    val existingSvg = activeInfo?.svg?.takeIf { activeInfo.isSvgLayer && it.isNotBlank() }
                        ?: error("Select an SVG Smart Layer to continue tracing.")
                    val prepared = native.prepareSvgInput(CraftVectorizeScope.CANVAS.id)
                    svgPreparedPngBytes = prepared.pngBytes
                    svgBeforeLayerBitmap = null
                    edit {
                        copy(
                            svgStudio =
                                svgStudio.copy(
                                    streamedTokens = (existingSvg.length / 3).coerceAtLeast(1),
                                    elementCount = activeInfo.elementCount.toInt(),
                                    byteCount = activeInfo.byteCount.toInt(),
                                    complete = false,
                                    stopReason = "user_paused",
                                    canContinue = true,
                                    contextUsed = 0,
                                    rawSvg = existingSvg,
                                    processedSvg = existingSvg,
                                    geometryJson = prepared.geometryJson,
                                    linkedLayerId = targetId,
                                    linkedLayerName = layerName,
                                    linkedLayerPreexisting = true,
                                    recoveredFromDraft = false,
                                    openPanelToken = svgStudio.openPanelToken + 1,
                                )
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not load saved SVG layer checkpoint.") }
                return@launch
            } finally {
                edit { copy(busy = false) }
            }
            continuePhotoVectorize(additionalTokens)
        }
    }

    private fun continuePhotoVectorize(additionalTokens: Int) {
        val state = _state.value ?: return
        val svg = state.svgStudio
        if (!state.photo || state.busy || svg.running) return
        val existingRaw = svg.rawSvg ?: return
        val geomJson = svg.geometryJson ?: return
        val native = engine ?: return
        val sessionToken = nativeSessionId
        val cfg = workshopCredentials.unlimitedSvg.value
        val localBundle = UnlimitedSvgLocalStore.currentInstalled(getApplication())
        if (!cfg.isReady(localBundle)) {
            _openAiModelsEvents.tryEmit(Unit)
            return
        }

        svgStreamJob?.cancel()
        svgPreviewJob?.cancel()
        svgStopKeepFlag.set(false)
        svgLastCheckpointPersistMs = 0L

        val remainingRoom =
            if (svg.contextMax > 0 && svg.contextUsed > 0) {
                (svg.contextMax - svg.contextUsed - 64).coerceAtLeast(512)
            } else {
                additionalTokens
            }
        val stepTokens = additionalTokens.coerceIn(1_024, remainingRoom.coerceAtLeast(1_024))
        val targetTotalTokens = svg.streamedTokens + stepTokens
        val breakRepetition = svg.stopReason == "repetition_guard" || svg.stopReason == "eog"
        val targetLayerId = svg.linkedLayerId
        val targetLayerName = svg.linkedLayerName ?: defaultVectorLayerName(svg.mode)
        val wasPreexistingLayer = svg.linkedLayerPreexisting
        UnlimitedSvgVectorizeHost.start(
            context = getApplication(),
            title = "Continuing “$targetLayerName”",
            targetTokens = targetTotalTokens,
            subtitle = "Resuming from KV cache / saved checkpoint…",
            pauseAndSave = { action(CraftAction.StopVectorizeKeep) },
            cancel = { action(CraftAction.CancelVectorize) },
        )

        svgStreamJob =
            viewModelScope.launch {
                try {
                    edit {
                        copy(
                            error = null,
                            notice = null,
                            svgStudio =
                                svgStudio.copy(
                                    running = true,
                                    continuing = true,
                                    earlyStopping = false,
                                    passTargetTokens = targetTotalTokens,
                                    liveTokPerSec = 0.0,
                                    statusText =
                                        if (cfg.mode == UnlimitedSvgBackendMode.LOCAL_JNI)
                                            if (breakRepetition)
                                                "Resuming cleanly with fresher sampling…"
                                            else "Resuming from KV cache / saved checkpoint…"
                                        else "Continuing vector trace on ${cfg.hostLabel}…",
                                ),
                        )
                    }
                    val pngBytes =
                        svgPreparedPngBytes
                            ?: native.prepareSvgInput(svg.scope.id).also {
                                svgPreparedPngBytes = it.pngBytes
                            }.pngBytes
                    if (engine !== native || nativeSessionId != sessionToken) return@launch

                    val streamResult =
                        unlimitedSvgClient.streamContinueVectorize(
                            paddedPngBytes = pngBytes,
                            existingRawSvg = existingRaw,
                            priorTokens = svg.streamedTokens,
                            temperature = svg.temperature,
                            additionalTokens = stepTokens,
                            breakRepetition = breakRepetition,
                            stopKeepFlag = svgStopKeepFlag,
                            onProgress = { progress ->
                                UnlimitedSvgVectorizeHost.update(
                                    subtitle = if (progress.tokens > 0) "Continuing vector trace…" else null,
                                    tokens = progress.tokens,
                                    targetTokens = targetTotalTokens,
                                    elements = progress.elements,
                                    tokPerSec = progress.tokPerSec,
                                )
                                edit {
                                    copy(
                                        svgStudio =
                                            svgStudio.copy(
                                                statusText =
                                                    if (svgStudio.earlyStopping) svgStudio.statusText
                                                    else "Continuing vector trace…",
                                                streamedTokens = progress.tokens,
                                                liveTokPerSec =
                                                    if (progress.tokPerSec > 0.1) progress.tokPerSec
                                                    else svgStudio.liveTokPerSec,
                                                elementCount = maxOf(svgStudio.elementCount, progress.elements),
                                                byteCount = progress.bytes,
                                                complete = progress.complete,
                                            )
                                    )
                                }
                            },
                            onRawSnapshot = { rawSnapshot, progress ->
                                launchLiveSvgPreview(
                                    native = native,
                                    sessionToken = sessionToken,
                                    rawSnapshot = rawSnapshot,
                                    geomJson = geomJson,
                                    stripBackground = svg.stripBackground,
                                    progressElements = progress.elements,
                                    progressTokens = progress.tokens,
                                )
                            },
                        )

                    finalizeSvgStreamResult(
                        native = native,
                        sessionToken = sessionToken,
                        streamResult = streamResult,
                        geomJson = geomJson,
                        stripBackground = svg.stripBackground,
                        simplifyPaths = svg.simplifyPaths,
                        wasContinuation = true,
                        targetLayerId = targetLayerId,
                        targetLayerName = targetLayerName,
                        wasPreexistingLayer = wasPreexistingLayer,
                        onCompleted = null,
                    )
                } catch (cancelled: CancellationException) {
                    UnlimitedSvgVectorizeHost.finish(getApplication())
                    throw cancelled
                } catch (failure: Exception) {
                    UnlimitedSvgVectorizeHost.finish(
                        getApplication(),
                        completionTitle = "Continue interrupted",
                        completionBody = failure.message?.take(120) ?: "Open Hearth Editor to retry.",
                    )
                    edit {
                        copy(
                            error = failure.message ?: "Could not continue SVG tracing.",
                            svgStudio =
                                svgStudio.copy(
                                    running = false,
                                    continuing = false,
                                    earlyStopping = false,
                                    statusText = null,
                                ),
                        )
                    }
                }
            }
    }

    private fun launchLiveSvgPreview(
        native: CraftEngine,
        sessionToken: String?,
        rawSnapshot: String,
        geomJson: String,
        stripBackground: Boolean,
        progressElements: Int,
        progressTokens: Int,
    ) {
        svgLatestRawSnapshot = rawSnapshot
        if (svgPreviewJob?.isActive == true) return
        val item = project
        svgPreviewJob =
            viewModelScope.launch {
                runCatching {
                    val partialProcessed =
                        withContext(Dispatchers.Default) {
                            CraftEngine.processSvg(
                                rawText = rawSnapshot,
                                geometryJson = geomJson,
                                stripBackground = stripBackground,
                                simplifyDecimals = false,
                                minPathLen = 0,
                                partial = true,
                            )
                        }
                    if (partialProcessed.elementCount == 0u) return@runCatching
                    val curSvg = _state.value?.svgStudio
                    val isolatedNow = curSvg?.isolatedGridPreview == true
                    val bmp =
                        native.previewSvgOverlay(
                            partialProcessed.svg,
                            geomJson,
                            maxSide = 540,
                            isolated = isolatedNow,
                        )
                    if (engine === native && nativeSessionId == sessionToken) {
                        edit {
                            copy(
                                image = bmp.asImageBitmap(),
                                svgStudio =
                                    svgStudio.copy(
                                        elementCount =
                                            maxOf(
                                                progressElements,
                                                partialProcessed.elementCount.toInt(),
                                            )
                                    ),
                            )
                        }
                        // Crash-proof auto-checkpoint during streaming (every >= 3.5s) so an app kill
                        // never loses minutes of tracing progress!
                        val nowMs = System.currentTimeMillis()
                        if (item != null && curSvg != null && nowMs - svgLastCheckpointPersistMs >= 3_500L) {
                            svgLastCheckpointPersistMs = nowMs
                            val dir = store.directory(item.id)
                            val meta =
                                CraftSvgTraceCheckpointMeta(
                                    layerId = curSvg.linkedLayerId,
                                    layerName = curSvg.linkedLayerName ?: defaultVectorLayerName(curSvg.mode),
                                    modeId = curSvg.mode.id,
                                    scopeId = curSvg.scope.id,
                                    budgetId = curSvg.budget.id,
                                    temperature = curSvg.temperature,
                                    stripBackground = curSvg.stripBackground,
                                    simplifyPaths = curSvg.simplifyPaths,
                                    geometryJson = geomJson,
                                    streamedTokens = progressTokens,
                                    elementCount = maxOf(progressElements, partialProcessed.elementCount.toInt()),
                                    byteCount = rawSnapshot.length,
                                    complete = false,
                                    stopReason = "user_paused",
                                    canContinue = true,
                                    contextUsed = progressTokens + 280,
                                    contextMax = curSvg.contextMax,
                                )
                            withContext(Dispatchers.IO) {
                                CraftSvgTraceStore.saveDraft(
                                    projectDir = dir,
                                    meta = meta,
                                    rawSvg = rawSnapshot,
                                    processedSvg = partialProcessed.svg,
                                    inputPngBytes = svgPreparedPngBytes,
                                )
                            }
                        }
                    }
                }
            }
    }

    private suspend fun finalizeSvgStreamResult(
        native: CraftEngine,
        sessionToken: String?,
        streamResult: UnlimitedSvgStreamResult,
        geomJson: String,
        stripBackground: Boolean,
        simplifyPaths: Boolean,
        wasContinuation: Boolean,
        targetLayerId: String?,
        targetLayerName: String,
        wasPreexistingLayer: Boolean,
        onCompleted: (suspend (processedSvg: String, geometryJson: String) -> Unit)?,
    ) {
        if (engine !== native || nativeSessionId != sessionToken) return
        svgPreviewJob?.cancel()
        edit {
            copy(
                svgStudio =
                    svgStudio.copy(
                        statusText = "Saving SVG layer & extracting palette…"
                    )
            )
        }
        val processed =
            withContext(Dispatchers.Default) {
                CraftEngine.processSvg(
                    rawText = streamResult.rawText,
                    geometryJson = geomJson,
                    stripBackground = stripBackground,
                    simplifyDecimals = simplifyPaths,
                    minPathLen = if (simplifyPaths) 10 else 0,
                    partial = !streamResult.complete,
                )
            }
        val palette = parseSvgPaletteJson(processed.paletteJson)
        val editability =
            withContext(Dispatchers.Default) {
                runCatching { CraftEngine.inspectSvgEditability(processed.svg) }.getOrNull()
            }
        val curState = _state.value
        val curSvg = curState?.svgStudio
        val isolatedFinal = curSvg?.isolatedGridPreview == true
        val beforeBmp = svgBeforeLayerBitmap ?: curState?.committedImage
        svgBeforeLayerBitmap = beforeBmp

        // Auto-save into document.pcraft as a real SVG Smart Layer (updating in-place on Continue)!
        var savedLayerId: String? = targetLayerId
        var savedLayerName: String = targetLayerName
        val layerSaved =
            runCatching {
                if (!targetLayerId.isNullOrBlank()) {
                    if (_state.value?.svgStudio?.activeLayerId != targetLayerId) {
                        native.execute(
                            "layer.select",
                            buildJsonObject { put("layer", idValue(targetLayerId)) }.toString(),
                        )
                    }
                    try {
                        native.updateActiveSvgLayer(processed.svg)
                    } catch (_: Exception) {
                        // Layer was deleted meanwhile; create a fresh SVG Smart Layer cleanly.
                        native.applySvgResult(processed.svg, geomJson, CraftVectorizeTarget.SMART_OBJECT.id, targetLayerName)
                    }
                } else {
                    native.applySvgResult(processed.svg, geomJson, CraftVectorizeTarget.SMART_OBJECT.id, targetLayerName)
                }
                val inspected = native.inspectActiveSvgLayer()
                if (inspected.isSvgLayer && inspected.layerId.isNotBlank()) {
                    savedLayerId = inspected.layerId
                    if (inspected.layerName.isNotBlank()) savedLayerName = inspected.layerName
                }
                true
            }.getOrDefault(false)

        val item = project
        if (item != null && curSvg != null) {
            val dir = store.directory(item.id)
            val finalCanContinue = !processed.complete && streamResult.canContinue
            val meta =
                CraftSvgTraceCheckpointMeta(
                    layerId = savedLayerId,
                    layerName = savedLayerName,
                    modeId = curSvg.mode.id,
                    scopeId = curSvg.scope.id,
                    budgetId = curSvg.budget.id,
                    temperature = curSvg.temperature,
                    stripBackground = stripBackground,
                    simplifyPaths = simplifyPaths,
                    geometryJson = geomJson,
                    streamedTokens = streamResult.tokens,
                    elementCount = processed.elementCount.toInt(),
                    byteCount = processed.byteCount.toInt(),
                    complete = processed.complete,
                    stopReason = if (processed.complete) "complete" else streamResult.stopReason,
                    canContinue = finalCanContinue,
                    contextUsed = streamResult.contextUsed,
                    contextMax = streamResult.contextMax,
                )
            withContext(Dispatchers.IO) {
                if (!savedLayerId.isNullOrBlank() && layerSaved) {
                    CraftSvgTraceStore.saveLayerCheckpoint(
                        projectDir = dir,
                        layerId = savedLayerId!!,
                        meta = meta,
                        rawSvg = streamResult.rawText,
                        processedSvg = processed.svg,
                        inputPngBytes = svgPreparedPngBytes,
                    )
                    CraftSvgTraceStore.clearDraft(dir)
                    runCatching { store.save(item.copy(updated = System.currentTimeMillis())) }
                } else {
                    CraftSvgTraceStore.saveDraft(
                        projectDir = dir,
                        meta = meta,
                        rawSvg = streamResult.rawText,
                        processedSvg = processed.svg,
                        inputPngBytes = svgPreparedPngBytes,
                    )
                }
            }
        }

        if (layerSaved) {
            refresh()
            renderCommitted()
        }
        if (engine !== native || nativeSessionId != sessionToken) return

        // Use full 1440px committed document image (which already includes the saved SVG Smart Layer!)
        // for On Photo mode to avoid double-drawing; render checkerboard overlay for Transparency Grid.
        val reviewImage: ImageBitmap =
            if (layerSaved && !isolatedFinal && _state.value?.committedImage != null) {
                _state.value!!.committedImage!!
            } else {
                native.previewSvgOverlay(
                    processed.svg,
                    geomJson,
                    maxSide = 1080,
                    isolated = isolatedFinal,
                ).asImageBitmap()
            }

        val perfSuffix =
            if (streamResult.tokPerSec > 0.1) {
                val tps = String.format("%.1f", streamResult.tokPerSec)
                val variant =
                    streamResult.cpuVariant
                        ?.removePrefix("libggml-cpu-")
                        ?.removeSuffix(".so")
                        ?.let { " · $it" }
                        .orEmpty()
                " · $tps tok/s$variant"
            } else {
                ""
            }
        val kvPrefix = if (wasContinuation && streamResult.kvResumed) "KV-resumed · " else ""
        val layerAction =
            if (layerSaved) {
                if (wasContinuation) "Updated layer “$savedLayerName”" else "Saved layer “$savedLayerName”"
            } else "Traced"
        val noticeText =
            when {
                processed.complete ->
                    "$kvPrefix$layerAction (${processed.elementCount} els$perfSuffix) · complete."
                streamResult.stopReason == "repetition_guard" || streamResult.loopGuarded ->
                    "$layerAction · paused at ${processed.elementCount} els (trimmed loop$perfSuffix) · tap Continue."
                streamResult.stopReason == "user_paused" ->
                    "$layerAction · paused at ${processed.elementCount} els$perfSuffix · tap Continue anytime."
                streamResult.stopReason == "token_limit" ->
                    "$layerAction · paused at ${streamResult.tokens} tok (${processed.elementCount} els$perfSuffix) · tap Continue Tracing."
                streamResult.stopReason == "context_full" ->
                    "$layerAction · max context (${processed.elementCount} els$perfSuffix)."
                else ->
                    "$layerAction (${processed.elementCount} els$perfSuffix) · tap Continue to add more."
            }
        edit {
            copy(
                image = reviewImage,
                draftBeforeImage = beforeBmp,
                notice = noticeText,
                svgStudio =
                    svgStudio.copy(
                        running = false,
                        continuing = false,
                        earlyStopping = false,
                        statusText = null,
                        streamedTokens = streamResult.tokens,
                        liveTokPerSec = streamResult.tokPerSec,
                        elementCount = processed.elementCount.toInt(),
                        byteCount = processed.byteCount.toInt(),
                        complete = processed.complete,
                        stopReason = if (processed.complete) "complete" else streamResult.stopReason,
                        canContinue = !processed.complete && streamResult.canContinue,
                        contextUsed = streamResult.contextUsed,
                        contextMax = streamResult.contextMax,
                        rawSvg = streamResult.rawText,
                        processedSvg = processed.svg,
                        geometryJson = geomJson,
                        linkedLayerId = savedLayerId.takeIf { layerSaved },
                        linkedLayerName = savedLayerName.takeIf { layerSaved },
                        linkedLayerPreexisting = wasPreexistingLayer,
                        recoveredFromDraft = false,
                        palette = palette,
                        selectedSwatchHex = null,
                        editabilityEditableShapes = editability?.editableShapes?.toInt() ?: 0,
                        editabilityRasterizedLayers = editability?.rasterizedLayers?.toInt() ?: 0,
                        editabilityGroupCount = editability?.groupCount?.toInt() ?: 0,
                        editabilityWarnings = editability?.warnings.orEmpty(),
                    ),
            )
        }
        svgLatestRawSnapshot = null
        UnlimitedSvgVectorizeHost.finish(
            context = getApplication(),
            completionTitle = if (processed.complete) "Vector layer saved" else "Vector layer paused & saved",
            completionBody = noticeText,
        )
        if (onCompleted != null) {
            onCompleted(processed.svg, geomJson)
        }
    }

    private fun updateActiveLayerSvgCleanup(stripBackground: Boolean, simplifyPaths: Boolean) {
        val state = _state.value ?: return
        val item = project ?: return
        val native = engine ?: return
        val layerId = state.svgStudio.activeLayerId ?: return
        if (state.busy || state.svgStudio.running) return
        viewModelScope.launch {
            edit { copy(busy = true, error = null) }
            try {
                val dir = store.directory(item.id)
                val checkpoint =
                    withContext(Dispatchers.IO) {
                        CraftSvgTraceStore.loadLayerCheckpoint(dir, layerId)
                    } ?: error("No raw trace checkpoint is stored for this SVG layer.")
                val processed =
                    withContext(Dispatchers.Default) {
                        CraftEngine.processSvg(
                            rawText = checkpoint.rawSvg,
                            geometryJson = checkpoint.meta.geometryJson,
                            stripBackground = stripBackground,
                            simplifyDecimals = simplifyPaths,
                            minPathLen = if (simplifyPaths) 10 else 0,
                            partial = !checkpoint.meta.complete,
                        )
                    }
                native.updateActiveSvgLayer(processed.svg)
                withContext(Dispatchers.IO) {
                    CraftSvgTraceStore.saveLayerCheckpoint(
                        projectDir = dir,
                        layerId = layerId,
                        meta =
                            checkpoint.meta.copy(
                                stripBackground = stripBackground,
                                simplifyPaths = simplifyPaths,
                                elementCount = processed.elementCount.toInt(),
                                byteCount = processed.byteCount.toInt(),
                            ),
                        rawSvg = checkpoint.rawSvg,
                        processedSvg = processed.svg,
                        inputPngBytes = null,
                    )
                }
                refresh()
                renderCommitted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not update SVG layer cleanup.") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private fun updateSvgCleanup(stripBackground: Boolean, simplifyPaths: Boolean) {
        val state = _state.value ?: return
        val raw = state.svgStudio.rawSvg ?: return
        val geom = state.svgStudio.geometryJson ?: return
        val native = engine ?: return
        val item = project
        val linkedId = state.svgStudio.linkedLayerId
        val stoppedEarly = !state.svgStudio.complete
        svgPreviewJob?.cancel()
        svgPreviewJob =
            viewModelScope.launch {
                try {
                    val processed =
                        withContext(Dispatchers.Default) {
                            CraftEngine.processSvg(
                                rawText = raw,
                                geometryJson = geom,
                                stripBackground = stripBackground,
                                simplifyDecimals = simplifyPaths,
                                minPathLen = if (simplifyPaths) 10 else 0,
                                partial = stoppedEarly,
                            )
                        }
                    val palette = parseSvgPaletteJson(processed.paletteJson)
                    val editability =
                        withContext(Dispatchers.Default) {
                            runCatching { CraftEngine.inspectSvgEditability(processed.svg) }.getOrNull()
                        }
                    var updatedLayer = false
                    if (!linkedId.isNullOrBlank()) {
                        updatedLayer =
                            runCatching {
                                if (_state.value?.svgStudio?.activeLayerId != linkedId) {
                                    native.execute(
                                        "layer.select",
                                        buildJsonObject { put("layer", idValue(linkedId)) }.toString(),
                                    )
                                }
                                native.updateActiveSvgLayer(processed.svg)
                                if (item != null) {
                                    val dir = store.directory(item.id)
                                    val existing =
                                        withContext(Dispatchers.IO) {
                                            CraftSvgTraceStore.loadLayerMeta(dir, linkedId)
                                        }
                                    if (existing != null) {
                                        withContext(Dispatchers.IO) {
                                            CraftSvgTraceStore.saveLayerCheckpoint(
                                                projectDir = dir,
                                                layerId = linkedId,
                                                meta =
                                                    existing.copy(
                                                        stripBackground = stripBackground,
                                                        simplifyPaths = simplifyPaths,
                                                        elementCount = processed.elementCount.toInt(),
                                                        byteCount = processed.byteCount.toInt(),
                                                    ),
                                                rawSvg = raw,
                                                processedSvg = processed.svg,
                                                inputPngBytes = null,
                                            )
                                        }
                                    }
                                }
                                refresh()
                                renderCommitted()
                                true
                            }.getOrDefault(false)
                    }
                    val isolatedNow = _state.value?.svgStudio?.isolatedGridPreview == true
                    val displayImage: ImageBitmap =
                        if (updatedLayer && !isolatedNow && _state.value?.committedImage != null) {
                            _state.value!!.committedImage!!
                        } else {
                            native.previewSvgOverlay(
                                processed.svg,
                                geom,
                                maxSide = 1080,
                                isolated = isolatedNow,
                            ).asImageBitmap()
                        }
                    edit {
                        copy(
                            image = displayImage,
                            draftBeforeImage = svgBeforeLayerBitmap ?: draftBeforeImage,
                            svgStudio =
                                svgStudio.copy(
                                    stripBackground = stripBackground,
                                    simplifyPaths = simplifyPaths,
                                    processedSvg = processed.svg,
                                    palette = palette,
                                    elementCount = processed.elementCount.toInt(),
                                    byteCount = processed.byteCount.toInt(),
                                    selectedSwatchHex = null,
                                    editabilityEditableShapes = editability?.editableShapes?.toInt() ?: 0,
                                    editabilityRasterizedLayers = editability?.rasterizedLayers?.toInt() ?: 0,
                                    editabilityGroupCount = editability?.groupCount?.toInt() ?: 0,
                                    editabilityWarnings = editability?.warnings.orEmpty(),
                                ),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    edit { copy(error = e.message ?: "Could not update SVG cleanup.") }
                }
            }
    }

    private fun recolorSvgSwatch(fromHex: String, toHex: String, applyToActiveLayer: Boolean) {
        val state = _state.value ?: return
        val native = engine ?: return
        val item = project
        val sourceSvg =
            if (applyToActiveLayer) state.svgStudio.activeLayerSvg else state.svgStudio.processedSvg
        if (sourceSvg.isNullOrBlank()) return
        val linkedId = state.svgStudio.linkedLayerId
        svgPreviewJob?.cancel()
        svgPreviewJob =
            viewModelScope.launch {
                try {
                    val recolored =
                        withContext(Dispatchers.Default) {
                            CraftEngine.recolorSvg(sourceSvg, fromHex, toHex)
                        }
                    val palette = parseSvgPaletteJson(recolored.paletteJson)
                    if (applyToActiveLayer) {
                        edit { copy(busy = true, error = null) }
                        try {
                            native.updateActiveSvgLayer(recolored.svg)
                            val activeId = state.svgStudio.activeLayerId
                            if (item != null && !activeId.isNullOrBlank()) {
                                val dir = store.directory(item.id)
                                withContext(Dispatchers.IO) {
                                    val existing = CraftSvgTraceStore.loadLayerCheckpoint(dir, activeId)
                                    if (existing != null) {
                                        CraftSvgTraceStore.saveLayerCheckpoint(
                                            projectDir = dir,
                                            layerId = activeId,
                                            meta =
                                                existing.meta.copy(
                                                    elementCount = recolored.elementCount.toInt(),
                                                    byteCount = recolored.byteCount.toInt(),
                                                ),
                                            rawSvg = existing.rawSvg,
                                            processedSvg = recolored.svg,
                                            inputPngBytes = null,
                                        )
                                    }
                                }
                            }
                            refresh()
                            renderCommitted()
                            edit {
                                copy(
                                    svgStudio =
                                        svgStudio.copy(
                                            selectedSwatchHex = toHex.lowercase(),
                                            activeLayerPalette = palette,
                                            activeLayerSvg = recolored.svg,
                                        )
                                )
                            }
                        } finally {
                            edit { copy(busy = false) }
                        }
                    } else {
                        val geom = state.svgStudio.geometryJson ?: return@launch
                        var updatedLayer = false
                        if (!linkedId.isNullOrBlank()) {
                            updatedLayer =
                                runCatching {
                                    if (_state.value?.svgStudio?.activeLayerId != linkedId) {
                                        native.execute(
                                            "layer.select",
                                            buildJsonObject { put("layer", idValue(linkedId)) }.toString(),
                                        )
                                    }
                                    native.updateActiveSvgLayer(recolored.svg)
                                    if (item != null) {
                                        val dir = store.directory(item.id)
                                        withContext(Dispatchers.IO) {
                                            val existing = CraftSvgTraceStore.loadLayerCheckpoint(dir, linkedId)
                                            if (existing != null) {
                                                CraftSvgTraceStore.saveLayerCheckpoint(
                                                    projectDir = dir,
                                                    layerId = linkedId,
                                                    meta =
                                                        existing.meta.copy(
                                                            elementCount = recolored.elementCount.toInt(),
                                                            byteCount = recolored.byteCount.toInt(),
                                                        ),
                                                    rawSvg = existing.rawSvg,
                                                    processedSvg = recolored.svg,
                                                    inputPngBytes = null,
                                                )
                                            }
                                        }
                                    }
                                    refresh()
                                    renderCommitted()
                                    true
                                }.getOrDefault(false)
                        }
                        val isolatedNow = _state.value?.svgStudio?.isolatedGridPreview == true
                        val displayImage: ImageBitmap =
                            if (updatedLayer && !isolatedNow && _state.value?.committedImage != null) {
                                _state.value!!.committedImage!!
                            } else {
                                native.previewSvgOverlay(
                                    recolored.svg,
                                    geom,
                                    maxSide = 1080,
                                    isolated = isolatedNow,
                                ).asImageBitmap()
                            }
                        edit {
                            copy(
                                image = displayImage,
                                draftBeforeImage = svgBeforeLayerBitmap ?: draftBeforeImage,
                                svgStudio =
                                    svgStudio.copy(
                                        processedSvg = recolored.svg,
                                        palette = palette,
                                        selectedSwatchHex = toHex.lowercase(),
                                        elementCount = recolored.elementCount.toInt(),
                                        byteCount = recolored.byteCount.toInt(),
                                    ),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    edit { copy(error = e.message ?: "Could not recolor SVG.") }
                }
            }
    }

    private fun setSvgPreviewMode(isolatedGrid: Boolean) {
        edit { copy(svgStudio = svgStudio.copy(isolatedGridPreview = isolatedGrid)) }
        val state = _state.value ?: return
        val svg = state.svgStudio.processedSvg ?: return
        val geom = state.svgStudio.geometryJson ?: return
        val native = engine ?: return
        if (state.svgStudio.running) return
        if (!isolatedGrid && !state.svgStudio.linkedLayerId.isNullOrBlank() && state.committedImage != null) {
            edit {
                copy(
                    image = state.committedImage,
                    draftBeforeImage = svgBeforeLayerBitmap ?: draftBeforeImage,
                )
            }
            return
        }
        svgPreviewJob?.cancel()
        svgPreviewJob =
            viewModelScope.launch {
                try {
                    val bmp =
                        native.previewSvgOverlay(
                            svg,
                            geom,
                            maxSide = 1080,
                            isolated = isolatedGrid,
                        )
                    edit {
                        copy(
                            image = bmp.asImageBitmap(),
                            draftBeforeImage = svgBeforeLayerBitmap ?: draftBeforeImage,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    edit { copy(error = e.message ?: "Could not switch vector preview mode.") }
                }
            }
    }

    private fun applyVectorizeResult(
        target: CraftVectorizeTarget,
        layerName: String,
        followUpFx: CraftSvgFxPreset? = null,
    ) {
        val state = _state.value ?: return
        val svg = state.svgStudio.processedSvg ?: return
        val geom = state.svgStudio.geometryJson.orEmpty()
        val native = engine ?: return
        val item = project
        val linkedId = state.svgStudio.linkedLayerId
        if (state.busy) return
        viewModelScope.launch {
            edit { copy(busy = true, error = null) }
            try {
                val applyJson =
                    if (target == CraftVectorizeTarget.SMART_OBJECT && !linkedId.isNullOrBlank()) {
                        // Already auto-saved as an SVG Smart Layer; ensure selected and apply optional FX.
                        runCatching {
                            if (_state.value?.svgStudio?.activeLayerId != linkedId) {
                                native.execute(
                                    "layer.select",
                                    buildJsonObject { put("layer", idValue(linkedId)) }.toString(),
                                )
                            }
                        }
                        "{}"
                    } else {
                        val res = native.applySvgResult(svg, geom, target.id, layerName)
                        if (target == CraftVectorizeTarget.SMART_OBJECT && item != null) {
                            val inspected = runCatching { native.inspectActiveSvgLayer() }.getOrNull()
                            val newId = inspected?.layerId?.takeIf { inspected.isSvgLayer && it.isNotBlank() }
                            val raw = state.svgStudio.rawSvg
                            if (newId != null && !raw.isNullOrBlank()) {
                                val dir = store.directory(item.id)
                                withContext(Dispatchers.IO) {
                                    CraftSvgTraceStore.saveLayerCheckpoint(
                                        projectDir = dir,
                                        layerId = newId,
                                        meta =
                                            CraftSvgTraceCheckpointMeta(
                                                layerId = newId,
                                                layerName = inspected.layerName.ifBlank { layerName },
                                                modeId = state.svgStudio.mode.id,
                                                scopeId = state.svgStudio.scope.id,
                                                budgetId = state.svgStudio.budget.id,
                                                temperature = state.svgStudio.temperature,
                                                stripBackground = state.svgStudio.stripBackground,
                                                simplifyPaths = state.svgStudio.simplifyPaths,
                                                geometryJson = geom,
                                                streamedTokens = state.svgStudio.streamedTokens,
                                                elementCount = state.svgStudio.elementCount,
                                                byteCount = state.svgStudio.byteCount,
                                                complete = state.svgStudio.complete,
                                                stopReason = state.svgStudio.stopReason,
                                                canContinue = state.svgStudio.canContinue,
                                                contextUsed = state.svgStudio.contextUsed,
                                                contextMax = state.svgStudio.contextMax,
                                            ),
                                        rawSvg = raw,
                                        processedSvg = svg,
                                        inputPngBytes = svgPreparedPngBytes,
                                    )
                                    CraftSvgTraceStore.clearDraft(dir)
                                }
                            }
                        }
                        res
                    }
                if (followUpFx != null) {
                    executeSvgFxPresetOnEngine(native, followUpFx)
                }
                svgPreparedPngBytes = null
                svgBeforeLayerBitmap = null
                edit {
                    copy(
                        draftBeforeImage = null,
                        svgStudio =
                            svgStudio.copy(
                                stopReason = null,
                                canContinue = false,
                                contextUsed = 0,
                                rawSvg = null,
                                processedSvg = null,
                                geometryJson = null,
                                linkedLayerId = null,
                                linkedLayerName = null,
                                linkedLayerPreexisting = false,
                                recoveredFromDraft = false,
                                palette = emptyList(),
                                selectedSwatchHex = null,
                                editabilityEditableShapes = 0,
                                editabilityRasterizedLayers = 0,
                                editabilityGroupCount = 0,
                                editabilityWarnings = emptyList(),
                            )
                    )
                }
                refresh()
                renderCommitted()
                val resultObj =
                    runCatching {
                            (Json.parseToJsonElement(applyJson) as? JsonObject)?.get("result") as? JsonObject
                        }
                        .getOrNull()
                val label =
                    when (target) {
                        CraftVectorizeTarget.SMART_OBJECT -> "Saved SVG Smart Layer."
                        CraftVectorizeTarget.SHAPES -> {
                            val shapes = resultObj?.get("editableShapes")?.jsonPrimitive?.intOrNull
                            val rasterized = resultObj?.get("rasterizedLayers")?.jsonPrimitive?.intOrNull ?: 0
                            when {
                                shapes != null && rasterized > 0 ->
                                    "Placed $shapes editable shapes ($rasterized rasterized)."
                                shapes != null && shapes > 0 ->
                                    "Placed $shapes editable vector shapes."
                                else -> "Placed editable Vector Shapes."
                            }
                        }
                        CraftVectorizeTarget.PATHS -> "Placed Vector Work Paths."
                    }
                edit { copy(notice = label) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not place vectorized SVG.") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private fun applySvgPresetFx(preset: CraftSvgFxPreset) {
        val state = _state.value ?: return
        val native = engine ?: return
        if (!state.photo || state.busy) return
        viewModelScope.launch {
            edit { copy(busy = true, error = null) }
            try {
                executeSvgFxPresetOnEngine(native, preset)
                refresh()
                renderCommitted()
                val msg =
                    when (preset) {
                        CraftSvgFxPreset.GOLD_FOIL -> "Applied Gold Foil gradient FX."
                        CraftSvgFxPreset.STICKER_OUTLINE -> "Applied Sticker Outline FX."
                        CraftSvgFxPreset.DROP_SHADOW -> "Applied Drop Shadow FX."
                        CraftSvgFxPreset.OUTER_GLOW -> "Applied Outer Glow FX."
                    }
                edit { copy(notice = msg) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not apply SVG style FX.") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private suspend fun executeSvgFxPresetOnEngine(native: CraftEngine, preset: CraftSvgFxPreset) {
        when (preset) {
            CraftSvgFxPreset.GOLD_FOIL ->
                native.execute(
                    "layer.layerStyle.gradientOverlay",
                    """{"from":"#ffd166","to":"#b87333","opacity":100,"angle":90,"add":true}""",
                )
            CraftSvgFxPreset.STICKER_OUTLINE ->
                native.execute(
                    "layer.layerStyle.stroke",
                    """{"size":14,"position":"outside","color":"#ffffff","add":true}""",
                )
            CraftSvgFxPreset.DROP_SHADOW ->
                native.execute(
                    "layer.layerStyle.dropShadow",
                    """{"color":"#000000","opacity":75,"angle":120,"distance":10,"size":16,"add":true}""",
                )
            CraftSvgFxPreset.OUTER_GLOW ->
                native.execute(
                    "layer.layerStyle.outerGlow",
                    """{"color":"#ffbc42","opacity":88,"blend":"screen","size":22,"add":true}""",
                )
        }
    }

    private fun saveCurrentSvgToVideoOverlays(name: String) {
        val state = _state.value ?: return
        val svg = state.svgStudio.processedSvg ?: state.svgStudio.activeLayerSvg
        if (svg.isNullOrBlank()) {
            edit { copy(notice = "Vectorize an image or select an SVG layer first.") }
            return
        }
        val elements =
            if (!state.svgStudio.processedSvg.isNullOrBlank()) state.svgStudio.elementCount
            else state.svgStudio.activeLayerElements
        viewModelScope.launch {
            try {
                svgOverlayStore.save(name, svg, elements)
                cachedSvgOverlays = svgOverlayStore.list()
                edit {
                    copy(
                        notice = "Saved SVG overlay for Video Studio.",
                        svgStudio = svgStudio.copy(savedOverlays = cachedSvgOverlays),
                    )
                }
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not save SVG overlay.") }
            }
        }
    }

    private fun placeVideoSvgOverlay(overlayId: String) {
        val state = _state.value ?: return
        val item = project ?: return
        val native = engine ?: return
        if (state.photo || state.busy) return
        viewModelScope.launch {
            edit { copy(busy = true, error = null) }
            try {
                val (name, svg) =
                    svgOverlayStore.readSvg(overlayId)
                        ?: error("The saved SVG overlay is no longer available.")
                val pngBytes =
                    withContext(Dispatchers.Default) {
                        CraftEngine.rasterizeSvgPng(svg, maxSide = 1080)
                    }
                val overlayFile =
                    withContext(Dispatchers.IO) {
                        val dir = File(store.directory(item.id), "overlays").apply { mkdirs() }
                        File(dir, "svg-${UUID.randomUUID()}.png").apply { writeBytes(pngBytes) }
                    }
                native.addVideoOverlayMedia(overlayFile.absolutePath, state.time)
                refresh()
                renderCommitted()
                edit { copy(notice = "Placed crisp vector overlay “$name” on V2.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(error = e.message ?: "Could not place vector overlay on timeline.") }
            } finally {
                edit { copy(busy = false) }
            }
        }
    }

    private fun vectorizeVideoFrameOverlay(mode: CraftVectorizeMode, stripBackground: Boolean) {
        val state = _state.value ?: return
        val item = project ?: return
        val native = engine ?: return
        if (state.photo || state.busy) return
        val cfg = workshopCredentials.unlimitedSvg.value
        val localBundle = UnlimitedSvgLocalStore.currentInstalled(getApplication())
        if (!cfg.isReady(localBundle)) {
            _openAiModelsEvents.tryEmit(Unit)
            return
        }
        val sessionToken = nativeSessionId
        svgStreamJob?.cancel()
        svgStopKeepFlag.set(false)
        UnlimitedSvgVectorizeHost.start(
            context = getApplication(),
            title = "Vectorizing video frame",
            targetTokens = 8_192,
            subtitle = "Capturing video frame for Unlimited-SVG…",
            pauseAndSave = { action(CraftAction.StopVectorizeKeep) },
            cancel = { action(CraftAction.CancelVectorize) },
        )
        svgStreamJob =
            viewModelScope.launch {
                try {
                    edit {
                        copy(
                            error = null,
                            notice = null,
                            svgStudio =
                                svgStudio.copy(
                                    running = true,
                                    statusText = "Capturing video frame for Unlimited-SVG…",
                                    streamedTokens = 0,
                                    elementCount = 0,
                                ),
                        )
                    }
                    val prepared = native.prepareSvgInput("canvas", videoTime = state.time)
                    if (engine !== native || nativeSessionId != sessionToken) return@launch
                    val streamResult =
                        unlimitedSvgClient.streamVectorize(
                            paddedPngBytes = prepared.pngBytes,
                            temperature = mode.defaultTemp,
                            stopKeepFlag = svgStopKeepFlag,
                            onProgress = { progress ->
                                UnlimitedSvgVectorizeHost.update(
                                    subtitle = if (progress.tokens > 0) "Vectorizing frame…" else null,
                                    tokens = progress.tokens,
                                    targetTokens = 8_192,
                                    elements = progress.elements,
                                    tokPerSec = progress.tokPerSec,
                                )
                                edit {
                                    copy(
                                        svgStudio =
                                            svgStudio.copy(
                                                statusText =
                                                    "Vectorizing frame… ${progress.elements} paths (${progress.tokens} tok)",
                                                streamedTokens = progress.tokens,
                                                elementCount = progress.elements,
                                                byteCount = progress.bytes,
                                            )
                                    )
                                }
                            },
                        )
                    if (engine !== native || nativeSessionId != sessionToken) return@launch
                    edit {
                        copy(
                            svgStudio =
                                svgStudio.copy(statusText = "Rasterizing crisp transparent overlay…")
                        )
                    }
                    val processed =
                        withContext(Dispatchers.Default) {
                            CraftEngine.processSvg(
                                rawText = streamResult.rawText,
                                geometryJson = prepared.geometryJson,
                                stripBackground = stripBackground,
                                simplifyDecimals = true,
                                minPathLen = 10,
                                partial = !streamResult.complete,
                            )
                        }
                    val pngBytes =
                        withContext(Dispatchers.Default) {
                            CraftEngine.rasterizeSvgPng(processed.svg, maxSide = 1080)
                        }
                    val overlayFile =
                        withContext(Dispatchers.IO) {
                            val dir = File(store.directory(item.id), "overlays").apply { mkdirs() }
                            File(dir, "frame-svg-${UUID.randomUUID()}.png").apply {
                                writeBytes(pngBytes)
                            }
                        }
                    svgOverlayStore.save(
                        name = "${item.title.substringBeforeLast('.').take(24)} Vector",
                        svg = processed.svg,
                        elementCount = processed.elementCount.toInt(),
                    )
                    cachedSvgOverlays = svgOverlayStore.list()
                    native.addVideoOverlayMedia(overlayFile.absolutePath, state.time)
                    refresh()
                    renderCommitted()
                    edit {
                        copy(
                            notice = "Placed vectorized frame overlay (${processed.elementCount} paths) on V2.",
                            svgStudio =
                                svgStudio.copy(
                                    running = false,
                                    statusText = null,
                                    savedOverlays = cachedSvgOverlays,
                                ),
                        )
                    }
                    UnlimitedSvgVectorizeHost.finish(
                        context = getApplication(),
                        completionTitle = "Video frame vectorized",
                        completionBody = "Placed ${processed.elementCount} vector paths on V2.",
                    )
                } catch (e: CancellationException) {
                    UnlimitedSvgVectorizeHost.finish(getApplication())
                    throw e
                } catch (e: Exception) {
                    UnlimitedSvgVectorizeHost.finish(
                        context = getApplication(),
                        completionTitle = "Video vectorize interrupted",
                        completionBody = e.message?.take(120) ?: "Open Hearth Editor to retry.",
                    )
                    edit {
                        copy(
                            error = e.message ?: "Could not vectorize video frame.",
                            svgStudio = svgStudio.copy(running = false, statusText = null),
                        )
                    }
                }
            }
    }

    private fun runWorkshopVectorizeRecipe(title: String, recipe: CraftEditRecipe) {
        if (recipe.hasUnsupportedVectorSteps()) {
            val message = aiText(language,
                "Run tracing separately from other edits. Only a supported finishing effect can follow it.",
                "شغّل التتبع بشكل منفصل. يمكن إضافة تأثير نهائي مدعوم فقط.", "请单独运行描摹。之后只能添加受支持的最终效果。")
            if (_assistantVisible.value) _assistant.update { it.copy(error = message) }
            else edit { copy(error = message) }
            return
        }
        val vecStep = recipe.steps.firstOrNull { it.tool == CraftRecipeTool.PHOTO_VECTORIZE } ?: return
        val option = vecStep.option ?: "logo"
        val (mode, scope) =
            when (option) {
                "diagram" -> CraftVectorizeMode.DIAGRAM to CraftVectorizeScope.CANVAS
                "sketch" -> CraftVectorizeMode.SKETCH to CraftVectorizeScope.CANVAS
                "poster" -> CraftVectorizeMode.POSTER to CraftVectorizeScope.CANVAS
                "sticker" -> CraftVectorizeMode.LOGO to CraftVectorizeScope.CUTOUT
                else -> CraftVectorizeMode.LOGO to CraftVectorizeScope.CANVAS
            }
        val fxOption = recipe.steps.firstOrNull { it.tool == CraftRecipeTool.PHOTO_LAYER_FX }?.option
        val followUpFx =
            when (fxOption) {
                "gold_gradient" -> CraftSvgFxPreset.GOLD_FOIL
                "outline" -> CraftSvgFxPreset.STICKER_OUTLINE
                "drop_shadow" -> CraftSvgFxPreset.DROP_SHADOW
                "outer_glow" -> CraftSvgFxPreset.OUTER_GLOW
                else -> null
            }
        closeAssistant()
        edit {
            copy(
                svgStudio =
                    svgStudio.copy(
                        mode = mode,
                        scope = scope,
                        temperature = mode.defaultTemp,
                        stripBackground = scope == CraftVectorizeScope.CUTOUT || mode.autoStripBg,
                        openPanelToken = svgStudio.openPanelToken + 1,
                    )
            )
        }
        val svgReady =
            workshopCredentials.unlimitedSvg.value.isReady(
                UnlimitedSvgLocalStore.currentInstalled(getApplication())
            )
        if (!svgReady) {
            edit {
                copy(
                    notice = "Install Unlimited-SVG (On-Device JNI) in AI models to run “$title”."
                )
            }
            return
        }
        startPhotoVectorize(
            mode = mode,
            scope = scope,
            temperature = mode.defaultTemp,
            stripBackground = scope == CraftVectorizeScope.CUTOUT || mode.autoStripBg,
            simplifyPaths = true,
            onCompleted = { _, _ ->
                applyVectorizeResult(
                    target = CraftVectorizeTarget.SMART_OBJECT,
                    layerName = title.take(48).ifBlank { "Vectorized SVG" },
                    followUpFx = followUpFx,
                )
            },
        )
    }

    // ---- LayerGen (cocktailpeanut/layergen · Ming-Image 0.2 Design-Layer) ----

    private fun probeLayerGenServer() {
        val cfg = workshopCredentials.layerGen.value
        if (!cfg.configured) return
        viewModelScope.launch {
            try {
                val health = layerGenClient.testHealth(cfg)
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                configured = true,
                                serverLabel = cfg.hostLabel,
                                deviceLabel = "${health.device} (${health.memoryProfile})",
                                supportsFast = health.supportsFast,
                                speed = if (!health.supportsFast && layerGen.speed == "fast") "exact" else layerGen.speed,
                                lastError = null,
                            )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                lastError = e.message?.take(220) ?: "Could not reach LayerGen server.",
                            )
                    )
                }
            }
        }
    }

    private fun cancelLayerGenSplit() {
        val activeId = _state.value?.layerGen?.activeJobId
        edit {
            copy(
                layerGen =
                    layerGen.copy(
                        cancelling = true,
                        stageText = "Cancelling LayerGen split…",
                    )
            )
        }
        if (!activeId.isNullOrBlank()) {
            viewModelScope.launch {
                runCatching { layerGenClient.cancelJob(activeId) }
            }
        }
        layerGenJob?.cancel()
    }

    private fun startLayerGenSplit() {
        val current = _state.value ?: return
        if (!current.photo || current.busy || current.layerGen.running || layerGenJob?.isActive == true) return
        if (draftCount() != 0) {
            edit { copy(error = "Apply or cancel staged edits before splitting into layers.") }
            return
        }
        val cfg = workshopCredentials.layerGen.value
        if (!cfg.configured) {
            edit {
                copy(
                    layerGen = layerGen.copy(lastError = "Configure your LayerGen server URL in Settings → AI models first."),
                )
            }
            return
        }
        val item = project ?: return
        val native = engine ?: return
        val lg = current.layerGen
        val planLines =
            if (lg.usePlanMode) lg.planText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            else emptyList()
        if (lg.usePlanMode && planLines.isEmpty()) {
            edit {
                copy(
                    layerGen = layerGen.copy(lastError = "Enter at least one layer description per line, or switch to Auto / Prompt mode."),
                )
            }
            return
        }
        val requestedLayers = if (planLines.isNotEmpty()) planLines.size.coerceIn(1, 32) else lg.layers.coerceIn(1, 32)
        val parsedSeed = lg.seedText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        if (lg.seedText.isNotBlank() && (parsedSeed == null || parsedSeed !in 0L..9_007_199_254_740_991L)) {
            edit { copy(layerGen = layerGen.copy(lastError = "Seed must be a positive integer (0..9007199254740991).")) }
            return
        }

        val startedMs = System.currentTimeMillis()
        UnlimitedSvgVectorizeHost.start(
            context = getApplication(),
            title = "LayerGen · Splitting into $requestedLayers layers",
            targetTokens = 0,
            subtitle = "Uploading image to ${cfg.hostLabel}…",
            showPauseAction = false,
            cancel = { action(CraftAction.CancelLayerGenSplit) },
        )

        layerGenJob = viewModelScope.launch {
            val tempFiles = mutableListOf<File>()
            var remoteJobId: String? = null
            try {
                edit {
                    copy(
                        busy = true,
                        error = null,
                        notice = null,
                        layerGen =
                            layerGen.copy(
                                running = true,
                                cancelling = false,
                                stageText = "Exporting canvas PNG…",
                                elapsedSeconds = 0,
                                lastError = null,
                                activeJobId = null,
                            ),
                    )
                }

                // 1. Probe health so we know GPU + whether "fast" (EasyCache) is supported (MLX is exact-only).
                val health = runCatching { layerGenClient.testHealth(cfg) }.getOrNull()
                val effectiveSpeed =
                    if (lg.speed == "fast" && health != null && !health.supportsFast) "exact"
                    else lg.speed
                if (health != null) {
                    edit {
                        copy(
                            layerGen =
                                layerGen.copy(
                                    deviceLabel = "${health.device} (${health.memoryProfile})",
                                    supportsFast = health.supportsFast,
                                    speed = effectiveSpeed,
                                )
                        )
                    }
                }

                // 2. Export full flattened canvas PNG in Rust (zero Kotlin pixel decoding!).
                val exportDir = withContext(Dispatchers.IO) { store.exportDirectory(item.id) }
                val inputPngFile = File(exportDir, "layergen-input-${UUID.randomUUID()}.png")
                tempFiles += inputPngFile
                val inputPngBytes = withContext(Dispatchers.IO) {
                    native.export(inputPngFile.absolutePath, "png", "{}")
                    require(inputPngFile.isFile && inputPngFile.length() > 0) {
                        "Failed to export canvas PNG for LayerGen."
                    }
                    inputPngFile.readBytes()
                }
                currentCoroutineContext().ensureActive()

                // 3. Submit multipart job to cocktailpeanut/layergen (/studio/jobs).
                edit {
                    copy(
                        layerGen = layerGen.copy(stageText = "Uploading to ${cfg.hostLabel}…"),
                    )
                }
                val request = LayerGenSplitRequest(
                    layers = requestedLayers,
                    resolution = lg.resolution,
                    speed = effectiveSpeed,
                    prompt = if (lg.usePlanMode) "" else lg.prompt.trim(),
                    planLines = planLines,
                    seed = parsedSeed,
                )
                val submitted = layerGenClient.submitSplitJob(inputPngBytes, request)
                remoteJobId = submitted.id
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                activeJobId = submitted.id,
                                stageText = "Queued on ${health?.device ?: cfg.hostLabel}…",
                            ),
                    )
                }

                // 4. Poll /studio/jobs/{id} until done / error / interrupted.
                var finished: LayerGenJobResponse? = null
                var consecutivePollErrors = 0
                while (finished == null) {
                    currentCoroutineContext().ensureActive()
                    val elapsed = ((System.currentTimeMillis() - startedMs) / 1000L).toInt().coerceAtLeast(0)
                    val polled = try {
                        val resp = layerGenClient.pollJob(submitted.id)
                        consecutivePollErrors = 0
                        resp
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        consecutivePollErrors++
                        if (consecutivePollErrors >= 8) throw e
                        edit {
                            copy(
                                layerGen =
                                    layerGen.copy(
                                        stageText = "Reconnecting to ${cfg.hostLabel}…",
                                        elapsedSeconds = elapsed,
                                    )
                            )
                        }
                        delay(2_000)
                        continue
                    }
                    when (polled.state) {
                        "done" -> {
                            require(polled.images.isNotEmpty()) { "LayerGen completed without returning any layer images." }
                            finished = polled
                        }
                        "error", "interrupted" -> {
                            error(polled.error?.takeIf { it.isNotBlank() } ?: "LayerGen split was interrupted on the server.")
                        }
                        else -> {
                            val label = if (polled.state == "queued") "Queued on server…" else "Separating $requestedLayers layers…"
                            UnlimitedSvgVectorizeHost.update(
                                subtitle = "$label (${elapsed / 60}:${(elapsed % 60).toString().padStart(2, '0')})",
                            )
                            edit {
                                copy(
                                    layerGen = layerGen.copy(stageText = label, elapsedSeconds = elapsed),
                                )
                            }
                            delay(1_500)
                        }
                    }
                }

                // 5. Download all transparent RGBA PNG layers into project private exports folder.
                val doneJob = requireNotNull(finished)
                val labels = deriveLayerGenLabels(planLines, doneJob.images)
                val stagedLayers = mutableListOf<Pair<String, File>>()
                doneJob.images.forEachIndexed { idx, asset ->
                    currentCoroutineContext().ensureActive()
                    val stepMsg = "Downloading layer ${idx + 1}/${doneJob.images.size}…"
                    val elapsed = ((System.currentTimeMillis() - startedMs) / 1000L).toInt().coerceAtLeast(0)
                    UnlimitedSvgVectorizeHost.update(subtitle = stepMsg)
                    edit { copy(layerGen = layerGen.copy(stageText = stepMsg, elapsedSeconds = elapsed)) }
                    val pngBytes = layerGenClient.downloadLayerPng(asset.url)
                    val outFile = File(exportDir, "layergen-${doneJob.id.take(8)}-${idx + 1}.png")
                    tempFiles += outFile
                    withContext(Dispatchers.IO) { outFile.writeBytes(pngBytes) }
                    stagedLayers += labels[idx] to outFile
                }

                // 6. Place every transparent PNG as an unlocked, aligned Pixel layer in PhotoCraft
                //    in REVERSE order (bottom background first -> top foreground last).
                val elapsedPlace = ((System.currentTimeMillis() - startedMs) / 1000L).toInt().coerceAtLeast(0)
                UnlimitedSvgVectorizeHost.update(subtitle = "Importing ${stagedLayers.size} layers into PhotoCraft…")
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                stageText = "Importing ${stagedLayers.size} layers into PhotoCraft…",
                                elapsedSeconds = elapsedPlace,
                            ),
                    )
                }

                withContext(NonCancellable) {
                    native.transaction {
                        val beforeSnap = Json.parseToJsonElement(native.inspect()).jsonObject
                        val canvasW = beforeSnap["width"]?.jsonPrimitive?.intOrNull ?: current.width
                        val canvasH = beforeSnap["height"]?.jsonPrimitive?.intOrNull ?: current.height
                        val hadLockedBg = current.layers.any { it.isBackground }
                        val origVisibleIds = current.layers.filter { it.visible }.mapNotNull { it.id.toULongOrNull() }
                        if (lg.hideOriginalAfterSplit && hadLockedBg) {
                            runCatching { native.execute("layer.new.layerFromBackground", "{}") }
                        }
                        val scalePct = computeLayerGenPlaceScalePercent(canvasW, canvasH, doneJob.width, doneJob.height)
                        val placeParams = buildJsonObject {
                            put("scale", scalePct)
                            put("smartObject", false)
                            put("approveHighMemory", true)
                        }.toString()
                        for ((layerLabel, file) in stagedLayers.asReversed()) {
                            val placedRaw = native.placeMedia(file.absolutePath, placeParams)
                            val placedId = runCatching {
                                val docObj = Json.parseToJsonElement(placedRaw).jsonObject["document"]?.jsonObject
                                    ?: Json.parseToJsonElement(placedRaw).jsonObject
                                docObj["activeLayer"]?.jsonPrimitive?.longOrNull
                            }.getOrNull()
                            if (placedId != null) {
                                val renameJson = buildJsonObject {
                                    put("layer", placedId)
                                    put("name", layerLabel)
                                }.toString()
                                runCatching { native.execute("layer.renameLayer", renameJson) }
                            }
                        }
                        if (lg.hideOriginalAfterSplit) {
                            origVisibleIds.forEach { origId ->
                                runCatching {
                                    native.execute("layer.setProps", """{"layer":$origId,"visible":false}""")
                                }
                            }
                        }
                    }
                }

                refresh()
                renderCommitted()
                touch()
                val totalSec = ((System.currentTimeMillis() - startedMs) / 1000L).toInt().coerceAtLeast(1)
                edit {
                    copy(
                        notice = "LayerGen split ready · ${stagedLayers.size} transparent layers added (${totalSec}s). Drag any layer in Position!",
                        layerGen =
                            layerGen.copy(
                                running = false,
                                cancelling = false,
                                stageText = null,
                                elapsedSeconds = totalSec,
                                lastSplitCount = stagedLayers.size,
                                lastError = null,
                                activeJobId = null,
                            ),
                    )
                }
            } catch (e: CancellationException) {
                remoteJobId?.let { jid ->
                    withContext(NonCancellable) { runCatching { layerGenClient.cancelJob(jid) } }
                }
                edit {
                    copy(
                        layerGen =
                            layerGen.copy(
                                running = false,
                                cancelling = false,
                                stageText = null,
                                activeJobId = null,
                            ),
                    )
                }
            } catch (e: Exception) {
                val msg = e.message?.take(260) ?: "LayerGen split failed."
                edit {
                    copy(
                        error = msg,
                        layerGen =
                            layerGen.copy(
                                running = false,
                                cancelling = false,
                                stageText = null,
                                lastError = msg,
                                activeJobId = null,
                            ),
                    )
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    tempFiles.forEach { runCatching { if (it.exists()) it.delete() } }
                }
                UnlimitedSvgVectorizeHost.finish(getApplication())
                edit { copy(busy = false) }
            }
        }
    }

    private fun showAllHiddenPhotoLayers() {
        val current = _state.value ?: return
        if (!current.photo || current.busy || drafts.isNotEmpty()) return
        val hiddenIds = current.layers.filter { !it.visible }.mapNotNull { it.id.toULongOrNull() }
        if (hiddenIds.isEmpty()) return
        operation {
            val native = requireEngine()
            native.transaction {
                for (id in hiddenIds) {
                    runCatching {
                        native.execute("layer.setProps", """{"layer":$id,"visible":true}""")
                    }
                }
            }
            refresh()
            renderCommitted()
            edit { copy(notice = "Restored visibility for ${hiddenIds.size} hidden layer(s).") }
        }
    }

    private fun applyPhotoPresetDirect(title: String, recipe: CraftEditRecipe) {
        val current = _state.value ?: return
        if (!current.photo || current.busy || recipe.kind != MediaProjectKind.PHOTO) return
        if (recipe.steps.any { it.tool == CraftRecipeTool.PHOTO_VECTORIZE }) {
            runWorkshopVectorizeRecipe(title, recipe)
            return
        }
        viewModelScope.launch {
            try {
                val native = requireEngine()
                val ticket = generation
                val replacing = drafts.isNotEmpty() || hasBaseTrackedDraft()
                edit { copy(busy = true, error = null) }
                val capture = captureCommittedPhotoContext()
                val toolboxResult = CraftPhotoAgent.toolbox(capture.context.catalog, capture.inspection, workshopFormats = true)
                val ready = toolboxResult as? CraftPhotoAgentToolbox.Ready
                    ?: error((toolboxResult as CraftPhotoAgentToolbox.Blocked).reason)
                val candidate = CraftRecipeCompiler.photo(recipe, ready.toolbox, title)
                if (candidate.edits.isEmpty()) {
                    edit { copy(busy = false, notice = "“$title” makes no changes on this photo.") }
                    return@launch
                }
                val nextDrafts = linkedMapOf<String, CraftEdit>()
                val nextParams = mutableMapOf<String, String>()
                candidate.edits.forEachIndexed { idx, step ->
                    val key = if (step.commandId in nextDrafts) "${step.commandId}#preset$idx" else step.commandId
                    nextDrafts[key] = CraftEdit(step.commandId, step.parameters)
                    nextParams[step.commandId] = step.parameters.toString()
                    if (craftUsesIntensity(step.commandId)) nextParams["${step.commandId}:intensity"] = "100"
                }
                // PhotoCraft renders on a fork. Do not clear a valid preview for a rejected recipe.
                val rendered = native.preview(nextDrafts.values.toList(), current.revision.toULong(),
                    current.time, 720).asImageBitmap()
                if (engine !== native || project?.id != current.projectId) return@launch
                check(generation == ticket && _state.value?.revision == current.revision) {
                    "The photo changed. Preview the preset again."
                }
                if (replacing) cancel()
                else {
                    cancelPreviewWork()
                    generation++
                }
                drafts.putAll(nextDrafts)
                lastGestureDraftKeys = emptyList()
                undoneDrafts.clear()
                edit {
                    copy(
                        busy = false,
                        draftCount = draftCount(),
                        image = rendered,
                        draftBeforeImage = null,
                        parameters = nextParams,
                        previewBusy = false,
                        previewReady = true,
                        notice = aiText(language, "Previewing “$title” · tap Apply to keep.",
                            "معاينة «$title» · اضغط تطبيق للحفظ.", "正在预览“$title”，点按应用以保留。"),
                    )
                }
                record(CraftTracePhase.PREVIEW_RENDERED)
                persistWorkspaceDraftAsync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { copy(busy = false, error = e.message?.take(240) ?: "Could not preview preset “$title”.") }
            }
        }
    }

    private fun saveCurrentPhotoEditsAsRecipe(name: String) {
        val repo = recipeRepository
        if (repo == null) {
            edit { copy(error = "Storage is still opening. Try saving again in a moment.") }
            return
        }
        val cleanName = name.filter { !it.isISOControl() }.trim().take(100)
        if (cleanName.isBlank()) {
            edit { copy(error = "Enter a name for your preset.") }
            return
        }
        val staged = drafts.values.toList()
        val conversion = convertPhotoDraftsToRecipe(staged)
        val recipe = conversion.recipe
        if (recipe == null) {
            edit {
                copy(
                    error = "Current edits cannot be saved as a reusable preset yet. Adjust exposure, color, filters, or transforms first.",
                )
            }
            return
        }
        viewModelScope.launch {
            val record = SavedCraftRecipe(
                id = "preset-${UUID.randomUUID()}",
                name = cleanName,
                collection = CraftRecipeCollection.TEMPLATE,
                recipe = recipe,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            when (val res = repo.upsert(record)) {
                is DataResult.Success -> {
                    val skippedNote =
                        if (conversion.skippedCommands.isNotEmpty())
                            " (${conversion.skippedCommands.size} non-preset step skipped)"
                        else ""
                    edit { copy(notice = "Saved preset “$cleanName” (${conversion.convertedCount} steps)$skippedNote.") }
                }
                is DataResult.Failure ->
                    edit { copy(error = res.error.message.ifBlank { "Could not save preset." }) }
            }
        }
    }

    private fun deleteSavedPhotoRecipe(id: String) {
        val repo = recipeRepository ?: return
        viewModelScope.launch {
            when (val res = repo.delete(id)) {
                is DataResult.Success -> edit { copy(notice = "Removed saved preset.") }
                is DataResult.Failure -> edit { copy(error = res.error.message.ifBlank { "Could not delete preset." }) }
            }
        }
    }

    override fun onCleared() {
        projectEditJob?.cancel()
        projectEditJob = null
        clearVideoCopy()
        layerGenJob?.cancel()
        UnlimitedSvgVectorizeHost.finish(getApplication())
        assistantDecision.release()
        UnlimitedSvgLocalRuntime.release()
        ownedSession?.let { owner ->
            owner.waitForViewModel.set(true)
            val parent = viewModelScope.coroutineContext[Job]
            if (parent == null) owner.viewModelDrained.complete(Unit)
            else parent.invokeOnCompletion { owner.viewModelDrained.complete(Unit) }
        }
        closeEngine()
    }
}

private fun idValue(id: String): JsonElement =
    id.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(id)

internal fun craftExtension(format: String) =
    when (format) {
        "h264",
        "hevc" -> "mp4"
        "prores",
        "dnxhr",
        "apv",
        "mjpeg" -> "mov"
        "mxf-op1a",
        "mxf-opatom" -> "mxf"
        "aiff" -> "aif"
        "svg_png" -> "png"
        "layers_zip", "batch_zip" -> "zip"
        else -> format
    }

internal fun craftMime(extension: String) =
    when (extension) {
        "png" -> "image/png"
        "jpg",
        "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "zip" -> "application/zip"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "wav" -> "audio/wav"
        "aif" -> "audio/aiff"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }
