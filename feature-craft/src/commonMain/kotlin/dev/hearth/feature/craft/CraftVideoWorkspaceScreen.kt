package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal enum class CraftCutPage(val initialTool: String) {
    TRIM(""), TRANSFORM("position"), TIMING("speed"), MOVE("move"), CLIP("transition"), AUDIO("enabled");

    fun forClip(clip: CraftClip) = when {
        !clip.track.startsWith("V") -> AUDIO
        this == AUDIO -> TRIM
        else -> this
    }
}

private const val VIDEO_MONITOR_SHARE = .52f
private const val VIDEO_MONITOR_EXPANDED = .68f

@Composable
internal fun CraftVideoWorkspaceScreen(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    onAssistant: (() -> Unit)?,
    handleBack: CraftBackHandler,
    timelinePanelRanking: CraftTimelinePanelRanking?,
    onRankTimelinePanels: ((CraftTimelinePanelOfferBasis) -> Unit)?,
    onTimelinePanelContextChanged: ((CraftTimelinePanelOfferBasis?) -> Unit)?,
    timelinePanelSuggestionsEnabled: Boolean,
    side: Boolean,
) {
    val playhead = rememberUpdatedState(state.time)
    val picture = rememberUpdatedState(state.image)
    // A playback frame changes only the picture and clock. Keep the same instance for
    // the disabled inspectors and dock, but propagate all other changes immediately.
    val controls = if (state.playing) {
        val anchor = remember(state.projectId, state.activeVideoSequenceId, state.revision) {
            state.time to state.image
        }
        val snapshot = state.copy(time = anchor.first, image = anchor.second)
        remember(snapshot) { snapshot }
    } else state
    CraftVideoWorkspaceContent(
        controls, playhead, picture, onAction, modifier, onAssistant, handleBack,
        timelinePanelRanking, onRankTimelinePanels, onTimelinePanelContextChanged, timelinePanelSuggestionsEnabled, side,
    )
}

