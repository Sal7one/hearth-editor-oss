package com.sal7one.heartheditor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.hearth.core.automation.TemplateCandidate
import dev.hearth.core.data.*
import dev.hearth.core.model.*
import dev.hearth.core.navigation.*
import dev.hearth.editor.core.AddGeneratedPhotoLayer
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.PhotoLayers
import dev.hearth.editor.core.PhotoLinkRef
import dev.hearth.editor.core.PhotoTextStyle
import dev.hearth.editor.core.ProjectCheckpoint
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectDocumentCodec
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.timelineSequencePlan
import dev.hearth.feature.photo.*
import dev.hearth.feature.photo.LayerBox
import dev.hearth.feature.photo.PhotoExportFormat
import dev.hearth.feature.photo.PhotoExportSettings
import dev.hearth.feature.settings.PreferenceChange
import dev.hearth.feature.workflows.StudioAction
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** Application adapter: platform I/O is here; screens and reusable state live in common Kotlin. */
internal class EditorViewModel(application: Application, private val saved: SavedStateHandle) :
    AndroidViewModel(application) {
    val projectStore = ProjectStore(application)
    private val photo = PhotoPipeline(projectStore)
    private val adjustmentPreview =
        PhotoAdjustmentPreview(
            viewModelScope,
            photo,
            { base ->
                session.value.project == base &&
                    !session.value.busy &&
                    navigation.value.current.screen in
                        setOf(Screen.PHOTO, Screen.PHOTO_CROP, Screen.PHOTO_LAYERS)
            },
        )
    val photoAdjustmentRender: StateFlow<PhotoDraftFrame<Bitmap>>
        get() = adjustmentPreview.state

    fun previewPhotoAdjustment(base: EditorProject, edit: dev.hearth.editor.core.PhotoEdit?) {
        adjustmentPreview.request(base, edit)
    }

    fun previewPhotoDocument(base: EditorProject, document: EditorProject?, owner: Screen) {
        // A disposed page must not clear the next page's preview of the same project.
        if (navigation.value.current.screen != owner || session.value.project != base) return
        adjustmentPreview.requestDocument(base, document)
    }

    /** Explicit Apply must match the exact current candidate that produced the reviewed pixels. */
    fun applyPhotoDraft(
        base: EditorProject,
        command: DocumentCommand,
        expectedRevision: String = ProjectRevision.of(base),
        onComplete: (Boolean) -> Unit = {},
        onSaved: () -> Unit = {},
    ) {
        if (
            session.value.busy ||
                session.value.project != base ||
                expectedRevision != ProjectRevision.of(base)
        ) {
            onComplete(false)
            return
        }
        val reviewed = adjustmentPreview.state.value
        if (!PhotoDraftContract.reviewed(base, command, reviewed)) {
            adjustmentPreview.reject("Wait for the current preview, or review the draft again")
            onComplete(false)
            return
        }
        changePhoto(
            base,
            command,
            retainPreview = true,
            preparedImage = reviewed.image,
            onComplete = onComplete,
        ) {
            draftChanged(false)
            onSaved()
        }
    }

    private val localAssistantDelegate = lazy {
        LocalEditCoordinator(
            getApplication(),
            viewModelScope,
            projectStore,
            { base ->
                session.value.project == base &&
                    !draftDirty.value &&
                    !adapterBusy &&
                    navigation.value.current.screen in setOf(Screen.PHOTO, Screen.VIDEO)
            },
            { busy ->
                mutableSession.update {
                    if (busy) it.copy(working = "Local assistant")
                    else if (it.working == "Local assistant") it.copy(working = null) else it
                }
            },
            { base, committed, image ->
                if (session.value.project == base) {
                    adjustmentPreview.clear()
                    mutableSession.update {
                        it.copy(project = committed, image = image ?: it.image)
                    }
                    draftChanged(false)
                    viewModelScope.launch { refresh() }
                    message("Saved reviewed request. Undo reverses it.")
                }
            },
        )
    }
    val localAssistant: LocalEditCoordinator
        get() = localAssistantDelegate.value

    private val photoExport by lazy { PhotoExportWriter(getApplication(), projectStore, photo) }
    private val exportEstimator = PhotoExportEstimator(viewModelScope)

    /** P05's measured size line; null until a choice has been encoded once. */
    val photoExportEstimate: StateFlow<PhotoExportEstimator.Entry?>
        get() = exportEstimator.state

    /** Measures [settings] on a private copy of the displayed render of [project]. */
    fun estimatePhotoExport(project: EditorProject, settings: PhotoExportSettings) {
        val current = session.value
        if (current.busy || current.project != project) return
        val image = current.image ?: return
        val copy = image.copy(Bitmap.Config.ARGB_8888, false) ?: return
        exportEstimator.request(project, copy, settings)
    }

    private val layerIntake = PhotoLayerIntake(projectStore, photo)
    val templateApply = TemplateApplyAdapter(projectStore, photo)
    private val bundleExport = ProjectBundleExport(application, projectStore, photo)
    private val mutableSession =
        MutableStateFlow(EditorSessionState(draftGeneration = saved["draftGeneration"] ?: 0))
    val session: StateFlow<EditorSessionState> = mutableSession.asStateFlow()
    private val mutableNavigation =
        MutableStateFlow(NavigationState.restore(saved["navigation"] ?: ""))
    val navigation: StateFlow<NavigationState> = mutableNavigation.asStateFlow()
    private val mutableRepositories = MutableStateFlow<HearthRepositories?>(null)
    val repositories: StateFlow<HearthRepositories?> = mutableRepositories.asStateFlow()
    private val mutableRepositoryOpenError = MutableStateFlow<String?>(null)
    val repositoryOpenError: StateFlow<String?> = mutableRepositoryOpenError.asStateFlow()
    private var repositoryOpening = false
    private var preferencesObserver: Job? = null
    private val preferencesWrite = Mutex()
    private val messagesChannel =
        kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val messages = messagesChannel.receiveAsFlow()
    private val shareChannel =
        kotlinx.coroutines.channels.Channel<PreparedShare>(
            kotlinx.coroutines.channels.Channel.BUFFERED
        )
    val shares = shareChannel.receiveAsFlow()
    private var database: AndroidHearthStore? = null
    private var openJob: Job? = null
    private var openGeneration = 0L
    private var externalInFlight = false
    private var navigationGeneration = saved.get<Long>("navigationGeneration") ?: 0L
    private val pickerRequests =
        OsPickerRequests(
            (saved.get<Any?>("osPickerRequest") as? List<*>)
                ?.takeIf { it.size == 7 && it.all { value -> value is String } }
                ?.map { it as String }
        )
    private val mutablePickerRequest = MutableStateFlow(pickerRequests.pending)
    val pickerRequest: StateFlow<OsPickerRequest?> = mutablePickerRequest.asStateFlow()
    private var adapterBusy = false
    private val mutableAdapterBusy = MutableStateFlow(false)
    val adapterBusyState: StateFlow<Boolean> = mutableAdapterBusy.asStateFlow()
    private var studioSaving = false

    private fun publishPickerRequest() {
        saved["osPickerRequest"] = pickerRequests.pending?.encode()
        mutablePickerRequest.value = pickerRequests.pending
    }

    fun prepareImportPicker(kind: OsPickerKind) {
        require(
            kind != OsPickerKind.PHOTO_EXPORT &&
                kind != OsPickerKind.PROJECT_EXPORT &&
                kind != OsPickerKind.AUDIO_IMPORT &&
                kind != OsPickerKind.VIDEO_CLIP_IMPORT
        )
        if (kind == OsPickerKind.PROJECT_IMPORT && !BuildConfig.PROJECT_BUNDLE_AVAILABLE) {
            message("Editable project files are unavailable in this build")
            return
        }
        if (repositories.value == null) {
            message(OsPickerCopy(session.value.preferences.language).storageUnavailable)
            return
        }
        if (session.value.busy || adapterBusy || pendingExit.value != null) return
        if (
            !pickerRequests.begin(
                OsPickerRequest(
                    UUID.randomUUID().toString(),
                    kind,
                    navigationGeneration,
                    originKey = currentOriginKey(),
                )
            )
        ) {
            message(OsPickerCopy(session.value.preferences.language).pending)
            return
        }
        publishPickerRequest()
    }

    fun preparePhotoExportPicker(
        project: EditorProject,
        settings: PhotoExportSettings = PhotoExportSettings.LEGACY_PNG,
    ) {
        if (repositories.value == null) {
            message(OsPickerCopy(session.value.preferences.language).storageUnavailable)
            return
        }
        if (
            session.value.busy ||
                adapterBusy ||
                pendingExit.value != null ||
                pickerRequests.pending != null
        ) {
            message(OsPickerCopy(session.value.preferences.language).pending)
            return
        }
        // An earlier app version may have left a snapshot without a restorable launcher request.
        // This new explicit Export action owns a fresh snapshot; never pair the old one with it.
        if (saved.get<Any?>(PHOTO_EXPORT_SNAPSHOT) != null) takePhotoExport()
        if (!preparePhotoExport(project)) return
        exportEstimator.cancel()
        // The chosen format, size and metadata travel with the frozen document across process
        // death.
        saved[PHOTO_EXPORT_SETTINGS] = settings.encode()
        val name =
            project.title.take(240).map { if (it.isISOControl()) '_' else it }.joinToString("") +
                "." +
                settings.format.extension
        check(
            pickerRequests.begin(
                OsPickerRequest(
                    UUID.randomUUID().toString(),
                    OsPickerKind.PHOTO_EXPORT,
                    navigationGeneration,
                    fileName = name,
                    originKey = currentOriginKey(),
                )
            )
        )
        publishPickerRequest()
    }

    /**
     * Freezes the committed revision of [project] before the system picker leaves this Activity;
     * the saved `.hearthproj` contains exactly that revision even if the photo changes meanwhile.
     */
    fun prepareProjectBundlePicker(project: EditorProject) {
        if (!BuildConfig.PROJECT_BUNDLE_AVAILABLE) return
        if (
            repositories.value == null ||
                session.value.busy ||
                adapterBusy ||
                pendingExit.value != null ||
                pickerRequests.pending != null
        ) {
            message(OsPickerCopy(session.value.preferences.language).pending)
            return
        }
        if (saved.get<Any?>(PROJECT_BUNDLE_SNAPSHOT) != null) takeProjectBundle()
        viewModelScope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { projectStore.open(project.id) }
                check(stored.project == project && stored.revision >= 0) {
                    "This photo changed or cannot be exported here. Reopen it and try again."
                }
                val snapshot =
                    ProjectDocumentCodec.encode(ProjectCheckpoint(stored.revision, stored.project))
                        .encodeToByteArray()
                require(snapshot.size <= MAX_PHOTO_EXPORT_BYTES) {
                    "This photo has too much edit history to save as a project"
                }
                if (pickerRequests.pending != null) return@launch
                saved[PROJECT_BUNDLE_SNAPSHOT] = snapshot
                val name =
                    project.title
                        .take(230)
                        .map { if (it.isISOControl()) '_' else it }
                        .joinToString("") + ".hearthproj"
                check(
                    pickerRequests.begin(
                        OsPickerRequest(
                            UUID.randomUUID().toString(),
                            OsPickerKind.PROJECT_EXPORT,
                            navigationGeneration,
                            fileName = name,
                            originKey = currentOriginKey(),
                        )
                    )
                )
                publishPickerRequest()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                saved.remove<Any?>(PROJECT_BUNDLE_SNAPSHOT)
                message(error.message ?: "Cannot prepare this project file")
            }
        }
    }

    /**
     * Consume on every picker return, including cancellation; never fall back to a newer document.
     */
    private fun takeProjectBundle(): ProjectCheckpoint? {
        val snapshot = saved.remove<Any?>(PROJECT_BUNDLE_SNAPSHOT) ?: return null
        return try {
            require(snapshot is ByteArray && snapshot.size in 1..MAX_PHOTO_EXPORT_BYTES)
            val read =
                ProjectDocumentCodec.read(snapshot.decodeToString(throwOnInvalidSequence = true))
            (read as? dev.hearth.editor.core.DocumentRead.Opened)?.checkpoint
                ?: error("The pending project export is unavailable. Choose it again.")
        } catch (error: Exception) {
            message(error.message ?: "Cannot restore this project export")
            null
        }
    }

    private fun exportProjectBundle(uri: Uri, checkpoint: ProjectCheckpoint) {
        viewModelScope.launch {
            mutableSession.update { it.copy(working = "Saving editable project…") }
            var accepted = false
            try {
                withContext(Dispatchers.IO) { bundleExport.export(checkpoint, uri) { !isActive } }
                ensureActive()
                accepted = true
                message("Editable project saved (revision ${checkpoint.revision})")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: error.toString())
            } finally {
                if (!accepted)
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching {
                            getApplication<Application>().contentResolver.delete(uri, null, null)
                        }
                    }
                mutableSession.update { it.copy(working = null) }
                processExternal()
                processSharedMedia()
            }
        }
    }

    /** Asks for one local audio file for [project]'s A1 track, placed at [playheadUs]. */
    fun prepareAudioImportPicker(project: EditorProject, playheadUs: Long) {
        if (repositories.value == null) {
            message(OsPickerCopy(session.value.preferences.language).storageUnavailable)
            return
        }
        if (
            session.value.busy ||
                adapterBusy ||
                pendingExit.value != null ||
                pickerRequests.pending != null
        ) {
            message(OsPickerCopy(session.value.preferences.language).pending)
            return
        }
        val request =
            OsPickerRequest(
                UUID.randomUUID().toString(),
                OsPickerKind.AUDIO_IMPORT,
                navigationGeneration,
                originKey = currentOriginKey(),
            )
        if (!pickerRequests.begin(request)) return
        // The picker can outlive this composition. Keep the document the user saw so a later
        // edit on the same project cannot silently receive this audio at an outdated playhead.
        saved[AUDIO_IMPORT_TARGET] =
            arrayListOf(
                project.id,
                playheadUs.coerceAtLeast(0).toString(),
                ProjectRevision.of(project),
            )
        publishPickerRequest()
    }

    private fun importAudioFile(
        uri: Uri,
        projectId: String,
        playheadUs: Long,
        expectedHash: String,
    ) {
        mutableSession.update { it.copy(working = "Adding audio…") }
        viewModelScope.launch {
            try {
                val stored =
                    withContext(Dispatchers.IO) {
                        val current = projectStore.open(projectId)
                        check(ProjectRevision.of(current.project) == expectedHash) {
                            "This project changed while the audio picker was open. Review it again."
                        }
                        val duration = current.project.timelineSequencePlan().durationUs
                        projectStore.importAudioClip(
                            current.project,
                            uri,
                            playheadUs.coerceIn(0, duration - 1),
                        ) {
                            ensureActive()
                        }
                    }
                if (navigation.value.current.projectId == projectId)
                    mutableSession.update { it.copy(project = stored.project) }
                message("Audio added to the A1 track and saved")
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot add this audio")
            } finally {
                mutableSession.update { it.copy(working = null) }
                showDocumentNotices()
                processExternal()
                processSharedMedia()
            }
        }
    }

    /** The insertion position and content revision survive picker recreation as metadata only. */
    fun prepareVideoClipImportPicker(project: EditorProject, index: Int) {
        if (!BuildConfig.VIDEO_TRIM_AVAILABLE) {
            message("Adding another video needs the local video renderer")
            return
        }
        if (repositories.value == null) {
            message(OsPickerCopy(session.value.preferences.language).storageUnavailable)
            return
        }
        if (
            session.value.busy ||
                adapterBusy ||
                pendingExit.value != null ||
                pickerRequests.pending != null
        ) {
            message(OsPickerCopy(session.value.preferences.language).pending)
            return
        }
        val count = runCatching { project.timelineSequencePlan().clips.size }.getOrNull()
        if (
            count == null ||
                index !in 0..count ||
                count >= dev.hearth.editor.core.TimelineSequence.MAX_CLIPS
        ) {
            message("The video insertion position is unavailable. Open the saved timeline again.")
            return
        }
        val request =
            OsPickerRequest(
                UUID.randomUUID().toString(),
                OsPickerKind.VIDEO_CLIP_IMPORT,
                navigationGeneration,
                originKey = currentOriginKey(),
            )
        if (!pickerRequests.begin(request)) return
        saved[VIDEO_CLIP_IMPORT_TARGET] =
            arrayListOf(project.id, index.toString(), ProjectRevision.of(project))
        publishPickerRequest()
    }

    private fun importVideoClipFile(
        uri: Uri,
        projectId: String,
        index: Int,
        expectedHash: String,
    ) {
        mutableSession.update { it.copy(working = "Adding video…") }
        viewModelScope.launch {
            try {
                val stored =
                    withContext(Dispatchers.IO) {
                        val current = projectStore.open(projectId)
                        check(ProjectRevision.of(current.project) == expectedHash) {
                            "This project changed while the video picker was open. Review it again."
                        }
                        projectStore.importVideoClip(current.project, uri, index) { ensureActive() }
                    }
                if (navigation.value.current.projectId == projectId)
                    mutableSession.update { it.copy(project = stored.project) }
                message("Video added to the V1 timeline and saved")
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot add this video")
            } finally {
                mutableSession.update { it.copy(working = null) }
                showDocumentNotices()
                processExternal()
                processSharedMedia()
            }
        }
    }

    fun markPickerLaunched(id: String): Boolean =
        pickerRequests.launched(id).also {
            if (it) publishPickerRequest()
        }

    fun dismissPicker(id: String) {
        val removed = pickerRequests.remove(id) ?: return
        if (removed.kind == OsPickerKind.PHOTO_EXPORT) takePhotoExport()
        if (removed.kind == OsPickerKind.PROJECT_EXPORT) takeProjectBundle()
        if (removed.kind == OsPickerKind.AUDIO_IMPORT) saved.remove<Any?>(AUDIO_IMPORT_TARGET)
        if (removed.kind == OsPickerKind.VIDEO_CLIP_IMPORT)
            saved.remove<Any?>(VIDEO_CLIP_IMPORT_TARGET)
        publishPickerRequest()
    }

    fun pickerLaunchFailed(id: String, detail: String?) {
        if (pickerRequests.pending?.id != id) return
        dismissPicker(id)
        message(detail ?: OsPickerCopy(session.value.preferences.language).unavailable)
    }

    fun receivePickerResult(id: String, uri: Uri?) {
        val request = pickerRequests.pending ?: return
        if (request.id != id || request.phase != OsPickerPhase.LAUNCHED) return
        if (uri == null) {
            dismissPicker(id)
            return
        }
        if (
            uri.scheme != "content" ||
                uri.authority.isNullOrBlank() ||
                uri.toString().length > 8192 ||
                uri.toString().any(Char::isISOControl)
        ) {
            dismissPicker(id)
            message(OsPickerCopy(session.value.preferences.language).invalidResult)
            return
        }
        if (pickerRequests.returned(id, uri.toString())) publishPickerRequest()
        drainPickerResult()
    }

    /** Wait through eligible recreation/library loading, but never take over a changed origin. */
    fun drainPickerResult() {
        val request = pickerRequests.pending ?: return
        if (request.phase != OsPickerPhase.RETURNED) return
        if (
            session.value.busy ||
                adapterBusy ||
                repositories.value == null ||
                pendingExit.value != null
        )
            return
        if (!request.matchesOrigin(navigationGeneration, currentOriginKey())) {
            dismissPicker(request.id)
            message(OsPickerCopy(session.value.preferences.language).originChanged)
            return
        }
        // Consume before starting any IO. A second callback cannot repeat the import/export.
        pickerRequests.remove(request.id)
        publishPickerRequest()
        val uri = Uri.parse(request.resultUri)
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) {
            if (request.kind == OsPickerKind.PHOTO_EXPORT) takePhotoExport()
            if (request.kind == OsPickerKind.PROJECT_EXPORT) takeProjectBundle()
            if (request.kind == OsPickerKind.AUDIO_IMPORT) saved.remove<Any?>(AUDIO_IMPORT_TARGET)
            if (request.kind == OsPickerKind.VIDEO_CLIP_IMPORT)
                saved.remove<Any?>(VIDEO_CLIP_IMPORT_TARGET)
            message(OsPickerCopy(session.value.preferences.language).invalidResult)
            return
        }
        if (request.kind == OsPickerKind.AUDIO_IMPORT) {
            val target = saved.remove<ArrayList<String>>(AUDIO_IMPORT_TARGET)
            if (target != null && target.size == 3 && target[1].toLongOrNull() != null)
                importAudioFile(uri, target[0], target[1].toLong(), target[2])
            else message(OsPickerCopy(session.value.preferences.language).invalidResult)
        } else if (request.kind == OsPickerKind.VIDEO_CLIP_IMPORT) {
            val target = saved.remove<ArrayList<String>>(VIDEO_CLIP_IMPORT_TARGET)
            if (target != null && target.size == 3 && target[1].toIntOrNull() != null)
                importVideoClipFile(uri, target[0], target[1].toInt(), target[2])
            else message(OsPickerCopy(session.value.preferences.language).invalidResult)
        } else if (request.kind == OsPickerKind.PROJECT_EXPORT) {
            val frozen = takeProjectBundle()
            if (frozen != null) exportProjectBundle(uri, frozen)
            else
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            getApplication<Application>().contentResolver.delete(uri, null, null)
                        }
                    }
                    message(OsPickerCopy(session.value.preferences.language).exportInterrupted)
                }
        } else if (request.kind == OsPickerKind.PHOTO_EXPORT) {
            val snapshot = takePhotoExport()
            val settings = takePhotoExportSettings(request.fileName)
            if (snapshot != null) exportPhoto(uri, snapshot.id, snapshot, settings)
            else
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            getApplication<Application>().contentResolver.delete(uri, null, null)
                        }
                    }
                    message(OsPickerCopy(session.value.preferences.language).exportInterrupted)
                }
        } else
            importSelectedMedia(
                uri,
                when (request.kind) {
                    OsPickerKind.PHOTO_IMPORT -> ProjectKind.PHOTO
                    OsPickerKind.VIDEO_IMPORT -> ProjectKind.VIDEO
                    else -> null
                },
                request.originGeneration,
                bundleOnly = request.kind == OsPickerKind.PROJECT_IMPORT,
            )
    }

    private fun currentOriginKey() =
        Json.encodeToString(Destination.serializer(), navigation.value.current)

    fun adapterBusyChanged(value: Boolean) {
        adapterBusy = value
        mutableAdapterBusy.value = value
        if (!value) {
            drainPickerResult()
            processExternal()
            processSharedMedia()
        }
    }

    private val mutableDirty = MutableStateFlow(saved["draftDirty"] ?: false)
    val draftDirty: StateFlow<Boolean> = mutableDirty.asStateFlow()
    private val mutableExit =
        MutableStateFlow(saved.get<String>("pendingNavigation")?.let(NavigationState::restore))
    val pendingExit: StateFlow<NavigationState?> = mutableExit.asStateFlow()
    private val mutableIntakeUrl = MutableStateFlow(saved["intakeUrl"] ?: "")
    val intakeUrl: StateFlow<String> = mutableIntakeUrl.asStateFlow()

    fun editIntakeUrl(value: String) {
        mutableIntakeUrl.value = value
        saved["intakeUrl"] = value
    }

    fun draftChanged(dirty: Boolean) {
        mutableDirty.value = dirty
        saved["draftDirty"] = dirty
    }

    fun keepEditing() {
        mutableExit.value = null
        saved["pendingNavigation"] = null
        saved.remove<String>("pendingIntakeUrl")
        clearPendingSharedMedia()
    }

    fun discardAndNavigate() {
        val next = mutableExit.value ?: return
        adjustmentPreview.clear()
        val acceptedIntakeUrl = saved.get<String>("pendingIntakeUrl")
        val sharedMedia = pendingSharedMedia()
        val generation = session.value.draftGeneration + 1
        saved["draftGeneration"] = generation
        mutableSession.update { it.copy(draftGeneration = generation) }
        draftChanged(false)
        keepEditing()
        acceptedIntakeUrl?.let(::editIntakeUrl)
        setNavigation(next)
        sharedMedia?.let { (uri, kind) -> importSharedFile(uri, kind) }
    }

    private fun requestNavigation(next: NavigationState, intakeUrl: String? = null) {
        if (
            NavigationPolicy.requiresDiscard(
                navigation.value.current,
                next.current,
                draftDirty.value,
            )
        ) {
            mutableExit.value = next
            saved["pendingNavigation"] = next.encode()
            if (intakeUrl == null) saved.remove<String>("pendingIntakeUrl")
            else saved["pendingIntakeUrl"] = intakeUrl
        } else {
            intakeUrl?.let(::editIntakeUrl)
            setNavigation(next)
        }
    }

    fun receiveExternal(raw: String, deliveryToken: String, shared: Boolean = false) {
        if (saved.get<String>("externalDelivery") == deliveryToken) return
        val result = if (shared) DeepLinkParser.sharedUrl(raw) else DeepLinkParser.parse(raw)
        saved["externalDelivery"] = deliveryToken
        if (result is DeepLinkResult.Rejected) {
            message(result.reason)
            return
        }
        val accepted = (result as DeepLinkResult.Accepted).link
        if (
            externalInFlight ||
                saved.get<String>("pendingExternal") != null ||
                saved.get<String>("pendingSharedMediaUri") != null ||
                pendingExit.value != null
        ) {
            message("Finish the pending navigation first")
            return
        }
        saved["pendingExternal"] = Json.encodeToString(DeepLink.serializer(), accepted)
        processExternal()
    }

    fun rejectExternalDelivery(deliveryToken: String, reason: String) {
        if (saved.get<String>("externalDelivery") == deliveryToken) return
        saved["externalDelivery"] = deliveryToken
        message(reason)
    }

    fun receiveSharedMedia(uri: Uri, kind: ProjectKind, deliveryToken: String) {
        receiveSharedFile(uri, kind.name, deliveryToken)
    }

    fun receiveSharedBundle(uri: Uri, deliveryToken: String) {
        if (!BuildConfig.PROJECT_BUNDLE_AVAILABLE) {
            rejectExternalDelivery(
                deliveryToken,
                "Editable project files are unavailable in this build",
            )
            return
        }
        receiveSharedFile(uri, "BUNDLE", deliveryToken)
    }

    private fun receiveSharedFile(uri: Uri, kind: String, deliveryToken: String) {
        if (saved.get<String>("externalDelivery") == deliveryToken) return
        saved["externalDelivery"] = deliveryToken
        if (
            externalInFlight ||
                saved.get<String>("pendingExternal") != null ||
                saved.get<String>("pendingSharedMediaUri") != null ||
                pendingExit.value != null
        ) {
            message("Finish the pending navigation first")
            return
        }
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) {
            message("Share a file from a content provider")
            return
        }
        saved["pendingSharedMediaUri"] = uri.toString()
        saved["pendingSharedMediaKind"] = kind
        processSharedMedia()
    }

    private fun pendingSharedMedia(): Pair<Uri, String>? {
        val raw = saved.get<String>("pendingSharedMediaUri") ?: return null
        val kind = saved.get<String>("pendingSharedMediaKind") ?: return null
        if (kind != "BUNDLE" && runCatching { ProjectKind.valueOf(kind) }.isFailure) return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) return null
        return uri to kind
    }

    private fun clearPendingSharedMedia() {
        saved.remove<String>("pendingSharedMediaUri")
        saved.remove<String>("pendingSharedMediaKind")
    }

    private fun processSharedMedia() {
        if (
            pendingExit.value != null ||
                session.value.busy ||
                adapterBusy ||
                repositories.value == null ||
                externalInFlight
        )
            return
        if (saved.get<String>("pendingSharedMediaUri") == null) return
        val shared = pendingSharedMedia()
        if (shared == null) {
            clearPendingSharedMedia()
            message("The shared file is unavailable. Share it again.")
            return
        }
        if (draftDirty.value) {
            requestNavigation(navigation.value.root(Screen.HOME))
            return
        }
        clearPendingSharedMedia()
        setNavigation(navigation.value.root(Screen.HOME))
        importSharedFile(shared.first, shared.second)
    }

    private fun importSharedFile(uri: Uri, kind: String) {
        if (kind == "BUNDLE") importSelectedMedia(uri, null, bundleOnly = true)
        else importMedia(uri, ProjectKind.valueOf(kind))
    }

    private fun processExternal() {
        if (pendingExit.value != null) {
            // A restored discard choice already owns this delivery.
            saved.remove<String>("pendingExternal")
            return
        }
        if (session.value.busy || adapterBusy || repositories.value == null || externalInFlight)
            return
        val raw = saved.get<String>("pendingExternal") ?: return
        externalInFlight = true
        val expectedNavigation = navigationGeneration
        viewModelScope.launch {
            try {
                val link = Json.decodeFromString(DeepLink.serializer(), raw)
                link.destination.projectId?.let { id ->
                    val loaded = withContext(Dispatchers.IO) { projectStore.load(id) }
                    val expectedPhoto =
                        link.destination.screen in
                            setOf(
                                Screen.PHOTO,
                                Screen.PHOTO_CROP,
                                Screen.PHOTO_LAYERS,
                                Screen.PHOTO_EXPORT,
                                Screen.PHOTO_TO_VIDEO,
                                Screen.PHOTO_COMPARE,
                            )
                    check((loaded.kind == ProjectKind.PHOTO) == expectedPhoto) {
                        "This link does not match the saved project"
                    }
                }
                if (navigationGeneration != expectedNavigation) {
                    message("Navigation changed while opening the link. Open it again when ready.")
                    return@launch
                }
                if (
                    link.intakeUrl != null &&
                        intakeUrl.value.isNotBlank() &&
                        intakeUrl.value != link.intakeUrl &&
                        navigation.value.current.screen == Screen.LINK_INTAKE
                ) {
                    message(
                        "Your current link is still in the form. Clear it before opening a different shared link."
                    )
                    return@launch
                }
                requestNavigation(navigation.value.open(link.destination), link.intakeUrl)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot open this link")
            } finally {
                saved["pendingExternal"] = null
                externalInFlight = false
                processSharedMedia()
            }
        }
    }

    /** Freeze the selected document before the system picker leaves this Activity. */
    fun preparePhotoExport(project: EditorProject): Boolean {
        if (saved.get<Any?>(PHOTO_EXPORT_SNAPSHOT) != null) {
            message("Finish choosing the current export destination first")
            return false
        }
        return try {
            require(project.kind == ProjectKind.PHOTO) { "Choose a photo project to export" }
            val snapshot = ProjectCodec.encode(project).toByteArray(Charsets.UTF_8)
            require(snapshot.size <= MAX_PHOTO_EXPORT_BYTES) {
                "This photo has too much edit history to prepare an export"
            }
            saved[PHOTO_EXPORT_SNAPSHOT] = snapshot
            saved.remove<String>("pendingPhotoExport")
            true
        } catch (error: Exception) {
            message(error.message ?: "Cannot prepare this photo export")
            false
        }
    }

    /**
     * Consume on every picker return, including cancellation; never fall back to a newer document.
     */
    /**
     * The export choices frozen with the pending snapshot. A request from before choices existed
     * falls back to its file name's format, never to a newer choice.
     */
    private fun takePhotoExportSettings(fileName: String): PhotoExportSettings {
        val frozen =
            PhotoExportSettings.decode(saved.remove<ArrayList<String>>(PHOTO_EXPORT_SETTINGS))
        return frozen
            ?: PhotoExportFormat.forFileName(fileName)?.let { PhotoExportSettings(format = it) }
            ?: PhotoExportSettings.LEGACY_PNG
    }

    fun takePhotoExport(): EditorProject? {
        saved.remove<String>("pendingPhotoExport")
        val snapshot = saved.remove<Any?>(PHOTO_EXPORT_SNAPSHOT) ?: return null
        return try {
            require(snapshot is ByteArray && snapshot.size in 1..MAX_PHOTO_EXPORT_BYTES) {
                "The pending photo export is unavailable. Choose Export again."
            }
            ProjectCodec.decode(snapshot.decodeToString(throwOnInvalidSequence = true)).also {
                require(it.kind == ProjectKind.PHOTO) {
                    "The pending export is not a photo project"
                }
            }
        } catch (error: Exception) {
            message(error.message ?: "Cannot restore this photo export")
            null
        }
    }

    init {
        retryRepositoryOpen()
    }

    /**
     * Retrying a failed bootstrap never opens a second store or duplicates preference observers.
     */
    fun retryRepositoryOpen() {
        if (repositoryOpening || repositories.value != null) return
        repositoryOpening = true
        mutableRepositoryOpenError.value = null
        mutableSession.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val store = AndroidHearthStore.open(app).getOrThrow()
                database = store
                mutableRepositories.value = store.repositories
                val migration = app.getSharedPreferences("hearth-data-migration", 0)
                if (!migration.getBoolean("language-v1", false)) {
                    val language =
                        when (EditorPreferences(app).language()) {
                            EditorLanguage.ARABIC -> AppLanguage.AR
                            EditorLanguage.CHINESE -> AppLanguage.ZH
                            else -> AppLanguage.EN
                        }
                    store.repositories.preferences
                        .save(store.repositories.preferences.state.value.copy(language = language))
                        .getOrThrow()
                    withContext(Dispatchers.IO) {
                        check(migration.edit().putBoolean("language-v1", true).commit())
                    }
                }
                preferencesObserver = launch {
                    store.repositories.preferences.state.collect { prefs ->
                        mutableSession.update { it.copy(preferences = prefs) }
                    }
                }
                refresh()
                navigation.value.current.projectId?.let { load(it) }
                    ?: mutableSession.update { it.copy(loading = false) }
                processExternal()
                processSharedMedia()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                preferencesObserver?.cancel()
                preferencesObserver = null
                mutableRepositories.value = null
                withContext(NonCancellable + Dispatchers.IO) { runCatching { database?.close() } }
                database = null
                val detail = error.message ?: "Cannot open library"
                mutableRepositoryOpenError.value = detail
                mutableSession.update { it.copy(loading = false) }
                message(detail)
            } finally {
                repositoryOpening = false
            }
        }
    }

    fun message(value: String) {
        messagesChannel.trySend(value)
    }

    fun offerShare(prepared: PreparedShare) {
        if (shareChannel.trySend(prepared).isFailure) {
            prepared.discard()
            message("Cannot open the share sheet")
        }
    }

    suspend fun refresh() {
        val scan = withContext(Dispatchers.IO) { projectStore.scan() }
        val preserved = withContext(Dispatchers.IO) { projectStore.recoveryVersions(scan.projects) }
        showDocumentNotices()
        val projects = scan.projects
        repositories.value?.let {
            ProjectIndexSynchronizer(getApplication<Application>().filesDir, it.projects)
                .sync(projects)
        }
        mutableSession.update {
            it.copy(
                projects = projects,
                recoveryIssues = scan.issues,
                preservedVersions = preserved,
            )
        }
    }

    fun restorePreservedVersion(review: RecoveryVersion) {
        if (session.value.busy || review !in session.value.preservedVersions) return
        mutableSession.update { it.copy(working = "Restoring preserved version…") }
        viewModelScope.launch {
            try {
                val restored = withContext(Dispatchers.IO) { projectStore.restoreRecovery(review) }
                mutableSession.update { it.copy(working = null) }
                refresh()
                message("A preserved version was restored as a new edit revision.")
                openProject(restored.project.id)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableSession.update { it.copy(working = null) }
                message(error.message ?: "Could not restore the preserved version")
                refresh()
            }
        }
    }

    private fun setNavigation(value: NavigationState) {
        navigationGeneration++
        saved["navigationGeneration"] = navigationGeneration
        val previous = navigation.value
        if (value.current != previous.current) {
            adjustmentPreview.clear()
            if (localAssistantDelegate.isInitialized()) localAssistant.cancel()
        }
        val oldId = previous.current.projectId
        mutableNavigation.value = value
        saved["navigation"] = value.encode()
        if (
            previous.stack.size == 32 &&
                value.stack.size >= 30 &&
                previous.stack[1] !in value.stack &&
                previous.current != value.current
        )
            message("Older Back history was cleared to open this screen")
        val nextId = value.current.projectId
        if (nextId != oldId) {
            draftChanged(false)
            openGeneration++
            openJob?.cancel()
            mutableSession.update {
                it.copy(project = null, image = null, projectError = null, loading = nextId != null)
            }
            if (nextId != null) load(nextId)
        }
    }

    fun navigate(screen: Screen, projectId: String? = null) {
        if (
            !session.value.loading &&
                (session.value.working == null ||
                    projectId != null && projectId == navigation.value.current.projectId)
        ) {
            requestNavigation(navigation.value.open(Destination(screen, projectId)))
        }
    }

    fun root(screen: Screen) {
        if (!session.value.busy) requestNavigation(navigation.value.root(screen))
    }

    fun back() {
        if (session.value.working == null) requestNavigation(navigation.value.back())
    }

    fun openProject(id: String) {
        val project = session.value.projects.firstOrNull { it.id == id }
        navigate(if (project?.kind == ProjectKind.PHOTO) Screen.PHOTO else Screen.VIDEO, id)
    }

    fun retryOpen() {
        navigation.value.current.projectId?.let(::load)
    }

    private fun load(id: String) {
        adjustmentPreview.clear()
        val generation = ++openGeneration
        openJob?.cancel()
        mutableSession.update { it.copy(loading = true, projectError = null) }
        openJob = viewModelScope.launch {
            var pending: Bitmap? = null
            try {
                val project = withContext(Dispatchers.IO) { projectStore.load(id) }
                val photoScreens =
                    setOf(
                        Screen.PHOTO,
                        Screen.PHOTO_CROP,
                        Screen.PHOTO_LAYERS,
                        Screen.PHOTO_EXPORT,
                        Screen.PHOTO_TO_VIDEO,
                        Screen.PHOTO_COMPARE,
                    )
                check(
                    project.id == id &&
                        (project.kind == ProjectKind.PHOTO) ==
                            (navigation.value.current.screen in photoScreens)
                ) {
                    "The saved project does not match this workspace"
                }
                if (project.kind == ProjectKind.PHOTO)
                    withContext(Dispatchers.Default) { pending = photo.render(project) }
                if (openGeneration == generation && navigation.value.current.projectId == id) {
                    mutableSession.update { it.copy(project = project, image = pending) }
                    pending = null
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (openGeneration == generation)
                    mutableSession.update {
                        it.copy(projectError = error.message ?: error.toString())
                    }
            } finally {
                pending?.recycle()
                if (openGeneration == generation) mutableSession.update { it.copy(loading = false) }
                showDocumentNotices()
                processExternal()
                processSharedMedia()
            }
        }
    }

    fun importMedia(uri: Uri, kind: ProjectKind) = importSelectedMedia(uri, kind)

    /** SAF providers can omit MIME type; classify only after a bounded staged copy. */
    fun importLocalDocument(uri: Uri) = importSelectedMedia(uri, null)

    private fun importSelectedMedia(
        uri: Uri,
        kind: ProjectKind?,
        pickerOrigin: Long? = null,
        bundleOnly: Boolean = false,
    ) {
        require(!bundleOnly || kind == null)
        if (session.value.busy) return
        if (pickerOrigin != null && pickerOrigin != navigationGeneration) return
        mutableSession.update {
            it.copy(working = if (bundleOnly) "Opening editable project…" else "Importing…")
        }
        viewModelScope.launch {
            try {
                val importContext = currentCoroutineContext()
                val imported =
                    withContext(Dispatchers.IO) {
                        if (bundleOnly)
                            projectStore.importBundle(uri) { importContext.ensureActive() }
                        else projectStore.import(uri, kind) { importContext.ensureActive() }
                    }
                refresh()
                mutableSession.update { it.copy(working = null) }
                if (pickerOrigin == null || pickerOrigin == navigationGeneration)
                    navigate(
                        if (imported.kind == ProjectKind.PHOTO) Screen.PHOTO else Screen.VIDEO,
                        imported.id,
                    )
                else message(OsPickerCopy(session.value.preferences.language).keptInLibrary)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: error.toString())
            } finally {
                mutableSession.update { it.copy(working = null) }
                processExternal()
                processSharedMedia()
            }
        }
    }

    /** Commits one typed photo command against the document the screen showed ([base]). */
    fun changePhoto(
        base: EditorProject,
        command: DocumentCommand,
        retainPreview: Boolean = false,
        preparedImage: Bitmap? = null,
        onComplete: (Boolean) -> Unit = {},
        onSaved: () -> Unit = {},
    ) {
        if (session.value.busy) {
            onComplete(false)
            return
        }
        if (retainPreview) adjustmentPreview.stop() else adjustmentPreview.clear()
        mutableSession.update { it.copy(working = "Saving edit…") }
        viewModelScope.launch {
            var pending: Bitmap? = null
            var committed = false
            try {
                val next = command.applyTo(base)
                if (preparedImage != null) {
                    // Apply promotes the exact reviewed pixels; slider browsing already rendered
                    // them.
                    pending = preparedImage
                } else
                    withContext(Dispatchers.Default) {
                        val rendering = coroutineContext[Job]
                        pending = photo.render(next) { rendering?.isActive == false }
                    }
                val saved = withContext(Dispatchers.IO) { projectStore.commit(base, command) }
                check(saved.project == next) {
                    "The saved photo differs from its preview; reopen it"
                }
                committed = true
                if (navigation.value.current.projectId == next.id) {
                    mutableSession.update { it.copy(project = next, image = pending) }
                    pending = null
                }
                adjustmentPreview.clear()
                onSaved()
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: error.toString())
                if (retainPreview && !committed)
                    adjustmentPreview.reject(error.message ?: "The edit could not be saved")
            } finally {
                // A reviewed bitmap may still be drawn by Compose, including after a failed save.
                if (pending !== preparedImage) pending?.recycle()
                mutableSession.update { it.copy(working = null) }
                onComplete(committed)
                showDocumentNotices()
                processExternal()
                processSharedMedia()
            }
        }
    }

    /**
     * P03 text layer: the platform draws [style]; the layer is centred on the finished photo and
     * committed as one `photo.layer.new` through the same render-then-commit path as every edit.
     */
    fun addTextLayer(base: EditorProject, style: PhotoTextStyle) {
        if (session.value.busy) return
        val image = session.value.image ?: return
        val (width, height) = PhotoTextRenderer.size(style)
        val limit = PhotoLayers.MAX_OFFSET
        val layer =
            PhotoLayer(
                "text-${UUID.randomUUID()}",
                null,
                Math.floorDiv(image.width - width, 2).coerceIn(-limit, limit),
                Math.floorDiv(image.height - height, 2).coerceIn(-limit, limit),
                100,
                true,
                kind = PhotoLayerKind.TEXT,
                text = style,
            )
        changePhoto(base, AddGeneratedPhotoLayer(layer))
    }

    /**
     * P06: renders the saved photo once and adds it as a still at the end of video [targetId], or
     * of a new 16:9 video when null, then opens that video. [linked] records the photo's revision
     * so the video editor can offer an update after later photo edits.
     */
    fun addPhotoToVideo(photoProject: EditorProject, targetId: String?, linked: Boolean) {
        if (session.value.busy) return
        viewModelScope.launch {
            mutableSession.update { it.copy(working = "Adding to video…") }
            try {
                val video =
                    withContext(Dispatchers.IO) {
                        LegacyWriterOwnership.withWriter {
                            val current = projectStore.open(photoProject.id).project
                            check(current == photoProject) {
                                "This photo changed while it was being added. Review it again."
                            }
                            val png = renderPng(current)
                            val link =
                                if (linked) PhotoLinkRef(current.id, ProjectRevision.of(current))
                                else null
                            val name = current.title.take(200) + ".png"
                            if (targetId == null)
                                projectStore.createVideoFromStill(current.title, png, name, link)
                            else
                                projectStore
                                    .addStillPng(projectStore.open(targetId).project, png, name, link)
                                    .project
                        }
                    }
                message(
                    if (targetId == null) "New video created from this photo"
                    else "Added to ${video.title}"
                )
                refresh()
                navigate(Screen.VIDEO, video.id)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: error.toString())
            } finally {
                mutableSession.update { it.copy(working = null) }
            }
        }
    }

    /** The finished photo as PNG bytes (every layer merged); call on a worker. */
    internal fun renderPng(project: EditorProject): ByteArray {
        val bitmap = photo.render(project)
        try {
            val out = java.io.ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG render failed" }
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** Each live layer's placed box for the Layers canvas tools; empty when it cannot be read. */
    fun layerBoxes(project: EditorProject): Map<String, LayerBox> =
        runCatching { photo.layerBoxes(project) }.getOrDefault(emptyMap())

    /**
     * P03 Add layer: copies the picked local image into [base]'s project, renders the layered
     * result and commits one `photo.layer.add` against [base]. The layer exists only after that
     * commit; a refused, failed or cancelled add removes the copied image again.
     */
    fun addPhotoLayer(base: EditorProject, uri: Uri) {
        if (session.value.busy) return
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) {
            message(OsPickerCopy(session.value.preferences.language).invalidResult)
            return
        }
        if (session.value.project != base || navigation.value.current.projectId != base.id) {
            message("This photo changed before the layer was added. Choose the image again.")
            return
        }
        mutableSession.update { it.copy(working = "Adding layer…") }
        viewModelScope.launch {
            var pending: Bitmap? = null
            var copied: dev.hearth.editor.core.ProjectAsset? = null
            var committed = false
            var writerLease: java.io.Closeable? = null
            try {
                // The copied asset is uncommitted until the render and journal commit finish.
                writerLease = LegacyWriterOwnership.beginWriter()
                val importContext = currentCoroutineContext()
                val command =
                    withContext(Dispatchers.IO) {
                        layerIntake.prepare(base, uri) { importContext.ensureActive() }.also {
                            // Retain ownership even if cancellation interrupts delivery to Main.
                            copied = it.asset
                        }
                    }
                val next = command.applyTo(base)
                withContext(Dispatchers.Default) {
                    val rendering = coroutineContext[Job]
                    pending = photo.render(next) { rendering?.isActive == false }
                }
                val saved = withContext(Dispatchers.IO) { projectStore.commit(base, command) }
                committed = true
                check(saved.project == next) {
                    "The saved photo differs from its preview; reopen it"
                }
                if (navigation.value.current.projectId == next.id) {
                    mutableSession.update { it.copy(project = next, image = pending) }
                    pending = null
                }
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: error.toString())
            } finally {
                val image = copied
                try {
                    if (!committed && image != null)
                        withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { projectStore.discardPhotoLayerImage(base.id, image) }
                        }
                } finally {
                    writerLease?.close()
                }
                pending?.recycle()
                mutableSession.update { it.copy(working = null) }
                showDocumentNotices()
                processExternal()
                processSharedMedia()
            }
        }
    }

    /**
     * Applies a reviewed template candidate through the same revision-checked journal as a direct
     * photo edit, then opens the photo so its ordinary Undo can remove the change.
     */
    fun applyTemplate(templateId: String, reviewed: TemplateCandidate) {
        if (session.value.busy) return
        viewModelScope.launch {
            mutableSession.update { it.copy(working = "Applying template…") }
            var applied: StoredDocument? = null
            try {
                val template =
                    checkNotNull(repositories.value) { "Library is still opening" }
                        .templates
                        .get(templateId)
                        .getOrThrow()
                applied = withContext(Dispatchers.IO) { templateApply.apply(template, reviewed) }
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(templateFailure(error))
            } finally {
                mutableSession.update { it.copy(working = null) }
                showDocumentNotices()
            }
            applied?.let {
                navigate(Screen.PHOTO, it.project.id)
                message("Template applied as one crop. Undo in the photo editor removes it.")
            }
        }
    }

    private fun templateFailure(error: Exception): String =
        when (val reason = (error as? TemplateBlockedException)?.reason) {
            is dev.hearth.core.automation.TemplateBlock.StaleRevision,
            dev.hearth.core.automation.TemplateBlock.PreviewChanged ->
                "The photo changed after this preview. Review the template again before applying it."
            dev.hearth.core.automation.TemplateBlock.TemplateChanged ->
                "The template changed after this preview. Review it again before applying it."
            is dev.hearth.core.automation.TemplateBlock.MissingCapabilities ->
                "This template needs features that are not available: ${reason.missing.joinToString()}"
            null ->
                if (error is ProjectChangedException)
                    "The photo changed after this preview. Review the template again before applying it."
                else error.message ?: "Cannot apply this template"
            else -> "This template cannot be applied to this photo."
        }

    private fun showDocumentNotices() {
        val notices = projectStore.drainNotices()
        if (notices.isNotEmpty()) message(notices.joinToString("\n"))
    }

    fun videoSaved(project: EditorProject) {
        mutableSession.update { it.copy(project = project) }
        viewModelScope.launch {
            try {
                refresh()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message("Project saved; library refresh failed: ${error.message}")
            }
        }
    }

    fun savePreferences(change: PreferenceChange) {
        viewModelScope.launch {
            try {
                preferencesWrite.withLock {
                    val repository =
                        checkNotNull(repositories.value) { "Library is still opening" }.preferences
                    // Read after acquiring the lock: a rapid second control change must build on
                    // the first committed value, not the stale screen snapshot it was tapped from.
                    val updated = change.applyTo(repository.state.value)
                    repository.save(updated).getOrThrow()
                    if (change is PreferenceChange.Language) {
                        try {
                            withContext(Dispatchers.IO) {
                                EditorPreferences(getApplication())
                                    .saveLanguage(
                                        when (updated.language) {
                                            AppLanguage.AR -> EditorLanguage.ARABIC
                                            AppLanguage.ZH -> EditorLanguage.CHINESE
                                            else -> EditorLanguage.ENGLISH
                                        }
                                    )
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            // The database is authoritative. A failed legacy mirror must not
                            // misreport the already committed setting as an unsaved choice.
                            message("Language saved; compatibility backup could not be updated")
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot save preferences")
            }
        }
    }

    fun studio(action: StudioAction) {
        if (action == StudioAction.Back) {
            back()
            return
        }
        if (action is StudioAction.OpenWorkflow) {
            if (!session.value.busy)
                requestNavigation(
                    navigation.value.open(
                        Destination(Screen.WORKFLOW_DETAIL, workflowId = action.id)
                    )
                )
            return
        }
        if (action == StudioAction.OpenWorkflows) {
            navigate(Screen.WORKFLOWS)
            return
        }
        if (studioSaving) return
        studioSaving = true
        viewModelScope.launch {
            try {
                val repo = checkNotNull(repositories.value) { "Library is still opening" }
                val now = System.currentTimeMillis()
                when (action) {
                    is StudioAction.SaveTemplate ->
                        repo.templates
                            .upsert(
                                ProjectTemplate(
                                    UUID.randomUUID().toString(),
                                    action.name,
                                    action.kind,
                                    canvas = CanvasSpec(action.width, action.height),
                                    createdAtEpochMs = now,
                                )
                            )
                            .getOrThrow()
                    is StudioAction.DeleteTemplate -> repo.templates.delete(action.id).getOrThrow()
                    is StudioAction.SaveWorkflow ->
                        repo.workflows
                            .upsert(
                                WorkflowDefinition(
                                    UUID.randomUUID().toString(),
                                    action.name,
                                    action.steps,
                                )
                            )
                            .getOrThrow()
                    is StudioAction.DeleteWorkflow -> repo.workflows.delete(action.id).getOrThrow()
                    is StudioAction.Review -> {
                        val proposal = repo.proposals.get(action.id).getOrThrow()
                        val current =
                            withContext(Dispatchers.IO) { projectStore.load(proposal.projectId) }
                        repo.proposals
                            .review(action.id, action.decision, ProjectRevision.of(current), now)
                            .getOrThrow()
                    }
                    else -> Unit
                }
                message("Change saved")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot save change")
            } finally {
                studioSaving = false
            }
        }
    }

    fun exportPhoto(
        uri: Uri,
        id: String,
        snapshot: EditorProject? = null,
        settings: PhotoExportSettings = PhotoExportSettings.LEGACY_PNG,
    ) {
        viewModelScope.launch {
            mutableSession.update { it.copy(working = "Exporting photo…") }
            val jobId = UUID.randomUUID().toString()
            val jobs = repositories.value?.jobs
            var tracked = false
            var accepted = false
            var exportedMessage = "Photo exported"
            try {
                jobs
                    ?.create(
                        JobRecord(
                            jobId,
                            JobKind.EXPORT,
                            "Export photo as ${settings.format.label}",
                            System.currentTimeMillis(),
                            projectId = id,
                        )
                    )
                    ?.getOrThrow()
                jobs
                    ?.transition(
                        jobId,
                        JobState.QUEUED,
                        JobState.RUNNING,
                        System.currentTimeMillis(),
                    )
                    ?.getOrThrow()
                tracked = jobs != null
                withContext(Dispatchers.IO) {
                    val project = snapshot ?: projectStore.load(id)
                    require(project.id == id && project.kind == ProjectKind.PHOTO) {
                        "The selected photo does not match this export"
                    }
                    val encoded = photoExport.encode(project, settings) { !isActive }
                    try {
                        getApplication<Application>()
                            .contentResolver
                            .openOutputStream(uri, "wt")
                            .use { stream ->
                                checkNotNull(stream)
                                encoded.file.inputStream().use { it.copyTo(stream, 256 * 1024) }
                                stream.flush()
                            }
                        exportedMessage =
                            photoExportedMessage(session.value.preferences.language, encoded)
                    } finally {
                        encoded.discard()
                    }
                }
                ensureActive()
                accepted = true
                jobs
                    ?.transition(
                        jobId,
                        JobState.RUNNING,
                        JobState.SUCCEEDED,
                        System.currentTimeMillis(),
                        progress = 1.0,
                        outputReference = uri.toString(),
                    )
                    ?.getOrThrow()
                message(exportedMessage)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (tracked)
                    jobs?.transition(
                        jobId,
                        JobState.RUNNING,
                        JobState.FAILED,
                        System.currentTimeMillis(),
                        error = error.message ?: error.toString(),
                    )
                message(error.message ?: error.toString())
            } finally {
                if (!accepted)
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching {
                            getApplication<Application>().contentResolver.delete(uri, null, null)
                        }
                    }
                // Successful output is kept even if recording its job result fails.
                mutableSession.update { it.copy(working = null) }
                processExternal()
                processSharedMedia()
            }
        }
    }

    fun sharePhoto(
        snapshot: EditorProject,
        settings: PhotoExportSettings = PhotoExportSettings.LEGACY_PNG,
    ) {
        if (session.value.busy) return
        if (snapshot.kind != ProjectKind.PHOTO || session.value.project != snapshot) {
            message("Open the saved photo before sharing")
            return
        }
        mutableSession.update { it.copy(working = "Preparing photo share…") }
        viewModelScope.launch {
            var prepared: PreparedShare? = null
            try {
                prepared =
                    withContext(Dispatchers.IO) {
                        val encoded = photoExport.encode(snapshot, settings) { !isActive }
                        try {
                            OutgoingShare(getApplication<Application>())
                                .photoFile(encoded.file, settings.format, snapshot.title)
                        } finally {
                            encoded.discard()
                        }
                    }
                ensureActive()
                offerShare(checkNotNull(prepared))
                prepared = null
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message(error.message ?: "Cannot prepare photo share")
            } finally {
                prepared?.discard()
                mutableSession.update { it.copy(working = null) }
                processExternal()
                processSharedMedia()
            }
        }
    }

    override fun onCleared() {
        val store = database
        CoroutineScope(Dispatchers.IO).launch { store?.close() }
        super.onCleared()
    }

    private companion object {
        const val PHOTO_EXPORT_SNAPSHOT = "pendingPhotoExportSnapshot"
        const val PHOTO_EXPORT_SETTINGS = "pendingPhotoExportSettings"
        const val PROJECT_BUNDLE_SNAPSHOT = "pendingProjectBundleSnapshot"
        const val AUDIO_IMPORT_TARGET = "pendingAudioImportTarget"
        const val VIDEO_CLIP_IMPORT_TARGET = "pendingVideoClipImportTarget"
        const val MAX_PHOTO_EXPORT_BYTES = 128 * 1024
    }
}
