package com.sal7one.heartheditor

import android.content.res.Configuration
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.MoveSequenceClip
import dev.hearth.editor.core.PhotoLinkRef
import dev.hearth.editor.core.RecordVideoEdit
import dev.hearth.editor.core.RedoVideoEdit
import dev.hearth.editor.core.RemoveAudioClip
import dev.hearth.editor.core.RemoveSequenceClip
import dev.hearth.editor.core.SequenceClipKind
import dev.hearth.editor.core.SetStillDuration
import dev.hearth.editor.core.SplitVideoClip
import dev.hearth.editor.core.TimelineSequence
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.TrimSequenceClip
import dev.hearth.editor.core.UndoVideoEdit
import dev.hearth.editor.core.VideoTrimPlan
import dev.hearth.editor.core.audioTrack
import dev.hearth.editor.core.singleVideoTrimPlan
import dev.hearth.editor.core.timelineSequencePlan
import dev.hearth.feature.video.*
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun VideoTrimScreen(
    project: EditorProject,
    store: ProjectStore,
    onBack: () -> Unit,
    onProjectSaved: (EditorProject) -> Unit,
    onShareReady: (PreparedShare) -> Unit,
    language: AppLanguage = AppLanguage.EN,
    page: VideoPage = VideoPage.TIMELINE,
    onPageChange: (VideoPage) -> Unit = {},
    showGrid: Boolean = false,
    onDraftChanged: (Boolean) -> Unit = {},
    onBusyChanged: (Boolean) -> Unit = {},
    draftGeneration: Int = 0,
    /** Opens the audio picker for this project at a timeline position; null hides the action. */
    onAddAudioFile: ((EditorProject, Long) -> Unit)? = null,
    /** Copies and inserts another local video after the selected clip, or at the end. */
    onAddVideoFile: ((EditorProject, Int) -> Unit)? = null,
) {
    val baseContext = LocalContext.current
    val configuration = LocalConfiguration.current
    val context =
        remember(baseContext, configuration, language) {
            baseContext.createConfigurationContext(
                Configuration(configuration).apply {
                    setLocale(Locale.forLanguageTag(language.code))
                }
            )
        }
    val pipeline = remember(store) { VideoTrimPipeline(context, store) }
    val renderer = remember(store) { VideoSequenceRenderer(context, store) }
    val photoRenderer = remember(store) { PhotoPipeline(store) }
    val scope = rememberCoroutineScope()
    val currentProject by rememberUpdatedState(project)
    val temporaryPreview =
        remember(project.id, pipeline, renderer) {
            VideoDraftPreview(
                scope,
                { base -> currentProject == base },
                { candidate, cancelled, onProgress ->
                    if (candidate.timelineSequencePlan().isSingleVideo)
                        pipeline.render(candidate, cancelled, onProgress)
                    else renderer.render(candidate, cancelled, onProgress)
                },
            )
        }
    val temporaryState by temporaryPreview.state.collectAsState()
    val retainedTemporary by temporaryPreview.displayed.collectAsState()
    val initialPlan = remember(project) { runCatching { project.singleVideoTrimPlan() } }
    // V1 as saved clips. More than one clip, or a still, switches V01 from the source-range trim
    // to the timeline: the playhead is then output time and preview is the rendered sequence.
    val sequencePlan = remember(project) { runCatching { project.timelineSequencePlan() } }
    val sequenceMode = sequencePlan.getOrNull()?.isSingleVideo == false
    var startText by
        rememberSaveable(project.id, draftGeneration) {
            mutableStateOf(initialPlan.getOrNull()?.inUs?.let(::formatVideoSeconds).orEmpty())
        }
    var endText by
        rememberSaveable(project.id, draftGeneration) {
            mutableStateOf(initialPlan.getOrNull()?.outUs?.let(::formatVideoSeconds).orEmpty())
        }
    var sourceDuration by remember(project.id) { mutableStateOf<Long?>(null) }
    var artifact by remember(project.id) { mutableStateOf<RenderedVideoTrim?>(null) }
    var activeToken by remember(project.id) { mutableStateOf<AtomicBoolean?>(null) }
    var job by remember(project.id) { mutableStateOf<Job?>(null) }
    var status by remember(project.id) { mutableStateOf("") }
    var error by
        remember(project.id) {
            mutableStateOf(
                if (sequencePlan.isSuccess) null else initialPlan.exceptionOrNull()?.message
            )
        }
    var working by remember(project.id) { mutableStateOf<String?>(null) }
    var progress by remember(project.id) { mutableStateOf(0.0) }
    var pendingDocument by remember(project.id) { mutableStateOf<RenderedVideoTrim?>(null) }
    var selected by rememberSaveable(project.id) { mutableStateOf(true) }
    var precise by rememberSaveable(project.id) { mutableStateOf(false) }
    var playheadUs by
        rememberSaveable(project.id) {
            mutableStateOf(
                initialPlan.getOrNull()?.let { it.inUs + (it.outUs - it.inUs) / 2 } ?: 0L
            )
        }
    val timelineZoom = rememberSaveable(project.id) { mutableFloatStateOf(1f) }
    val playback = remember(project.id) { VideoPlaybackState().apply { seek(playheadUs) } }
    var audioDraft by
        rememberSaveable(project.id, draftGeneration, stateSaver = AudioDraftSaver) {
            mutableStateOf(AudioDraft())
        }
    var overlayDraft by
        rememberSaveable(project.id, draftGeneration, stateSaver = OverlayDraftSaver) {
            mutableStateOf(OverlayDraft())
        }
    var textDraft by
        rememberSaveable(project.id, draftGeneration, stateSaver = TextDraftSaver) {
            mutableStateOf(TextDraft())
        }
    var mediaFilter by
        rememberSaveable(project.id) {
            mutableStateOf(
                when (project.assets.firstOrNull()?.kind) {
                    dev.hearth.editor.core.AssetKind.PHOTO -> VideoMediaFilter.PHOTOS
                    dev.hearth.editor.core.AssetKind.AUDIO -> VideoMediaFilter.AUDIO
                    else -> VideoMediaFilter.VIDEOS
                }.name
            )
        }
    var selectedMediaId by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var selectedClipId by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var clipStartText by rememberSaveable(project.id, draftGeneration) { mutableStateOf("") }
    var clipEndText by rememberSaveable(project.id, draftGeneration) { mutableStateOf("") }
    var stillDurationText by rememberSaveable(project.id, draftGeneration) { mutableStateOf("") }
    var selectedSourceDuration by remember(project.id) { mutableStateOf<Long?>(null) }
    var clipDraftKey by
        rememberSaveable(project.id, draftGeneration) { mutableStateOf<String?>(null) }
    val selectedClip = sequencePlan.getOrNull()?.clips?.firstOrNull { it.clipId == selectedClipId }
    LaunchedEffect(selectedClip, draftGeneration) {
        selectedSourceDuration = null
        if (selectedClip != null) {
            val key =
                "${selectedClip.clipId}:${selectedClip.asset.id}:${selectedClip.inUs}:${selectedClip.outUs}"
            if (clipDraftKey != key) {
                clipStartText = formatVideoSeconds(selectedClip.inUs)
                clipEndText = formatVideoSeconds(selectedClip.outUs)
                stillDurationText = formatVideoSeconds(selectedClip.durationUs)
                clipDraftKey = key
            }
            if (selectedClip.kind == SequenceClipKind.VIDEO) {
                try {
                    selectedSourceDuration =
                        withContext(Dispatchers.IO) {
                            pipeline.sourceDurationUs(project, selectedClip.asset)
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: failure.toString()
                }
            }
        }
    }
    var stillPickerHash by rememberSaveable(project.id) { mutableStateOf<String?>(null) }
    var stillPickerIndex by rememberSaveable(project.id) { mutableStateOf(0) }
    val addFocusRequester = remember(project.id) { FocusRequester() }
    var priorPage by remember(project.id) { mutableStateOf(page) }
    var returnFocusToAdd by remember(project.id) { mutableStateOf(false) }
    var showExportDetails by rememberSaveable(project.id) { mutableStateOf(false) }
    var sourceHasAudio by remember(project.id) { mutableStateOf<Boolean?>(null) }
    val busy = working != null || pendingDocument != null
    val reportBusyChanged by rememberUpdatedState(onBusyChanged)
    LaunchedEffect(busy) { reportBusyChanged(busy) }

    val draftStart = runCatching { parseVideoSeconds(startText) }.getOrNull()
    val draftEnd = runCatching { parseVideoSeconds(endText) }.getOrNull()
    val duration = sourceDuration
    val validRange =
        duration != null &&
            draftStart != null &&
            draftEnd != null &&
            draftStart >= 0 &&
            draftEnd > draftStart &&
            draftEnd <= duration
    val savedPlan = runCatching { project.singleVideoTrimPlan() }.getOrNull()
    val isSaved = sequenceMode || savedPlan?.inUs == draftStart && savedPlan?.outUs == draftEnd
    val sequenceDuration = sequencePlan.getOrNull()?.durationUs

    val clipDraftStart = runCatching { parseVideoSeconds(clipStartText) }.getOrNull()
    val clipDraftEnd = runCatching { parseVideoSeconds(clipEndText) }.getOrNull()
    val clipDraftHold = runCatching { parseVideoSeconds(stillDurationText) }.getOrNull()
    val clipDraftDirty =
        selectedClip?.let {
            if (it.kind == SequenceClipKind.STILL) clipDraftHold != it.durationUs
            else clipDraftStart != it.inUs || clipDraftEnd != it.outUs
        } == true
    val clipDraftValid =
        selectedClip?.let {
            if (it.kind == SequenceClipKind.STILL)
                clipDraftHold != null &&
                    clipDraftHold in TimelineSequence.MIN_STILL_US..TimelineSequence.MAX_STILL_US
            else
                selectedSourceDuration != null &&
                    clipDraftStart != null &&
                    clipDraftEnd != null &&
                    clipDraftStart >= 0 &&
                    clipDraftEnd > clipDraftStart &&
                    clipDraftEnd <= checkNotNull(selectedSourceDuration)
        } == true

    // The preview command is a pure document transformation, never a history/store command.
    // Do not silently combine two independent forms into one saved edit.
    val supportedDraftDirty = !isSaved || clipDraftDirty
    val previewCommand: DocumentCommand? =
        when {
            clipDraftDirty && clipDraftValid && isSaved ->
                if (selectedClip.kind == SequenceClipKind.STILL)
                    SetStillDuration(selectedClip.clipId, checkNotNull(clipDraftHold))
                else
                    TrimSequenceClip(
                        selectedClip.clipId,
                        checkNotNull(clipDraftStart),
                        checkNotNull(clipDraftEnd),
                        checkNotNull(selectedSourceDuration),
                    )
            !isSaved && validRange && !clipDraftDirty ->
                DocumentCommand.TrimVideo(
                    checkNotNull(draftStart),
                    checkNotNull(draftEnd),
                    checkNotNull(duration),
                )
            else -> null
        }
    val displayedTemporary = retainedTemporary?.takeIf {
        page == VideoPage.TIMELINE && supportedDraftDirty && it.request.base == project
    }
    val displayedArtifact =
        displayedTemporary?.rendered ?: artifact?.takeIf { it.project == project }
    val displayedPlan =
        displayedArtifact?.project?.let { runCatching { it.timelineSequencePlan() }.getOrNull() }
    val displayedDuration =
        if (sequenceMode) displayedPlan?.durationUs ?: sequenceDuration else duration
    val matchingRendering =
        (temporaryState as? VideoPreviewState.Rendering)?.takeIf {
            it.request.base == project && it.request.command == previewCommand
        }
    val matchingFailure =
        (temporaryState as? VideoPreviewState.Failed)?.takeIf {
            it.request?.base == project && it.request.command == previewCommand
        }
    val previewPath =
        displayedArtifact?.file?.absolutePath
            ?: initialPlan
                .getOrNull()
                ?.asset
                ?.takeIf { !sequenceMode }
                ?.let {
                    store.assetFile(project, it).absolutePath
                }

    fun clearPreview() {
        temporaryPreview.clear()
        artifact?.discard()
        artifact = null
        status = ""
        error = null
    }

    // A render made from any other saved document (A1, V1 clips, trim) is never previewed or
    // exported as current.
    LaunchedEffect(project) { if (artifact != null && artifact?.project != project) clearPreview() }

    /** Source time → output time while V01 still shows one source range. */
    fun timelinePlayhead(): Long {
        val plan = initialPlan.getOrNull()
        return if (sequenceMode || plan == null) playheadUs
        else (playheadUs - plan.inUs).coerceIn(0, plan.durationUs - 1)
    }

    /**
     * Only explicit Save/structural actions journal an edit; a matching preview may be promoted.
     */
    fun commitCommand(
        command: DocumentCommand,
        progressText: String,
        doneText: String,
        after: (EditorProject) -> Unit = {},
    ) {
        if (busy) return
        val expected = currentProject
        val prepared = temporaryPreview.take(expected, command)
        temporaryPreview.clear()
        playback.pause()
        working = progressText
        error = null
        scope.launch {
            var promoted = false
            try {
                val recorded =
                    if (command == UndoVideoEdit || command == RedoVideoEdit) command
                    else RecordVideoEdit(command)
                val saved = withContext(Dispatchers.IO) { store.commit(expected, recorded) }
                clearPreview()
                if (
                    prepared != null &&
                        prepared.project.copy(videoHistory = saved.project.videoHistory) ==
                            saved.project
                ) {
                    artifact = prepared.copy(project = saved.project)
                    promoted = true
                }
                saved.project
                    .runCatching { singleVideoTrimPlan() }
                    .getOrNull()
                    ?.let {
                        startText = formatVideoSeconds(it.inUs)
                        endText = formatVideoSeconds(it.outUs)
                    }
                onProjectSaved(saved.project)
                after(saved.project)
                status = doneText
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: failure.toString()
            } finally {
                if (!promoted) prepared?.discard()
                working = null
            }
        }
    }

    fun removeAudio(clipId: String) =
        commitCommand(
            RemoveAudioClip(clipId),
            languageText(language, "Removing audio…", "جارٍ إزالة الصوت…", "正在移除音频…"),
            languageText(language, "Audio removed and saved", "أُزيل الصوت وحُفظ", "音频已移除并保存"),
        )

    fun isSavedRange(plan: VideoTrimPlan): Boolean =
        runCatching {
                parseVideoSeconds(startText) == plan.inUs &&
                    parseVideoSeconds(endText) == plan.outUs
            }
            .getOrDefault(false)

    /** Where the rendered artifact's time 0 sits: the trim in point, or 0 for the sequence. */
    fun artifactOffset(): Long =
        displayedArtifact?.project?.let {
            runCatching { it.singleVideoTrimPlan().inUs }.getOrNull()
        } ?: 0L

    /** The saved video clip strictly containing the playhead, and the source time there. */
    fun splitTarget(): Pair<String, Long>? {
        val plan = sequencePlan.getOrNull() ?: return null
        if (!sequenceMode) {
            val single = initialPlan.getOrNull() ?: return null
            if (!(isSavedRange(single)) || playheadUs <= single.inUs || playheadUs >= single.outUs)
                return null
            return plan.clips.single().clipId to playheadUs
        }
        val clip =
            plan.clips.firstOrNull {
                it.kind == SequenceClipKind.VIDEO &&
                    playheadUs > it.startUs &&
                    playheadUs < it.startUs + it.durationUs
            } ?: return null
        return clip.clipId to clip.inUs + (playheadUs - clip.startUs)
    }

    fun split() {
        val (clipId, sourceUs) = splitTarget() ?: return
        val timeline = timelinePlayhead()
        val trackId = project.tracks.single { it.kind == TrackKind.VIDEO }.id
        commitCommand(
            SplitVideoClip(
                trackId,
                clipId,
                "c-${UUID.randomUUID().toString().takeLast(12)}",
                sourceUs,
            ),
            languageText(language, "Splitting…", "جارٍ التقسيم…", "正在分割…"),
            languageText(language, "Clip split and saved", "قُسّم المقطع وحُفظ", "片段已分割并保存"),
        ) {
            playheadUs = timeline
        }
    }

    val stillPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val expected = stillPickerHash
            val index = stillPickerIndex
            stillPickerHash = null
            if (uri == null) return@rememberLauncherForActivityResult
            val base = currentProject
            if (expected != ProjectRevision.of(base)) {
                error =
                    languageText(
                        language,
                        "This project changed while the photo picker was open. Choose it again.",
                        "تغيّر هذا المشروع أثناء فتح منتقي الصور. اختر الصورة مجددًا.",
                        "照片选择器打开期间项目已更改。请重新选择。",
                    )
                return@rememberLauncherForActivityResult
            }
            val timeline = timelinePlayhead()
            playback.pause()
            working = languageText(language, "Adding photo…", "جارٍ إضافة الصورة…", "正在添加照片…")
            error = null
            scope.launch {
                try {
                    val saved =
                        withContext(Dispatchers.IO) { store.importStillImage(base, uri, index) }
                    clearPreview()
                    onProjectSaved(saved.project)
                    playheadUs = timeline
                    status =
                        languageText(
                            language,
                            "Photo added to V1 and saved",
                            "أُضيفت الصورة إلى V1 وحُفظت",
                            "照片已添加到 V1 并保存",
                        )
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    error = failure.message ?: failure.toString()
                } finally {
                    working = null
                }
            }
        }

    fun addStill() {
        val plan = sequencePlan.getOrNull() ?: return
        if (busy) return
        val selectedIndex = plan.clips.indexOfFirst { it.clipId == selectedClipId }
        stillPickerIndex = if (selectedIndex >= 0) selectedIndex + 1 else plan.clips.size
        stillPickerHash = ProjectRevision.of(project)
        stillPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    // Linked stills whose photo project has a newer saved revision than the one rendered.
    var staleLinks by remember(project) { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(project) {
        staleLinks =
            withContext(Dispatchers.IO) {
                sequencePlan
                    .getOrNull()
                    ?.clips
                    .orEmpty()
                    .filter { clip ->
                        val link = clip.asset.linkedPhoto ?: return@filter false
                        runCatching {
                                ProjectRevision.of(store.open(link.photoProjectId).project) !=
                                    link.photoRevision
                            }
                            .getOrDefault(false)
                    }
                    .map { it.clipId }
                    .toSet()
            }
    }

    fun updateLinkedStill(clipId: String) {
        if (busy) return
        val clip = sequencePlan.getOrNull()?.clips?.firstOrNull { it.clipId == clipId } ?: return
        val link = clip.asset.linkedPhoto ?: return
        playback.pause()
        working =
            languageText(language, "Updating from photo…", "جارٍ التحديث من الصورة…", "正在从照片更新…")
        error = null
        scope.launch {
            try {
                val saved =
                    withContext(Dispatchers.IO) {
                        LegacyWriterOwnership.withWriter {
                            val photo = store.open(link.photoProjectId).project
                            val bitmap = photoRenderer.render(photo)
                            val png =
                                try {
                                    java.io
                                        .ByteArrayOutputStream()
                                        .also {
                                            check(
                                                bitmap.compress(
                                                    android.graphics.Bitmap.CompressFormat.PNG,
                                                    100,
                                                    it,
                                                )
                                            ) {
                                                "PNG render failed"
                                            }
                                        }
                                        .toByteArray()
                                } finally {
                                    bitmap.recycle()
                                }
                            store.replaceStillPng(
                                currentProject,
                                clipId,
                                clip.asset.id,
                                png,
                                clip.asset.displayName,
                                photo,
                                PhotoLinkRef(photo.id, ProjectRevision.of(photo)),
                            )
                        }
                    }
                clearPreview()
                onProjectSaved(saved.project)
                status =
                    languageText(
                        language,
                        "Still updated from the photo and saved",
                        "حُدِّثت الصورة الثابتة من الصورة وحُفظت",
                        "静态图已从照片更新并保存",
                    )
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: failure.toString()
            } finally {
                working = null
            }
        }
    }

    fun renderTimeline() {
        if (busy || !BuildConfig.VIDEO_TRIM_AVAILABLE) return
        playback.pause()
        temporaryPreview.request(currentProject, previewCommand)
    }

    // The application confirms dirty-workspace exit before disposal cancels native work.
    fun leave() {
        onBack()
    }

    DisposableEffect(project.id) {
        onDispose {
            activeToken?.set(true)
            job?.cancel()
            temporaryPreview.clear()
            artifact?.discard()
            reportBusyChanged(false)
        }
    }

    val singleAsset = initialPlan.getOrNull()?.asset
    var lastSequenceMode by remember(project.id) { mutableStateOf(sequenceMode) }
    LaunchedEffect(sequenceMode) {
        // Back to one source range (a clip was removed): show that saved range, not an old draft.
        if (lastSequenceMode && !sequenceMode)
            initialPlan.getOrNull()?.let {
                startText = formatVideoSeconds(it.inUs)
                endText = formatVideoSeconds(it.outUs)
                playheadUs = it.inUs + playheadUs.coerceIn(0, it.durationUs - 1)
            }
        lastSequenceMode = sequenceMode
    }
    LaunchedEffect(project.id, singleAsset) {
        if (initialPlan.isSuccess)
            try {
                sourceDuration = withContext(Dispatchers.IO) { pipeline.sourceDurationUs(project) }
                playheadUs = playheadUs.coerceIn(0, checkNotNull(sourceDuration))
                sourceHasAudio =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                val extractor = MediaExtractor()
                                try {
                                    extractor.setDataSource(
                                        store
                                            .assetFile(project, project.singleVideoTrimPlan().asset)
                                            .absolutePath
                                    )
                                    (0 until extractor.trackCount).any {
                                        extractor
                                            .getTrackFormat(it)
                                            .getString(MediaFormat.KEY_MIME)
                                            ?.startsWith("audio/") == true
                                    }
                                } finally {
                                    extractor.release()
                                }
                            }
                            .getOrNull()
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                error = failure.message ?: failure.toString()
            }
    }

    fun export(rendered: RenderedVideoTrim, document: android.net.Uri? = null) {
        val token = AtomicBoolean(false)
        activeToken = token
        error = null
        status = ""
        working = context.getString(R.string.video_exporting)
        job = scope.launch {
            var destination = document
            var copyCompleted = false
            var accepted = false
            try {
                withContext(Dispatchers.IO) {
                    if (document == null)
                        destination = pipeline.exportToMediaStore(rendered, token::get)
                    else pipeline.exportToDocument(rendered, document, token::get)
                    copyCompleted = true
                }
                ensureActive()
                accepted = true
                status =
                    context.getString(
                        if (document == null) R.string.video_exported_movies
                        else R.string.video_exported_document
                    )
            } catch (cancelled: CancellationException) {
                status = context.getString(R.string.video_export_cancelled)
            } catch (failure: Throwable) {
                error = failure.message ?: failure.toString()
            } finally {
                // The IO call can finish while navigation cancels its dispatcher handoff.
                // Remove only this request's newly created destination in that case.
                if (copyCompleted && !accepted)
                    destination?.let { uri ->
                        withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { context.contentResolver.delete(uri, null, null) }
                        }
                    }
                if (activeToken === token) {
                    working = null
                    activeToken = null
                    job = null
                }
            }
        }
    }

    val documentPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri
            ->
            val rendered = pendingDocument
            pendingDocument = null
            if (
                uri != null &&
                    rendered != null &&
                    rendered === artifact &&
                    rendered.project == currentProject
            ) {
                export(rendered, uri)
            } else if (uri != null) {
                scope.launch {
                    val removed =
                        withContext(Dispatchers.IO) {
                            runCatching { context.contentResolver.delete(uri, null, null) > 0 }
                                .getOrDefault(false)
                        }
                    error =
                        context.getString(
                            if (removed) R.string.video_preview_changed
                            else R.string.video_unused_destination
                        )
                }
            }
        }

    fun saveTrim() {
        if (busy || isSaved || !validRange || clipDraftDirty) return
        commitCommand(
            DocumentCommand.TrimVideo(
                checkNotNull(draftStart),
                checkNotNull(draftEnd),
                checkNotNull(duration),
            ),
            languageText(language, "Saving trim…", "جارٍ حفظ القص…", "正在保存裁剪…"),
            languageText(language, "Trim saved", "حُفظ القص", "裁剪已保存"),
        ) { saved ->
            playheadUs = saved.singleVideoTrimPlan().inUs
            playback.seek(0)
        }
    }

    fun scrub(timeUs: Long) {
        playback.pause()
        if (sequenceMode) {
            playheadUs = timeUs.coerceIn(0, (displayedDuration ?: 1) - 1)
            playback.seek(playheadUs)
            return
        }
        val renderedPlan =
            displayedArtifact?.project?.let { runCatching { it.singleVideoTrimPlan() }.getOrNull() }
        playheadUs =
            if (renderedPlan == null) timeUs
            else timeUs.coerceIn(renderedPlan.inUs, renderedPlan.outUs)
        playback.seek(if (renderedPlan == null) playheadUs else playheadUs - renderedPlan.inUs)
    }

    fun updateRange(start: Long, end: Long, startEdge: Boolean) {
        if (busy || clipDraftDirty || !BuildConfig.VIDEO_TRIM_AVAILABLE) return
        playback.pause()
        startText = formatVideoSeconds(start)
        endText = formatVideoSeconds(end)
        // The fixed playhead remains in place; the source player previews the dragged edge.
        val edge = if (startEdge) start else end
        playheadUs = edge
        playback.seek((edge - artifactOffset()).coerceAtLeast(0))
    }

    fun exportCurrent() {
        if (busy || supportedDraftDirty) return
        artifact
            ?.takeIf { it.project == currentProject }
            ?.let { rendered ->
                if (Build.VERSION.SDK_INT >= 29) export(rendered)
                else {
                    pendingDocument = rendered
                    documentPicker.launch("Hearth-trim.mp4")
                }
            }
    }

    fun shareCurrent() {
        if (busy || supportedDraftDirty) return
        val rendered = artifact?.takeIf { it.project == currentProject }
        val sourcePlan = initialPlan.getOrNull()
        if (rendered == null && (sourcePlan == null || sequenceMode)) {
            error =
                languageText(
                    language,
                    "Render the timeline before sharing",
                    "عالج الخط الزمني قبل المشاركة",
                    "请先渲染时间线再分享",
                )
            return
        }
        val token = AtomicBoolean(false)
        activeToken = token
        error = null
        status = ""
        working =
            if (rendered != null) "Preparing rendered video share…"
            else "Preparing original video share…"
        job = scope.launch {
            var prepared: PreparedShare? = null
            try {
                prepared =
                    withContext(Dispatchers.IO) {
                        val share = OutgoingShare(baseContext.applicationContext)
                        if (rendered != null) share.video(rendered, token::get)
                        else
                            share.originalVideo(
                                store.assetFile(currentProject, checkNotNull(sourcePlan).asset),
                                sourcePlan.asset.displayName,
                                token::get,
                            )
                    }
                ensureActive()
                onShareReady(checkNotNull(prepared))
                prepared = null
            } catch (cancelled: CancellationException) {
                status = "Video share cancelled"
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: failure.toString()
            } finally {
                prepared?.discard()
                if (activeToken === token) {
                    working = null
                    activeToken = null
                    job = null
                }
            }
        }
    }

    val savedPreviewNeeded = sequencePlan.isSuccess
    LaunchedEffect(
        project,
        previewCommand,
        supportedDraftDirty,
        busy,
        page,
        artifact != null,
        duration,
        draftGeneration,
    ) {
        when {
            !BuildConfig.VIDEO_TRIM_AVAILABLE || busy -> temporaryPreview.clear()
            supportedDraftDirty && (previewCommand == null || page != VideoPage.TIMELINE) ->
                temporaryPreview.clear()
            previewCommand != null -> temporaryPreview.request(project, previewCommand)
            artifact?.project == project -> temporaryPreview.clear()
            savedPreviewNeeded -> temporaryPreview.request(project, null)
            else -> temporaryPreview.clear()
        }
    }
    LaunchedEffect(temporaryState, project, previewCommand) {
        val ready = temporaryState as? VideoPreviewState.Ready ?: return@LaunchedEffect
        if (ready.request.base != project || ready.request.command != previewCommand)
            return@LaunchedEffect
        if (ready.request.command == null) {
            val prepared = temporaryPreview.take(project, null) ?: return@LaunchedEffect
            artifact?.discard()
            artifact = prepared
            val offset = prepared.project.singleVideoTrimPlanOrNull()?.inUs ?: 0L
            val end = prepared.project.timelineSequencePlan().durationUs
            playback.seek((playheadUs - offset).coerceIn(0, end - 1))
        } else {
            val candidate = ready.request.candidate
            val candidatePlan = candidate.timelineSequencePlan()
            playback.pause()
            val single = candidate.singleVideoTrimPlanOrNull()
            if (single != null) {
                playheadUs = single.inUs
                playback.seek(0)
            } else {
                playheadUs =
                    candidatePlan.clips.firstOrNull { it.clipId == selectedClipId }?.startUs ?: 0L
                playback.seek(playheadUs)
            }
        }
    }

    val formsDirty =
        clipDraftDirty ||
            audioDraft != AudioDraft() ||
            overlayDraft != OverlayDraft() ||
            textDraft != TextDraft()
    val dirty = !isSaved || formsDirty
    val reportDraftChanged by rememberUpdatedState(onDraftChanged)
    LaunchedEffect(dirty) { reportDraftChanged(dirty) }
    LaunchedEffect(page) {
        // System back and deep links change the route without going through the toolbar callback.
        if (priorPage == VideoPage.ADD_MEDIA && page == VideoPage.TIMELINE) returnFocusToAdd = true
        priorPage = page
        playback.pause()
        playback.seek((playheadUs - artifactOffset()).coerceAtLeast(0))
    }
    LaunchedEffect(page, returnFocusToAdd) {
        if (page == VideoPage.TIMELINE && returnFocusToAdd) {
            addFocusRequester.requestFocus()
            returnFocusToAdd = false
        }
    }

    fun navigate(destination: VideoPage) {
        playback.pause()
        playback.seek((playheadUs - artifactOffset()).coerceAtLeast(0))
        onPageChange(destination)
    }

    val state =
        VideoWorkspaceState(
            title = project.title,
            sourceTitle =
                if (sequenceMode) languageText(language, "Timeline", "الخط الزمني", "时间线")
                else initialPlan.getOrNull()?.asset?.displayName ?: project.title,
            language = language,
            savedRange = isSaved,
            renderedPreview = artifact?.project == project,
            supportedVideoDraft = supportedDraftDirty,
            temporaryPreview = displayedTemporary != null,
            previewRendering = matchingRendering != null,
            previewProgress = matchingRendering?.progress?.toFloat(),
            previewError = matchingFailure?.message,
            playheadUs = playheadUs,
            sourceDurationUs = displayedDuration,
            startText = startText,
            endText = endText,
            rangeValid = validRange,
            rangeSelected = selected,
            preciseRange = precise,
            canTrim = BuildConfig.VIDEO_TRIM_AVAILABLE,
            playing = playback.playing,
            playerReady = playback.ready,
            hasAudio = sourceHasAudio,
            busy = busy,
            working = working,
            progress =
                if (working == context.getString(R.string.video_rendering)) progress.toFloat()
                else null,
            cancelling = activeToken?.get() == true,
            message = status.takeIf { it.isNotBlank() },
            error = error,
            audioClip =
                sequencePlan.getOrNull()?.let { plan ->
                    val clip = project.audioTrack()?.clips?.singleOrNull() ?: return@let null
                    TimelineAudioClip(
                        clip.id,
                        project.assets.firstOrNull { it.id == clip.assetId }?.displayName ?: "A1",
                        clip.startUs,
                        clip.durationUs,
                        plan.audioOutsideOutput,
                    )
                },
            audioImportAvailable = onAddAudioFile != null && sequencePlan.isSuccess,
            sequenceClips =
                sequencePlan.getOrNull()?.clips.orEmpty().map { clip ->
                    TimelineSequenceClip(
                        clip.clipId,
                        clip.asset.displayName,
                        clip.kind == SequenceClipKind.STILL,
                        clip.startUs,
                        clip.durationUs,
                        linked = clip.asset.linkedPhoto != null,
                        photoChanged = clip.clipId in staleLinks,
                    )
                },
            sequenceMode = sequenceMode,
            selectedClipId =
                selectedClipId?.takeIf { id ->
                    sequencePlan.getOrNull()?.clips?.any { it.clipId == id } == true
                },
            canSplit =
                !supportedDraftDirty && BuildConfig.VIDEO_TRIM_AVAILABLE && splitTarget() != null,
            stillImportAvailable = BuildConfig.VIDEO_TRIM_AVAILABLE && sequencePlan.isSuccess,
            videoImportAvailable =
                BuildConfig.VIDEO_TRIM_AVAILABLE &&
                    onAddVideoFile != null &&
                    sequencePlan.isSuccess,
            canUndo = !dirty && project.videoHistory?.undo?.isNotEmpty() == true,
            canRedo = !dirty && project.videoHistory?.redo?.isNotEmpty() == true,
            clipEdit =
                selectedClip?.let {
                    VideoClipEditState(
                        it.clipId,
                        it.asset.displayName,
                        it.kind == SequenceClipKind.STILL,
                        clipStartText,
                        clipEndText,
                        stillDurationText,
                        selectedSourceDuration,
                        clipDraftValid,
                        clipDraftDirty,
                        BuildConfig.VIDEO_TRIM_AVAILABLE && isSaved,
                    )
                },
        )
    fun action(value: VideoWorkspaceAction) {
        val changesOtherSavedState =
            value == VideoWorkspaceAction.Undo ||
                value == VideoWorkspaceAction.Redo ||
                value == VideoWorkspaceAction.AddVideoFile ||
                value == VideoWorkspaceAction.AddAudioFile ||
                value == VideoWorkspaceAction.AddStillPhoto ||
                value == VideoWorkspaceAction.SplitAtPlayhead ||
                value == VideoWorkspaceAction.RenderTrim ||
                value == VideoWorkspaceAction.RenderTimeline ||
                value is VideoWorkspaceAction.MoveClip ||
                value is VideoWorkspaceAction.RemoveClip ||
                value is VideoWorkspaceAction.RemoveAudioClip ||
                value is VideoWorkspaceAction.UpdateLinkedStill
        if (
            supportedDraftDirty &&
                changesOtherSavedState &&
                !(value == VideoWorkspaceAction.RenderTrim && !clipDraftDirty)
        ) {
            error =
                languageText(
                    language,
                    "Save or cancel the video draft before changing the saved timeline.",
                    "احفظ مسودة الفيديو أو ألغها قبل تغيير الخط الزمني المحفوظ.",
                    "请先保存或取消视频草稿，再修改已保存的时间线。",
                )
            return
        }
        when (value) {
            VideoWorkspaceAction.Undo ->
                commitCommand(
                    UndoVideoEdit,
                    languageText(language, "Undoing…", "جارٍ التراجع…", "正在撤销…"),
                    languageText(
                        language,
                        "Edit undone and saved",
                        "تُراجع عن التعديل وحُفظ",
                        "已撤销编辑并保存",
                    ),
                ) {
                    selectedClipId = null
                    playheadUs = it.singleVideoTrimPlanOrNull()?.inUs ?: 0L
                }
            VideoWorkspaceAction.Redo ->
                commitCommand(
                    RedoVideoEdit,
                    languageText(language, "Redoing…", "جارٍ الإعادة…", "正在重做…"),
                    languageText(
                        language,
                        "Edit redone and saved",
                        "أُعيد التعديل وحُفظ",
                        "已重做编辑并保存",
                    ),
                ) {
                    selectedClipId = null
                    playheadUs = it.singleVideoTrimPlanOrNull()?.inUs ?: 0L
                }
            VideoWorkspaceAction.AddVideoFile ->
                if (!busy && BuildConfig.VIDEO_TRIM_AVAILABLE) {
                    val clips = sequencePlan.getOrNull()?.clips.orEmpty()
                    val selectedIndex = clips.indexOfFirst { it.clipId == selectedClipId }
                    playback.pause()
                    onAddVideoFile?.invoke(
                        project,
                        if (selectedIndex >= 0) selectedIndex + 1 else clips.size,
                    )
                }
            VideoWorkspaceAction.DiscardClipEdit ->
                if (!busy && selectedClip != null) {
                    playback.pause()
                    temporaryPreview.clear()
                    clipStartText = formatVideoSeconds(selectedClip.inUs)
                    clipEndText = formatVideoSeconds(selectedClip.outUs)
                    stillDurationText = formatVideoSeconds(selectedClip.durationUs)
                    playheadUs = if (sequenceMode) selectedClip.startUs else selectedClip.inUs
                    val savedOffset = artifact?.project?.singleVideoTrimPlanOrNull()?.inUs ?: 0L
                    playback.seek((playheadUs - savedOffset).coerceAtLeast(0))
                }
            VideoWorkspaceAction.DismissClipEditor ->
                if (!busy && selectedClip != null) {
                    playback.pause()
                    temporaryPreview.clear()
                    clipStartText = formatVideoSeconds(selectedClip.inUs)
                    clipEndText = formatVideoSeconds(selectedClip.outUs)
                    stillDurationText = formatVideoSeconds(selectedClip.durationUs)
                    playheadUs = if (sequenceMode) selectedClip.startUs else selectedClip.inUs
                    val savedOffset = artifact?.project?.singleVideoTrimPlanOrNull()?.inUs ?: 0L
                    playback.seek((playheadUs - savedOffset).coerceAtLeast(0))
                    selectedClipId = null
                }
            VideoWorkspaceAction.DiscardTrimDraft ->
                if (!busy && savedPlan != null) {
                    playback.pause()
                    temporaryPreview.clear()
                    startText = formatVideoSeconds(savedPlan.inUs)
                    endText = formatVideoSeconds(savedPlan.outUs)
                    playheadUs = savedPlan.inUs
                    playback.seek(if (artifact != null) 0 else savedPlan.inUs)
                }
            is VideoWorkspaceAction.ClipStartText ->
                if (!busy && isSaved) clipStartText = value.value
            is VideoWorkspaceAction.ClipEndText -> if (!busy && isSaved) clipEndText = value.value
            is VideoWorkspaceAction.StillDurationText ->
                if (!busy && isSaved) stillDurationText = value.value
            VideoWorkspaceAction.CommitClipEdit ->
                if (!busy && BuildConfig.VIDEO_TRIM_AVAILABLE && clipDraftValid && clipDraftDirty) {
                    val command =
                        if (selectedClip.kind == SequenceClipKind.STILL)
                            SetStillDuration(selectedClip.clipId, checkNotNull(clipDraftHold))
                        else
                            TrimSequenceClip(
                                selectedClip.clipId,
                                checkNotNull(clipDraftStart),
                                checkNotNull(clipDraftEnd),
                                checkNotNull(selectedSourceDuration),
                            )
                    commitCommand(
                        command,
                        languageText(language, "Saving clip…", "جارٍ حفظ المقطع…", "正在保存片段…"),
                        languageText(
                            language,
                            "Clip change saved",
                            "حُفظ تعديل المقطع",
                            "片段更改已保存",
                        ),
                    ) { saved ->
                        val savedClip =
                            saved.timelineSequencePlan().clips.first {
                                it.clipId == selectedClip.clipId
                            }
                        playheadUs = if (sequenceMode) savedClip.startUs else savedClip.inUs
                        playback.seek(if (sequenceMode) playheadUs else 0)
                        selectedClipId = null
                    }
                }
            VideoWorkspaceAction.Back ->
                if (page == VideoPage.TIMELINE) leave() else navigate(VideoPage.TIMELINE)
            is VideoWorkspaceAction.Page -> navigate(value.page)
            VideoWorkspaceAction.PlayPause -> playback.toggle()
            is VideoWorkspaceAction.Seek -> scrub(value.sourceTimeUs)
            VideoWorkspaceAction.TogglePrecise -> {
                selected = true
                precise = !precise
            }
            VideoWorkspaceAction.ToggleSelection -> selected = !selected
            is VideoWorkspaceAction.StartText ->
                if (!busy && !clipDraftDirty) {
                    playback.pause()
                    startText = value.value
                }
            is VideoWorkspaceAction.EndText ->
                if (!busy && !clipDraftDirty) {
                    playback.pause()
                    endText = value.value
                }
            VideoWorkspaceAction.RenderTrim ->
                if (!busy && BuildConfig.VIDEO_TRIM_AVAILABLE) saveTrim()
            VideoWorkspaceAction.Cancel -> {
                activeToken?.set(true)
                status = context.getString(R.string.video_cancelling)
            }
            is VideoWorkspaceAction.AudioChanged -> if (!busy) audioDraft = value.draft
            is VideoWorkspaceAction.OverlayChanged -> if (!busy) overlayDraft = value.draft
            is VideoWorkspaceAction.TextChanged -> if (!busy) textDraft = value.draft
            is VideoWorkspaceAction.MediaFilter -> {
                mediaFilter = value.filter.name
                selectedMediaId = null
            }
            is VideoWorkspaceAction.SelectMedia ->
                selectedMediaId = if (selectedMediaId == value.id) null else value.id
            VideoWorkspaceAction.AddAudioFile ->
                if (!busy) {
                    playback.pause()
                    // A1 is placed on the output timeline.
                    val timelineUs =
                        if (sequenceMode) playheadUs.coerceIn(0, (sequenceDuration ?: 1) - 1)
                        else timelinePlayhead()
                    onAddAudioFile?.invoke(project, timelineUs)
                }
            is VideoWorkspaceAction.RemoveAudioClip -> removeAudio(value.clipId)
            VideoWorkspaceAction.SplitAtPlayhead ->
                if (!busy && BuildConfig.VIDEO_TRIM_AVAILABLE) split()
            VideoWorkspaceAction.AddStillPhoto -> if (BuildConfig.VIDEO_TRIM_AVAILABLE) addStill()
            is VideoWorkspaceAction.SelectClip ->
                if (!busy) {
                    if (supportedDraftDirty)
                        error =
                            languageText(
                                language,
                                "Save or cancel the video draft before selecting another clip.",
                                "احفظ مسودة الفيديو أو ألغها قبل اختيار مقطع آخر.",
                                "请先保存或取消视频草稿，再选择其他片段。",
                            )
                    else selectedClipId = if (selectedClipId == value.clipId) null else value.clipId
                }
            is VideoWorkspaceAction.MoveClip ->
                commitCommand(
                    MoveSequenceClip(value.clipId, value.toIndex),
                    languageText(language, "Moving clip…", "جارٍ نقل المقطع…", "正在移动片段…"),
                    languageText(language, "Clip moved and saved", "نُقل المقطع وحُفظ", "片段已移动并保存"),
                )
            is VideoWorkspaceAction.RemoveClip ->
                commitCommand(
                    RemoveSequenceClip(value.clipId),
                    languageText(language, "Removing clip…", "جارٍ إزالة المقطع…", "正在移除片段…"),
                    languageText(
                        language,
                        "Clip removed and saved",
                        "أُزيل المقطع وحُفظ",
                        "片段已移除并保存",
                    ),
                ) {
                    selectedClipId = null
                    playheadUs = 0
                }
            is VideoWorkspaceAction.UpdateLinkedStill -> updateLinkedStill(value.clipId)
            VideoWorkspaceAction.RenderTimeline ->
                if (!busy && BuildConfig.VIDEO_TRIM_AVAILABLE) renderTimeline()
            VideoWorkspaceAction.RetryPreview ->
                if (!busy && (!supportedDraftDirty || previewCommand != null)) renderTimeline()
        }
    }

    val preview: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            if (previewPath != null)
                VideoArtifactPlayer(
                    previewPath,
                    autoplay = false,
                    playback = playback,
                    onPosition = { position ->
                        val limit = displayedDuration
                        playheadUs =
                            (artifactOffset() + position).coerceAtMost(limit ?: Long.MAX_VALUE)
                    },
                    onError = { error = it },
                    modifier = Modifier.fillMaxSize(),
                )
            else if (sequenceMode)
                Text(
                    languageText(
                        language,
                        if (matchingRendering != null) "Preparing timeline preview…"
                        else "Timeline preview unavailable",
                        if (matchingRendering != null) "جارٍ إعداد معاينة الخط الزمني…"
                        else "معاينة الخط الزمني غير متاحة",
                        if (matchingRendering != null) "正在准备时间线预览…" else "时间线预览不可用",
                    ),
                    color = HearthColors.textSecondary,
                    style = HearthType.caption,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            if (showGrid && page != VideoPage.EXPORT)
                Canvas(Modifier.fillMaxSize()) {
                    for (index in 1..2) {
                        val x = size.width * index / 3
                        val y = size.height * index / 3
                        drawLine(
                            HearthColors.selection.copy(alpha = .5f),
                            Offset(x, 0f),
                            Offset(x, size.height),
                            1.dp.toPx(),
                        )
                        drawLine(
                            HearthColors.selection.copy(alpha = .5f),
                            Offset(0f, y),
                            Offset(size.width, y),
                            1.dp.toPx(),
                        )
                    }
                }
        }
    }
    val timeline: @Composable () -> Unit = {
        if (sequenceMode && displayedDuration != null)
            VideoSourceTimeline(
                zoomState = timelineZoom,
                durationUs = displayedDuration,
                startUs = 0,
                endUs = displayedDuration,
                playheadUs = playheadUs.coerceIn(0, displayedDuration),
                title = state.sourceTitle,
                selected = false,
                editable = false,
                onSelected = {},
                onScrub = ::scrub,
                onRange = { _, _, _ -> },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                rangeLabel =
                    languageText(language, "Timeline (output)", "الخط الزمني (المخرج)", "时间线（输出）"),
            )
        else if (validRange)
            VideoSourceTimeline(
                zoomState = timelineZoom,
                durationUs = checkNotNull(duration),
                startUs = checkNotNull(draftStart),
                endUs = checkNotNull(draftEnd),
                playheadUs = playheadUs,
                title = state.sourceTitle,
                selected = selected,
                editable = !busy && !clipDraftDirty && BuildConfig.VIDEO_TRIM_AVAILABLE,
                onSelected = { selected = true },
                onScrub = ::scrub,
                onRange = ::updateRange,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        else
            Text(
                context.getString(
                    if (duration == null) R.string.video_reading_duration
                    else R.string.video_invalid_range
                ),
                color = HearthColors.textSecondary,
                style = HearthType.caption,
                modifier = Modifier.padding(16.dp),
            )
    }
    val screenModifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding()
    CompositionLocalProvider(LocalContext provides context) {
        when (page) {
            VideoPage.TIMELINE ->
                TimelineScreen(
                    state,
                    ::action,
                    screenModifier,
                    preview,
                    timeline,
                    addFocusRequester = addFocusRequester,
                )
            VideoPage.AUDIO_SELECTED ->
                AudioSelectedScreen(state, audioDraft, ::action, screenModifier, preview, timeline)
            VideoPage.OVERLAY_SELECTED ->
                OverlaySelectedScreen(
                    state,
                    overlayDraft,
                    ::action,
                    screenModifier,
                    preview,
                    timeline,
                )
            VideoPage.TEXT_SELECTED ->
                TextSelectedScreen(state, textDraft, ::action, screenModifier, preview, timeline)
            VideoPage.ADD_MEDIA ->
                AddMediaScreen(
                    state,
                    AddMediaState(
                        VideoMediaFilter.valueOf(mediaFilter),
                        selectedMediaId,
                        project.assets.mapNotNull { asset ->
                            val kind =
                                when (asset.kind) {
                                    dev.hearth.editor.core.AssetKind.PHOTO -> HearthMediaKind.Photo
                                    dev.hearth.editor.core.AssetKind.VIDEO -> HearthMediaKind.Video
                                    dev.hearth.editor.core.AssetKind.AUDIO -> HearthMediaKind.Audio
                                }
                            VideoMediaItem(asset.id, asset.displayName, kind)
                        },
                    ),
                    ::action,
                    screenModifier,
                    preview,
                    timeline,
                    thumbnail = { item, modifier ->
                        val asset = project.assets.firstOrNull { it.id == item.id }
                        if (asset == null) HearthThumbnailSlot(item.kind, item.title, modifier)
                        else ProjectAssetThumbnail(project, asset, store, modifier)
                    },
                )
            VideoPage.VIDEO_CLIP_AUDIO ->
                VideoClipAudioScreen(state, audioDraft, ::action, screenModifier, preview, timeline)
            VideoPage.EXPORT ->
                VideoExportDestination(
                    state,
                    !supportedDraftDirty && artifact != null && artifact?.project == project,
                    !supportedDraftDirty &&
                        initialPlan.getOrNull()?.let { plan ->
                            runCatching { store.assetFile(project, plan.asset).isFile }
                                .getOrDefault(false)
                        } == true,
                    Build.VERSION.SDK_INT >= 29,
                    showExportDetails,
                    onToggleDetails = { showExportDetails = !showExportDetails },
                    onBack = { navigate(VideoPage.TIMELINE) },
                    onExport = ::exportCurrent,
                    onShare = ::shareCurrent,
                    onCancel = { action(VideoWorkspaceAction.Cancel) },
                    modifier = screenModifier,
                    preview = preview,
                )
        }
    }
}

private fun languageText(language: AppLanguage, en: String, ar: String, zh: String): String =
    when (language) {
        AppLanguage.EN -> en
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
    }

private fun EditorProject.singleVideoTrimPlanOrNull(): VideoTrimPlan? =
    runCatching { singleVideoTrimPlan() }.getOrNull()