@Composable
private fun CraftVideoMonitor(
    state: CraftWorkspaceState,
    picture: State<ImageBitmap?>,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    videoPositionClip: String?,
) {
    if (!state.playing) {
        // Always use the latest still, including the high-quality refresh after pause.
        CraftPreviewPane(state, onAction, modifier, videoPositionClip = videoPositionClip)
        return
    }
    Box(
        modifier.background(HearthColors.surface2).hearthTag("craft.preview")
            .clickable(
                role = Role.Button,
                onClickLabel = state.text("Pause", "إيقاف مؤقت", "暂停"),
            ) { onAction(CraftAction.PlayPause) },
    ) {
        picture.value?.let { Image(it, state.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun CraftVideoWorkspaceContent(
    state: CraftWorkspaceState,
    playhead: State<Long>,
    picture: State<ImageBitmap?>,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    onAssistant: (() -> Unit)?,
    handleBack: CraftBackHandler,
    timelinePanelRanking: CraftTimelinePanelRanking?,
    onRankTimelinePanels: ((CraftTimelinePanelOfferBasis) -> Unit)?,
    onTimelinePanelContextChanged: ((CraftTimelinePanelOfferBasis?) -> Unit)?,
    timelinePanelSuggestionsEnabled: Boolean,
    side: Boolean,
) {
    var area by rememberSaveable(state.projectId) { mutableStateOf(CraftDockItem.CLIP) }
    var cutPage by rememberSaveable(state.projectId) { mutableStateOf<CraftCutPage?>(null) }
    val cutOpen = cutPage != null
    var cutSession by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    var commandOpen by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var mediaPicker by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var toolPicker by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var exportConfirmation by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var landscapeShare by rememberSaveable(state.projectId) { mutableFloatStateOf(VIDEO_MONITOR_SHARE) }
    var playerOnly by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var pointerDown by remember { mutableStateOf(false) }
    var positionClip by remember(state.projectId) { mutableStateOf<String?>(null) }
    val saveableState = rememberSaveableStateHolder()
    val latestWorkspace by rememberUpdatedState(state)
    val latestContextCallback by rememberUpdatedState(onTimelinePanelContextChanged)
    val exporting = state.panel == CraftPanel.EXPORT
    val pane = when {
        commandOpen -> CraftDockItem.ALL
        area != CraftDockItem.CLIP || cutOpen -> area
        else -> null
    }
    val monitorClip = positionClip.takeIf { pane == CraftDockItem.CLIP && !toolPicker && !exportConfirmation }

    // A seek pauses at the picture the user is looking at and requests the full still.
    // A play/pause toggle could accidentally restart a clip that just ended.
    fun pauseForEditing() {
        if (state.playing) onAction(CraftAction.Seek(playhead.value))
    }

    fun showArea(next: CraftDockItem, page: CraftCutPage? = null) {
        area = next
        cutPage = page
        commandOpen = false
        onAction(CraftAction.Panel(next.panel))
        onAction(CraftAction.SelectTool(""))
    }
    fun openCut(page: CraftCutPage) = showArea(CraftDockItem.CLIP, page)
    fun openCommand(id: String) {
        pauseForEditing()
        commandOpen = true
        onAction(CraftAction.Panel(CraftPanel.TOOLS))
        onAction(CraftAction.SelectTool(id))
    }

    fun offerBasis() = if (!playerOnly && timelinePanelSuggestionsEnabled && area == CraftDockItem.CLIP &&
        !cutOpen && !commandOpen && !toolPicker && !exportConfirmation
    ) craftTimelinePanelOfferBasis(latestWorkspace) else null

    val basis = remember(
        playerOnly, timelinePanelSuggestionsEnabled, area, cutOpen, commandOpen, toolPicker, exportConfirmation,
        state.projectId, state.revision, state.panel, state.selectedTool, state.busy, state.playing,
        state.previewBusy, state.timelineSeekReady, state.gainAuditionActive, state.exportActive,
        state.draftCount, state.stagedTools, state.activeVideoSequenceId, state.clips, state.time,
        state.duration, state.tools,
    ) {
        offerBasis()
    }
    val ranking = timelinePanelRanking?.takeIf { it.basis == basis }
    val localOrder = basis?.candidates.orEmpty()
    val proposedPanels = remember(ranking, localOrder) {
        (ranking?.panels.orEmpty().filter { it in localOrder } + localOrder).distinct().take(3)
    }
    var shownPanels by remember(basis) { mutableStateOf(localOrder.take(3)) }
    LaunchedEffect(basis, proposedPanels, pointerDown) {
        if (!pointerDown) shownPanels = proposedPanels
    }
    // Keep the ruler at the same y coordinate while decoding a still, stepping
    // or playing. Never keep an actionable offer or trigger a model on stale data.
    var previousSuggestions by remember(
        state.projectId, state.activeVideoSequenceId, state.revision, pane, state.clips.firstOrNull { it.selected }?.id,
    ) { mutableStateOf(emptyList<CraftTimelinePanelId>()) }
    val transient = state.playing || state.previewBusy || !state.timelineSeekReady
    val visiblePanels = if (basis == null && transient && timelinePanelSuggestionsEnabled) previousSuggestions else shownPanels
    SideEffect {
        if (!transient || basis != null) previousSuggestions = shownPanels
    }
    LaunchedEffect(basis) { latestContextCallback?.invoke(basis) }
    DisposableEffect(Unit) { onDispose { latestContextCallback?.invoke(null) } }

    fun closeInspector() {
        if (commandOpen) showArea(area, cutPage) else showArea(CraftDockItem.CLIP)
    }
    fun dockOpen(item: CraftDockItem) {
        pauseForEditing()
        if (item == CraftDockItem.LAYERS) mediaPicker = true
        else if (item == area && item != CraftDockItem.CLIP) showArea(CraftDockItem.CLIP)
        else showArea(item)
    }
    fun shortcut(page: CraftCutPage) {
        cutSession++
        openCut(page)
    }
    fun timelineAction(event: CraftAction) {
        if (event == CraftAction.AddMedia) mediaPicker = true else onAction(event)
    }
    fun back() {
        if (playerOnly) {
            playerOnly = false
            return
        }
        if (latestWorkspace.busy) return
        when {
            latestWorkspace.panel == CraftPanel.EXPORT ->
                onAction(CraftAction.Panel(if (commandOpen) CraftPanel.TOOLS else area.panel))
            commandOpen || area != CraftDockItem.CLIP || cutOpen -> closeInspector()
            else -> onAction(CraftAction.Back)
        }
    }

    handleBack { back() }
    if (exporting) {
        // A newly requested export must not restore values saved by the manual export panel.
        if (state.videoExportPresetId != null) {
            CraftExportScreen(state, onAction, ::back, modifier)
        } else saveableState.SaveableStateProvider("video-export:${state.projectId}:${state.activeVideoSequenceId}") {
            CraftExportScreen(state, onAction, ::back, modifier)
        }
        return
    }
    // Reuse the editor clock, picture and actions. Changing the view never toggles playback.
    if (playerOnly) {
        HearthScaffold(modifier.hearthTag("craft.video.player")) {
            CraftWorkspaceStatus(state, onAction)
            CraftVideoMonitor(state, picture, onAction, Modifier.weight(1f).fillMaxWidth(), videoPositionClip = null)
            CraftTimelineStrip(
                state, playhead, onAction, 0.dp, ::shortcut, {}, {}, inspectorOpen = true, focused = true,
                onTogglePlayer = { playerOnly = false },
            )
        }
        return
    }
    saveableState.SaveableStateProvider("video-editor") {
        HearthScaffold(
            modifier.hearthTag("screen.craft.video").pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pointerDown = true
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pointerDown = false
                    }
                }
            },
            topBar = {
                CraftWorkspaceHeader(state, onAction, onAssistant, ::back, onExport = {
                    pauseForEditing()
                    if (state.draftCount > 0) exportConfirmation = true
                    else onAction(CraftAction.Panel(CraftPanel.EXPORT))
                })
            },
            bottomBar = {
                // Seeking already has an on-monitor indicator. A transient draft bar
                // would move the ruler under the user's finger during a drag.
                if (state.draftCount > 0 || state.busy) {
                    CraftDraftBar(state, onAction)
                } else if (visiblePanels.isNotEmpty() && onRankTimelinePanels != null) {
                    CraftPanelSuggestionsStrip(
                        state, visiblePanels, tagPrefix = "craft.video", enabled = basis != null,
                        label = { panel ->
                            when (panel) {
                                CraftTimelinePanelId.TRIM -> state.text("Trim", "قص", "修剪")
                                CraftTimelinePanelId.LOOK -> state.dockName(CraftDockItem.EFFECTS)
                                CraftTimelinePanelId.SOUND -> state.dockName(CraftDockItem.AUDIO)
                                CraftTimelinePanelId.TITLES -> state.dockName(CraftDockItem.TEXT)
                            }
                        },
                        rankingPending = ranking?.pending == true,
                        onChoose = { panel ->
                            if (basis != null && offerBasis() == basis && panel in basis.candidates) {
                                when (panel) {
                                    CraftTimelinePanelId.TRIM -> openCut(CraftCutPage.TRIM)
                                    CraftTimelinePanelId.LOOK -> showArea(CraftDockItem.EFFECTS)
                                    CraftTimelinePanelId.SOUND -> showArea(CraftDockItem.AUDIO)
                                    CraftTimelinePanelId.TITLES -> showArea(CraftDockItem.TEXT)
                                }
                            }
                        },
                        onRank = basis?.takeIf { it.candidates.size > 1 }?.let { current ->
                            { if (offerBasis() == current) onRankTimelinePanels(current) }
                        },
                    )
                }
                if (!side) CraftToolDock(state, craftVideoDock, area, onOpen = ::dockOpen)
            },
        ) {
            CraftWorkspaceStatus(state, onAction)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val density = LocalDensity.current
                    val typingTitle = pane == CraftDockItem.TEXT && WindowInsets.ime.getBottom(density) > 0
                    val width = with(density) { (maxWidth - 24.dp).toPx().coerceAtLeast(1f) }
                    val tracks = remember(state.clips) { state.clips.map { it.track }.distinct().size }
                    val space = videoTrackSpace(maxHeight, tracks, side, pane != null)
                    var requested by rememberSaveable(state.projectId, side) { mutableFloatStateOf(-1f) }
                    val trackHeight = space.height(requested)
                    val inlineExpand = maxWidth < 560.dp
                    @Composable
                    fun Monitor(slot: Modifier) {
                        Box(slot) {
                            CraftVideoMonitor(state, picture, onAction, Modifier.fillMaxSize(), videoPositionClip = monitorClip)
                            if (inlineExpand && state.duration > 0 && state.draftCount == 0) HearthIconButton(
                                HearthIconName.Resize, state.text("Expand player", "توسيع المشغل", "放大播放器"),
                                { playerOnly = true },
                                Modifier.align(Alignment.TopEnd).padding(6.dp).hearthTag("craft.video.player.toggle"),
                                enabled = !state.busy,
                            )
                        }
                    }
                    Column(Modifier.fillMaxSize()) {
                        if (side) {
                            val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
                            val range = videoMonitorRange(this@BoxWithConstraints.maxWidth)
                            val share = landscapeShare.coerceIn(range)
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                Monitor(Modifier.weight(share).fillMaxHeight())
                                if (range.endInclusive > range.start) CraftPreviewDivider(
                                    state, share > VIDEO_MONITOR_SHARE, Orientation.Horizontal,
                                    onDrag = { delta ->
                                        landscapeShare = (landscapeShare.coerceIn(range) + direction * delta / width).coerceIn(range)
                                    },
                                    onToggle = {
                                        landscapeShare = if (share > VIDEO_MONITOR_SHARE) VIDEO_MONITOR_SHARE else VIDEO_MONITOR_EXPANDED
                                    },
                                    Modifier.width(24.dp).fillMaxHeight(),
                                )
                                val tools = Modifier.weight(1f - share).fillMaxHeight()
                                if (pane != null) CraftVideoInspector(
                                    state, pane, ::closeInspector, onAction, tools, cutPage, cutSession, ::openCut,
                                    onAssistant, onPositionClip = { positionClip = it }, onTool = ::openCommand,
                                    side = true,
                                ) else CraftVideoShortcuts(
                                    state, ::timelineAction, ::shortcut, { showArea(CraftDockItem.AUDIO) },
                                    modifier = tools, expanded = true,
                                )
                            }
                        } else {
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                                val maxTrayHeight = if (typingTitle) maxHeight * .46f
                                    else (maxHeight * .58f).coerceAtLeast(128.dp)
                                Column(Modifier.fillMaxSize()) {
                                    Monitor(Modifier.weight(1f).fillMaxWidth())
                                    val videoPaneFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
                                    val videoPaneSlideIn = hearthMotionSpec<androidx.compose.ui.unit.IntOffset>(HearthMotion.standardMillis)
                                    val videoPaneFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
                                    AnimatedVisibility(
                                        visible = pane != null,
                                        enter = expandVertically(hearthGentleSpring()) +
                                            slideInVertically(hearthGentleSpring()) { it / 4 } +
                                            fadeIn(videoPaneFadeIn),
                                        exit = shrinkVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                                            slideOutVertically(hearthMotionSpec(HearthMotion.standardMillis)) { it / 4 } +
                                            fadeOut(videoPaneFadeOut),
                                    ) {
                                        AnimatedContent(
                                            targetState = pane,
                                            transitionSpec = {
                                                (fadeIn(videoPaneFadeIn) + slideInVertically(videoPaneSlideIn) { it / 12 }) togetherWith
                                                    fadeOut(videoPaneFadeOut)
                                            },
                                            label = "video inspector pane",
                                        ) { targetPane ->
                                            if (targetPane != null) {
                                                CraftVideoInspector(
                                                    state, targetPane, ::closeInspector, onAction,
                                                    Modifier.fillMaxWidth().heightIn(max = maxTrayHeight), cutPage, cutSession, ::openCut,
                                                    onAssistant = onAssistant, onPositionClip = { positionClip = it }, onTool = ::openCommand,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // Keep the same ruler and playhead when opening a side panel or resizing lanes.
                        if (!typingTitle) {
                            if (state.duration > 0 && space.maximum > space.minimum) {
                                CraftPreviewDivider(
                                    state, trackHeight > space.preferred, Orientation.Vertical,
                                    onDrag = { delta ->
                                        requested = (space.height(requested).value - delta / density.density)
                                            .coerceIn(space.minimum.value, space.maximum.value)
                                    },
                                    onToggle = {
                                        requested = if (trackHeight > space.preferred) -1f else space.maximum.value
                                    },
                                    Modifier.fillMaxWidth().height(20.dp), timeline = true,
                                )
                            }
                            CraftTimelineStrip(
                                state, playhead, ::timelineAction, trackHeight,
                                inspectorOpen = pane != null || side,
                                onCut = ::shortcut,
                                onSound = { showArea(CraftDockItem.AUDIO) },
                                onTools = {
                                    pauseForEditing()
                                    toolPicker = true
                                },
                                onTogglePlayer = { playerOnly = true },
                            )
                        }
                    }
                }
                if (side) VideoToolRail(state, area, ::dockOpen)
            }
        }
    }
    if (mediaPicker) {
        CraftVideoMediaSheet(state, { mediaPicker = false }) { action ->
            mediaPicker = false
            showArea(CraftDockItem.CLIP)
            onAction(action)
        }
    }
    if (toolPicker) {
        CraftToolPicker(state, state.tools, { toolPicker = false }) { id ->
            toolPicker = false
            openCommand(id)
        }
    }
    if (exportConfirmation) {
        CraftDraftExportConfirmation(state, onAction, onClose = { exportConfirmation = false })
    }
}

@Composable
private fun CraftVideoInspector(
    state: CraftWorkspaceState,
    pane: CraftDockItem,
    close: () -> Unit,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    cutPage: CraftCutPage?,
    cutSession: Int,
    onCut: (CraftCutPage) -> Unit,
    onAssistant: (() -> Unit)?,
    onPositionClip: (String?) -> Unit,
    onTool: (String) -> Unit,
    side: Boolean = false,
) {
    val selected = state.clips.firstOrNull { it.selected }
    val title = when (pane) {
        CraftDockItem.CLIP -> selected?.let { "${it.track} · ${state.videoClipLabel(it)} · ${timelineTime(it.duration)}" }
            ?: state.text("Selected clip", "المقطع المحدد", "所选剪辑")
        CraftDockItem.ALL -> state.tools.firstOrNull { it.id == state.selectedTool }?.title ?: state.dockName(pane)
        else -> state.dockName(pane)
    }
    val compactCut = side && pane == CraftDockItem.CLIP && selected?.track?.startsWith("V") == true
    val needsHeader = !compactCut && pane in setOf(CraftDockItem.CLIP, CraftDockItem.ALL)
    CraftToolPanel(
        state, title, close, modifier,
        scrollKey = Triple(pane, state.selectedTool, cutPage to cutSession),
        showHeader = needsHeader,
    ) {
        when (pane) {
            CraftDockItem.CLIP -> key(cutSession) {
                CraftVideoCutControls(state, selected, cutPage ?: CraftCutPage.TRIM, onCut, onAction, onPositionClip,
                    close = close.takeIf { compactCut })
            }
            CraftDockItem.EFFECTS -> CraftVideoLookControls(state, selected, onAction)
            CraftDockItem.AUDIO -> CraftVideoSoundControls(state, selected, onAction, onAssistant)
            CraftDockItem.TEXT -> {
                CraftContextTools(state, onAction)
                CraftVideoSvgOverlayControls(state, onAction)
            }
            CraftDockItem.ALL -> CraftVideoCommandControls(state, onAction)
            else -> Unit
        }
        if (pane in listOf(CraftDockItem.CLIP, CraftDockItem.AUDIO, CraftDockItem.TEXT) && state.selectedTool != null)
            CraftVideoCommandControls(state, onAction) { onAction(CraftAction.SelectTool("")) }
        else if (pane != CraftDockItem.ALL)
            CraftVideoCommandShortcuts(state, pane, onTool)
    }
}

@Composable
private fun CraftVideoCutControls(
    state: CraftWorkspaceState,
    clip: CraftClip?,
    requestedPage: CraftCutPage,
    onCut: (CraftCutPage) -> Unit,
    onAction: (CraftAction) -> Unit,
    onPositionClip: (String?) -> Unit,
    close: (() -> Unit)?,
) {
    if (clip == null) {
        Text(
            state.text("Select a clip to trim it.", "حدد مقطعًا لقصه.", "选择要修剪的剪辑。"),
            style = HearthType.body,
            color = HearthColors.textSecondary,
        )
        return
    }
    val page = requestedPage.forClip(clip)
    if (page != CraftCutPage.AUDIO) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    CraftCutPage.TRIM to state.text("Trim", "قص", "修剪"),
                    CraftCutPage.TRANSFORM to state.text("Transform", "التحويل", "变换"),
                    CraftCutPage.TIMING to state.text("Timing", "التوقيت", "时间"),
                    CraftCutPage.CLIP to state.text("Clip", "المقطع", "剪辑"),
                ).forEach { (target, label) ->
                    HearthChoiceChip(label, page == target || (page == CraftCutPage.MOVE && target == CraftCutPage.TIMING), { onCut(target) })
                }
                if (state.canDuplicateVideo(craftVideoDuplicatePlan(state.videoMoveContext, state.revision, state.clips, state.time))) {
                    HearthChoiceChip(state.text("Duplicate", "تكرار", "复制"), false, { onAction(CraftAction.StageVideoDuplicate) })
                }
            }
            if (close != null) HearthIconButton(
                HearthIconName.Close, state.text("Close clip controls", "إغلاق أدوات المقطع", "关闭剪辑控件"),
                close, Modifier.hearthTag("craft.tool_panel.close"),
            )
        }
    }
    if (page == CraftCutPage.TRIM) CraftVideoTrimControl(state, clip, state.videoTrimContext, onAction)
    else CraftClipPanel(state, page, onAction, onPositionClip)
}

@Composable
private fun CraftVideoLookControls(state: CraftWorkspaceState, clip: CraftClip?, onAction: (CraftAction) -> Unit) {
    CraftVideoLookStudio(state, clip, onAction)
}

internal enum class CraftSoundTool { GAIN, FADE, MUTE, SOLO }

internal fun stagedSoundTool(state: CraftWorkspaceState): CraftSoundTool? = when (state.stagedTools.singleOrNull()) {
    CRAFT_CLIP_GAIN_COMMAND -> CraftSoundTool.GAIN
    CRAFT_AUDIO_FADE_COMMAND -> CraftSoundTool.FADE
    CRAFT_AUDIO_TRACK_COMMAND -> when (state.parameters[CRAFT_AUDIO_TRACK_COMMAND]?.let(::parseCraftParameters)?.keys) {
        setOf("track", "solo") -> CraftSoundTool.SOLO
        setOf("track", "muted") -> CraftSoundTool.MUTE
        else -> null
    }
    else -> null
}

@Composable
internal fun CraftVideoGainControls(state: CraftWorkspaceState, clip: CraftClip, onAction: (CraftAction) -> Unit) =
    CraftClipGainControl(
        state, clip, clip.gainSnapshot,
        draftAudioAuditionAvailable = state.gainAuditionExperimentalAvailable,
        auditionReady = state.previewReady && !state.previewBusy,
        auditioning = state.gainAuditionActive && CRAFT_CLIP_GAIN_COMMAND in state.stagedTools,
        onAudition = {
            onAction(if (state.gainAuditionActive) CraftAction.StopGainAudition else CraftAction.StartGainAudition)
        },
        onAction = onAction,
    )

@Composable
private fun CraftVideoSoundControls(
    state: CraftWorkspaceState,
    clip: CraftClip?,
    onAction: (CraftAction) -> Unit,
    onAssistant: (() -> Unit)?,
) {
    CraftVideoMixer(state, onAction)
    if (clip?.track?.startsWith("A") == true) {
        var chosen by rememberSaveable(state.projectId, clip.id) { mutableStateOf(if (state.audioTrackMuteContext?.muted == true) CraftSoundTool.MUTE else CraftSoundTool.GAIN) }
        if (!craftVideoClipContains(clip.start, clip.duration, state.time) && state.draftCount == 0) {
            HearthButton(
                state.text("Go to clip start", "انتقل إلى بداية المقطع", "跳到剪辑开头"),
                { onAction(CraftAction.Seek(clip.start)) },
                enabled = !state.busy && !state.playing && !state.previewBusy && state.timelineSeekReady,
                compact = true,
            )
        }
        val staged = stagedSoundTool(state)
        val active = staged ?: chosen
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (tool in CraftSoundTool.entries) {
                val label = when (tool) {
                    CraftSoundTool.GAIN -> state.text("Gain", "الكسب", "增益")
                    CraftSoundTool.FADE -> state.text("Fade", "تلاشٍ", "淡入淡出")
                    CraftSoundTool.MUTE -> state.text("Mute", "كتم", "静音")
                    CraftSoundTool.SOLO -> state.text("Solo", "عزل", "独奏")
                }
                HearthChoiceChip(label, active == tool, { chosen = tool },
                    enabled = staged == null && !state.gainAuditionActive)
            }
        }
        when (active) {
            CraftSoundTool.FADE -> CraftAudioFadeInspector(state, clip, state.audioFadeContext, onAction, onAssistant)
            CraftSoundTool.MUTE -> CraftAudioTrackMuteInspector(state, clip, state.audioTrackMuteContext, onAction)
            CraftSoundTool.SOLO -> CraftAudioTrackSoloInspector(state, clip, state.audioTrackSoloContext, onAction)
            CraftSoundTool.GAIN -> CraftVideoGainControls(state, clip, onAction)
        }
    } else {
        Text(
            state.text("Select an audio clip for gain, fades, mute or solo.", "حدد مقطعًا صوتيًا لضبط الكسب أو التلاشي أو كتم المسار أو عزله.", "选择音频剪辑以调整增益、淡入淡出、静音或独奏。"),
            style = HearthType.body,
            color = HearthColors.textSecondary,
        )
    }
    val audioTools = remember(state.tools, state.panel, state.photo) { craftToolsForPanel(state) }
    CraftMoreToolsButton(
        state,
        audioTools,
        onAction,
        label = state.text("More audio tools", "أدوات صوت إضافية", "更多音频工具"),
    )
}

@Composable
private fun CraftVideoSvgOverlayControls(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
) {
    val svg = state.svgStudio
    val busy = state.busy || svg.running
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            state.text(
                "Vector Overlays (Unlimited-SVG)",
                "ملصقات المتجهات (Unlimited-SVG)",
                "矢量叠加层（Unlimited-SVG）",
            ),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        if (svg.running) {
            Text(
                svg.statusText
                    ?: state.text(
                        "Vectorizing current video frame… (${svg.elementCount} paths)",
                        "جارٍ تحويل إطار الفيديو إلى متجه… (${svg.elementCount} مسار)",
                        "正在矢量化当前视频帧…（${svg.elementCount} 路径）",
                    ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            HearthButton(
                state.text("Cancel", "إلغاء", "取消"),
                { onAction(CraftAction.CancelVectorize) },
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HearthButton(
                    state.text(
                        "Vectorize Frame → V2",
                        "تحويل الإطار ← V2",
                        "矢量化当前帧 → V2",
                    ),
                    {
                        if (svg.configured) {
                            onAction(
                                CraftAction.VectorizeVideoFrameOverlay(
                                    mode = CraftVectorizeMode.LOGO,
                                    stripBackground = true,
                                )
                            )
                        } else {
                            onAction(CraftAction.OpenSvgServerSettings)
                        }
                    },
                    variant = HearthButtonVariant.Secondary,
                    icon = HearthIconName.Vectorize,
                    enabled = !busy,
                    compact = true,
                )
                HearthButton(
                    state.text(
                        "Poster Frame → V2",
                        "بوستر الإطار ← V2",
                        "海报帧 → V2",
                    ),
                    {
                        if (svg.configured) {
                            onAction(
                                CraftAction.VectorizeVideoFrameOverlay(
                                    mode = CraftVectorizeMode.POSTER,
                                    stripBackground = false,
                                )
                            )
                        } else {
                            onAction(CraftAction.OpenSvgServerSettings)
                        }
                    },
                    variant = HearthButtonVariant.Quiet,
                    enabled = !busy,
                    compact = true,
                )
            }
            if (svg.savedOverlays.isNotEmpty()) {
                Text(
                    state.text(
                        "Saved from Photo Studio · tap to place on V2",
                        "محفوظة من محرر الصور · اضغط لوضعها على V2",
                        "来自照片工作室 · 点击放置到 V2",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    svg.savedOverlays.forEach { overlay ->
                        HearthChoiceChip(
                            "${overlay.name} (${overlay.elementCount})",
                            false,
                            { onAction(CraftAction.PlaceVideoSvgOverlay(overlay.id)) },
                            enabled = !busy,
                        )
                    }
                }
            } else {
                Text(
                    state.text(
                        "Save any vectorized logo, calligraphy, or sticker from Photo Studio with “To Video” to overlay it crisply here.",
                        "احفظ أي شعار أو خط عربي أو ملصق من محرر الصور عبر «للفيديو» لوضعه هنا بدقة فائقة.",
                        "在照片工作室点击“用于视频”保存矢量徽标、书法或贴纸，即可在此处清晰叠加。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
        }
    }
}
