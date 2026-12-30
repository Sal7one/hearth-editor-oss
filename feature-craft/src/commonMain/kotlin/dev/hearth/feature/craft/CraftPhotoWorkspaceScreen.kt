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
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthScaffold
import dev.hearth.core.ui.hearthGentleSpring
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthTag
import kotlinx.serialization.json.JsonObject

private const val PHOTO_CANVAS_SHARE = .54f
private const val PHOTO_CANVAS_EXPANDED = .74f
private val photoDividerWidth = 16.dp

// A square inner display works well in either rotation. A tall phone or narrow split
// window keeps the bottom tray even when the header and keyboard make the canvas short.
internal fun photoUsesSideInspector(width: Dp, height: Dp): Boolean =
    width >= 600.dp && (width >= 840.dp || width >= height * .85f)

internal fun photoDefaultCanvasShare(width: Dp, fontScale: Float, portraitPhoto: Boolean): Float {
    val available = (width - photoDividerWidth).coerceAtLeast(1.dp)
    // A fitted portrait already leaves space beside the image. Use that space for
    // longer labels and tracks before falling back to stacked rows.
    val preferred = (190 + 144 * fontScale).dp
    val maxPane = if (portraitPhoto) .54f else .49f
    return (1f - preferred / available).coerceIn(1f - maxPane, PHOTO_CANVAS_SHARE)
}

internal fun photoInspectorWidth(width: Dp, canvasShare: Float): Dp {
    val available = (width - photoDividerWidth).coerceAtLeast(0.dp)
    val minimum = minOf(256.dp, available * .45f)
    return (available * (1f - canvasShare)).coerceIn(minimum, available * .65f)
}

@Composable
internal fun CraftPhotoWorkspaceScreen(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    onAssistant: (() -> Unit)?,
    handleBack: CraftBackHandler,
    photoPanelRanking: CraftPhotoPanelRanking?,
    onRankPhotoPanels: ((CraftPhotoPanelOfferBasis) -> Unit)?,
    onPhotoPanelContextChanged: ((CraftPhotoPanelOfferBasis?) -> Unit)?,
    photoPanelSuggestionsEnabled: Boolean,
    windowWidth: Dp,
    windowHeight: Dp,
) {
    var open by rememberSaveable(state.projectId) { mutableStateOf<CraftDockItem?>(null) }
    var toolPicker by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var draftReview by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var exportConfirmation by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var pickingRetouchSource by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var pickingColorTool by rememberSaveable(state.projectId) { mutableStateOf<String?>(null) }
    var pickingColorField by rememberSaveable(state.projectId) { mutableStateOf("color") }
    var draggingLayer by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var transformBoxActive by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var guideModeName by rememberSaveable(state.projectId) { mutableStateOf(PhotoCanvasGuideMode.OFF.name) }
    val guideMode = remember(guideModeName) {
        PhotoCanvasGuideMode.entries.firstOrNull { it.name == guideModeName } ?: PhotoCanvasGuideMode.OFF
    }
    var documentInfoOpen by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var historyOpen by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var activeSymmetry by rememberSaveable(state.projectId) { mutableStateOf("off") }
    var symmetryRevision by rememberSaveable(state.projectId) { mutableStateOf(state.revision) }
    LaunchedEffect(state.draftCount, state.revision) {
        if (state.draftCount == 0 && activeSymmetry != "off" && state.revision == symmetryRevision) {
            activeSymmetry = "off"
        }
    }
    LaunchedEffect(state.svgStudio.openPanelToken) {
        if (state.svgStudio.openPanelToken > 0) {
            open = CraftDockItem.VECTORIZE
            onAction(CraftAction.Panel(CraftPanel.TOOLS))
            onAction(CraftAction.SelectTool(""))
        }
    }
    LaunchedEffect(state.restoredDockToken) {
        if (state.restoredDockToken > 0) {
            val target = state.restoredDockName?.let { name ->
                CraftDockItem.entries.firstOrNull { it.name == name }
            }
            if (target != null) {
                open = target
            }
        }
    }
    LaunchedEffect(state.projectId, open) {
        onAction(CraftAction.DockChanged(open?.name))
    }
    var manualShare by rememberSaveable(state.projectId) { mutableFloatStateOf(0f) }
    var recentPanels by remember(state.projectId) { mutableStateOf(emptyList<CraftPhotoPanelId>()) }
    var pointerDown by remember { mutableStateOf(false) }
    val saveableState = rememberSaveableStateHolder()
    val latestWorkspace by rememberUpdatedState(state)
    val latestContextCallback by rememberUpdatedState(onPhotoPanelContextChanged)
    val exporting = state.panel == CraftPanel.EXPORT
    val tools = remember(state.tools, state.panel) { craftToolsForPanel(state) }
    val selected = state.selectedTool?.takeIf { id -> tools.any { it.id == id } }

    fun openTool(item: CraftDockItem?, command: String = "", manual: Boolean = true) {
        if (manual) {
            CraftPhotoPanelId.entries.firstOrNull { it.dockItem == item }?.let { panel ->
                recentPanels = listOf(panel) + recentPanels.filter { it != panel }
            }
        }
        if (item != CraftDockItem.HEAL) pickingRetouchSource = false
        if (item != CraftDockItem.LAYERS) {
            draggingLayer = false
            transformBoxActive = false
        }
        pickingColorTool = null
        open = item
        onAction(CraftAction.Panel(item?.panel ?: CraftPanel.ADJUST))
        onAction(CraftAction.SelectTool(command))
    }

    fun openInspector(item: CraftDockItem, manual: Boolean = true) {
        val initialCommand = when (item) {
            CraftDockItem.CROP -> PHOTO_CROP_COMMAND
            CraftDockItem.DRAW -> "paint.stroke"
            CraftDockItem.HEAL ->
                listOf("paint.remove", "paint.spotHealing", "paint.cloneStamp", "paint.healingBrush")
                    .firstOrNull { id -> state.tools.any { it.id == id && it.enabled && it.previewable } }
                    .orEmpty()
            CraftDockItem.TEXT -> "type.create"
            CraftDockItem.SHAPES -> "shape.create"
            CraftDockItem.SELECT -> "select.magicWand"
            CraftDockItem.LIQUIFY -> "filter.liquify"
            else -> ""
        }
        openTool(item, initialCommand, manual)
    }

    fun offerBasis() = if (photoPanelSuggestionsEnabled && open == null && !toolPicker &&
        !draftReview && !exportConfirmation
    ) craftPhotoPanelOfferBasis(latestWorkspace) else null

    val basis = remember(
        photoPanelSuggestionsEnabled, open, toolPicker, draftReview, exportConfirmation,
        state.projectId, state.revision, state.panel, state.selectedTool, state.busy,
        state.previewBusy, state.exportActive, state.draftCount, state.stagedTools,
        state.image, state.photoInspectionDigest, state.layers, state.tools,
    ) {
        offerBasis()
    }
    val ranking = photoPanelRanking?.takeIf { basis == it.basis }
    val localOrder = remember(basis, recentPanels, state.tools, state.layers, state.width, state.height) {
        if (basis == null) emptyList() else craftPhotoPanelCandidates(state, recentPanels)
    }
    val proposedPanels = remember(ranking, localOrder) {
        ((ranking?.panels.orEmpty().filter { it in localOrder }) + localOrder).distinct().take(3)
    }
    var shownPanels by remember(basis) { mutableStateOf(proposedPanels) }
    LaunchedEffect(proposedPanels, pointerDown) {
        if (!pointerDown) shownPanels = proposedPanels
    }
    LaunchedEffect(basis) { latestContextCallback?.invoke(basis) }
    DisposableEffect(Unit) { onDispose { latestContextCallback?.invoke(null) } }

    fun closeInspector() {
        if ((open == CraftDockItem.FILTERS || open == CraftDockItem.EDIT || open == CraftDockItem.LAYERS) &&
            !latestWorkspace.selectedTool.isNullOrBlank()
        ) {
            onAction(CraftAction.SelectTool(""))
        } else {
            openTool(null)
        }
    }

    fun back() {
        if (latestWorkspace.busy) return
        when {
            latestWorkspace.panel == CraftPanel.EXPORT -> onAction(CraftAction.Panel(open?.panel ?: CraftPanel.ADJUST))
            open != null -> closeInspector()
            else -> onAction(CraftAction.Back)
        }
    }

    handleBack { back() }
    if (exporting) {
        // A newly requested export must not restore values saved by the manual export panel.
        if (state.photoExportFormatId != null) {
            CraftExportScreen(state, onAction, ::back, modifier)
        } else saveableState.SaveableStateProvider("photo-export") {
            CraftExportScreen(state, onAction, ::back, modifier)
        }
        return
    }

    val previewState =
        if (open in setOf(
                CraftDockItem.CROP,
                CraftDockItem.DRAW,
                CraftDockItem.HEAL,
                CraftDockItem.TEXT,
                CraftDockItem.SHAPES,
                CraftDockItem.SELECT,
                CraftDockItem.LIQUIFY,
                CraftDockItem.ALL,
            ) && "hearth.place" !in state.stagedTools
        ) state.copy(selectedTool = selected)
        else state.copy(selectedTool = null)
    val cropEditor = open == CraftDockItem.CROP && selected == PHOTO_CROP_COMMAND
    val canvasPickingSource = open == CraftDockItem.HEAL && pickingRetouchSource
    val canvasPickingColor = pickingColorTool != null &&
        open in setOf(CraftDockItem.DRAW, CraftDockItem.HEAL, CraftDockItem.TEXT, CraftDockItem.SHAPES)
    val canvasDraggingLayer = open == CraftDockItem.LAYERS && draggingLayer && !transformBoxActive
    val canvasTransformBox = open == CraftDockItem.LAYERS && transformBoxActive
    val canvasSymmetry = if (open == CraftDockItem.DRAW) activeSymmetry else "off"
    fun togglePickColor(toolId: String, field: String) {
        if (pickingColorTool == toolId && pickingColorField == field) {
            pickingColorTool = null
        } else {
            pickingColorTool = toolId
            pickingColorField = field
        }
    }
    fun handleColorSampled(x: Int, y: Int) {
        val targetTool = pickingColorTool ?: return
        val field = pickingColorField
        pickingColorTool = null
        onAction(CraftAction.SampleColor(x, y, targetTool, field))
    }

    val sideBySide = open != null && photoUsesSideInspector(windowWidth, windowHeight)
    val fontScale = LocalDensity.current.fontScale
    val defaultShare = photoDefaultCanvasShare(windowWidth, fontScale, state.height > state.width)
    val inspectorWidth = photoInspectorWidth(windowWidth, manualShare.takeIf { it > 0f } ?: defaultShare)
    val compactActions = sideBySide && inspectorWidth < (150 + 132 * fontScale).dp
    val showDraftBar = state.draftCount > 0 || state.busy || state.previewBusy
    @Composable
    fun DraftActions() {
        AnimatedVisibility(
            visible = showDraftBar,
            enter = expandVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
            exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) +
                fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
        ) {
            CraftDraftBar(state, onAction, onReview = { draftReview = true }, compactActions = compactActions)
        }
    }

    HearthScaffold(
        modifier.hearthTag("screen.craft.photo").pointerInput(Unit) {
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
            CraftWorkspaceHeader(
                state,
                onAction,
                onAssistant,
                ::back,
                onExport = {
                    if (state.draftCount > 0) exportConfirmation = true
                    else onAction(CraftAction.Panel(CraftPanel.EXPORT))
                },
                onTitleClick = { historyOpen = true },
            )
        },
        bottomBar = {
            if (!sideBySide) DraftActions()
            AnimatedVisibility(
                visible = !showDraftBar && basis != null && shownPanels.isNotEmpty() && onRankPhotoPanels != null,
                enter = expandVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                    fadeIn(hearthMotionSpec(HearthMotion.standardMillis)),
                exit = shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)) +
                    fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
            ) {
                if (basis != null && onRankPhotoPanels != null) {
                    CraftPhotoSuggestionsStrip(
                        state,
                        shownPanels,
                        rankingPending = ranking?.pending == true,
                        onChoose = { panel ->
                            if (offerBasis() == basis && panel in basis.candidates) {
                                openInspector(panel.dockItem, manual = false)
                            }
                        },
                        onRank = onRankPhotoPanels.takeIf { basis.candidates.size > 1 }?.let { rank ->
                            { if (offerBasis() == basis) rank(basis) }
                        },
                    )
                }
            }
            val dockSelected =
                when (open) {
                    CraftDockItem.LIGHT, CraftDockItem.COLOR -> CraftDockItem.EDIT
                    else -> open
                }
            CraftToolDock(
                state,
                craftPhotoDock,
                dockSelected,
                onOpen = { item ->
                    when {
                        item == CraftDockItem.ALL -> toolPicker = true
                        item == dockSelected -> openTool(null)
                        else -> openInspector(item)
                    }
                },
            )
        },
    ) {
        CraftWorkspaceStatus(state, onAction)
        val pane = open
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (sideBySide && pane != null) {
                val available = maxWidth - photoDividerWidth
                val width = with(LocalDensity.current) { available.toPx().coerceAtLeast(1f) }
                val share = 1f - inspectorWidth / available
                val adjustLayout = photoSideAdjustLayout(inspectorWidth, maxHeight, fontScale)
                val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
                Row(Modifier.fillMaxSize()) {
                    CraftPreviewPane(
                        previewState, onAction, Modifier.weight(1f).fillMaxHeight(), cropEditor,
                        pickingSource = canvasPickingSource,
                        onSourcePicked = { pickingRetouchSource = false },
                        symmetryMode = canvasSymmetry,
                        pickingColor = canvasPickingColor,
                        onColorSampled = ::handleColorSampled,
                        draggingLayer = canvasDraggingLayer,
                        freeTransformActive = canvasTransformBox,
                        guideMode = guideMode,
                        onCycleGuideMode = { guideModeName = guideMode.next().name },
                        onOpenDocumentInfo = { documentInfoOpen = true },
                    )
                    CraftPreviewDivider(
                        state, share > defaultShare + .001f, Orientation.Horizontal,
                        onDrag = { delta -> manualShare = (share + direction * delta / width).coerceIn(.35f, PHOTO_CANVAS_EXPANDED) },
                        onToggle = { manualShare = if (share > defaultShare + .001f) 0f else PHOTO_CANVAS_EXPANDED },
                        Modifier.width(photoDividerWidth).fillMaxHeight(),
                    )
                    Column(Modifier.width(inspectorWidth).fillMaxHeight()) {
                        saveableState.SaveableStateProvider(pane.name) {
                            CraftPhotoInspector(
                                state, pane, selected,
                                pickingRetouchSource = pickingRetouchSource,
                                onPickingSourceChange = { pickingRetouchSource = it },
                                pickingColor = canvasPickingColor,
                                onPickColor = ::togglePickColor,
                                draggingLayer = draggingLayer,
                                onDraggingLayerChange = { draggingLayer = it },
                                onTransformBoxActiveChange = { transformBoxActive = it },
                                activeSymmetry = activeSymmetry,
                                onSymmetryChange = {
                                    activeSymmetry = it
                                    symmetryRevision = state.revision
                                },
                                close = ::closeInspector,
                                onOpenTool = ::openInspector,
                                onOpenCanvasSize = { openTool(CraftDockItem.CROP, "image.canvasSize") },
                                onAction = onAction,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                adjustLayout = adjustLayout,
                            )
                        }
                        DraftActions()
                    }
                }
            } else {
                // Content-hugging bottom tray so the photo always fills all remaining height with zero dead void.
                val maxTrayHeight = (maxHeight * 0.48f).coerceAtLeast(180.dp)
                Column(Modifier.fillMaxSize()) {
                    CraftPreviewPane(
                        previewState, onAction,
                        Modifier.weight(1f).fillMaxWidth(), cropEditor,
                        pickingSource = canvasPickingSource,
                        onSourcePicked = { pickingRetouchSource = false },
                        symmetryMode = canvasSymmetry,
                        pickingColor = canvasPickingColor,
                        onColorSampled = ::handleColorSampled,
                        draggingLayer = canvasDraggingLayer,
                        freeTransformActive = canvasTransformBox,
                        guideMode = guideMode,
                        onCycleGuideMode = { guideModeName = guideMode.next().name },
                        onOpenDocumentInfo = { documentInfoOpen = true },
                    )
                    val paneFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
                    val paneSlideIn = hearthMotionSpec<androidx.compose.ui.unit.IntOffset>(HearthMotion.standardMillis)
                    val paneFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
                    AnimatedVisibility(
                        visible = pane != null,
                        enter = expandVertically(hearthGentleSpring()) +
                            slideInVertically(hearthGentleSpring()) { it / 4 } +
                            fadeIn(paneFadeIn),
                        exit = shrinkVertically(hearthMotionSpec(HearthMotion.standardMillis)) +
                            slideOutVertically(hearthMotionSpec(HearthMotion.standardMillis)) { it / 4 } +
                            fadeOut(paneFadeOut),
                    ) {
                        AnimatedContent(
                            targetState = pane,
                            transitionSpec = {
                                (fadeIn(paneFadeIn) + slideInVertically(paneSlideIn) { it / 12 }) togetherWith
                                    fadeOut(paneFadeOut)
                            },
                            label = "photo inspector pane",
                        ) { targetPane ->
                            if (targetPane != null) {
                                saveableState.SaveableStateProvider(targetPane.name) {
                                    CraftPhotoInspector(
                                        state, targetPane, selected,
                                        pickingRetouchSource = pickingRetouchSource,
                                        onPickingSourceChange = { pickingRetouchSource = it },
                                        pickingColor = canvasPickingColor,
                                        onPickColor = ::togglePickColor,
                                        draggingLayer = draggingLayer,
                                        onDraggingLayerChange = { draggingLayer = it },
                                        onTransformBoxActiveChange = { transformBoxActive = it },
                                        activeSymmetry = activeSymmetry,
                                        onSymmetryChange = {
                                            activeSymmetry = it
                                            symmetryRevision = state.revision
                                        },
                                        close = ::closeInspector,
                                        onOpenTool = ::openInspector,
                                        onOpenCanvasSize = { openTool(CraftDockItem.CROP, "image.canvasSize") },
                                        onAction = onAction,
                                        modifier = Modifier.fillMaxWidth().heightIn(max = maxTrayHeight),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (toolPicker) {
        CraftToolPicker(state, state.tools, { toolPicker = false }) { id ->
            toolPicker = false
            val tool = state.tools.firstOrNull { it.id == id } ?: return@CraftToolPicker
            openTool(photoPickerPane(tool), id)
        }
    }
    if (draftReview && state.draftCount > 0) {
        CraftPhotoDraftReview(state, onAction, onClose = { draftReview = false })
    }
    LaunchedEffect(state.draftCount) {
        if (state.draftCount == 0) draftReview = false
    }
    if (exportConfirmation) {
        CraftDraftExportConfirmation(state, onAction, onClose = { exportConfirmation = false })
    }
    if (documentInfoOpen) {
        PhotoDocumentInfoSheet(
            state = state,
            onAction = onAction,
            onOpenCanvasSize = { openTool(CraftDockItem.CROP, "image.canvasSize") },
            onOpenResize = { openTool(CraftDockItem.CROP, "image.imageSize") },
            onClose = { documentInfoOpen = false },
            guideMode = guideMode,
            onGuideModeChange = { guideModeName = it.name },
            onOpenHistory = { historyOpen = true },
        )
    }
    if (historyOpen) {
        PhotoHistorySheet(
            state = state,
            onAction = onAction,
            onClose = { historyOpen = false },
        )
    }
}

@Composable
private fun CraftPhotoInspector(
    state: CraftWorkspaceState,
    pane: CraftDockItem,
    selected: String?,
    pickingRetouchSource: Boolean,
    onPickingSourceChange: (Boolean) -> Unit,
    pickingColor: Boolean,
    onPickColor: (String, String) -> Unit,
    draggingLayer: Boolean,
    onDraggingLayerChange: (Boolean) -> Unit,
    onTransformBoxActiveChange: (Boolean) -> Unit,
    activeSymmetry: String,
    onSymmetryChange: (String) -> Unit,
    close: () -> Unit,
    onOpenTool: (CraftDockItem) -> Unit,
    onOpenCanvasSize: () -> Unit,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier,
    adjustLayout: PhotoAdjustLayout = PhotoAdjustLayout.DIALS,
) {
    val tool = state.tools.firstOrNull { it.id == selected }
    if (adjustLayout != PhotoAdjustLayout.DIALS &&
        (pane == CraftDockItem.EDIT || pane == CraftDockItem.LIGHT || pane == CraftDockItem.COLOR)
    ) {
        PhotoAdjustPanel(state, pane == CraftDockItem.COLOR, onAction, modifier, adjustLayout)
        return
    }
    val filterSelected = pane == CraftDockItem.FILTERS && tool != null
    val label = when (pane) {
        CraftDockItem.FILTERS, CraftDockItem.ALL -> tool?.title?.removeSuffix("…") ?: state.dockName(pane)
        else -> state.dockName(pane)
    }
    val needsHeader =
        pane !in setOf(
            CraftDockItem.EDIT,
            CraftDockItem.PRESETS,
            CraftDockItem.LIGHT,
            CraftDockItem.COLOR,
            CraftDockItem.DRAW,
            CraftDockItem.HEAL,
            CraftDockItem.TEXT,
            CraftDockItem.SHAPES,
            CraftDockItem.VECTORIZE,
            CraftDockItem.CROP,
            CraftDockItem.SELECT,
            CraftDockItem.LIQUIFY,
            CraftDockItem.FILTERS,
            CraftDockItem.LAYERS,
        ) || filterSelected
    CraftToolPanel(
        state, label, close, modifier, scrollKey = selected,
        backLabel = if (filterSelected) state.text("Filters", "المرشحات", "滤镜") else null,
        showHeader = needsHeader,
    ) {
        when (pane) {
            CraftDockItem.CROP -> CraftPhotoCropTools(state, selected, onAction)
            CraftDockItem.EDIT, CraftDockItem.LIGHT, CraftDockItem.COLOR ->
                PhotoAdjustPanel(state, pane == CraftDockItem.COLOR, onAction)
            CraftDockItem.PRESETS -> PhotoRecipesPanel(
                state = state,
                savedRecipes = state.savedPhotoRecipes,
                onApplyRecipe = { title, recipe -> onAction(CraftAction.ApplyPhotoPreset(title, recipe)) },
                onSaveCurrentAsRecipe = { name -> onAction(CraftAction.SaveCurrentPhotoRecipe(name)) },
                onDeleteSavedRecipe = { id -> onAction(CraftAction.DeleteSavedPhotoRecipe(id)) },
            )
            CraftDockItem.DRAW -> PhotoDrawStudioPanel(state, activeSymmetry, onSymmetryChange, onAction, pickingColor, onPickColor)
            CraftDockItem.HEAL -> PhotoRetouchPanel(state, pickingRetouchSource, onPickingSourceChange, onAction, pickingColor, onPickColor)
            CraftDockItem.TEXT -> PhotoTypographyStudioPanel(state, onAction, pickingColor, onPickColor)
            CraftDockItem.SHAPES -> PhotoShapesPanel(state, onAction, pickingColor, onPickColor)
            CraftDockItem.VECTORIZE -> PhotoVectorizePanel(state, onAction)
            CraftDockItem.SELECT -> PhotoSelectionPanel(state, onAction)
            CraftDockItem.LIQUIFY -> PhotoLiquifyPanel(state, onAction)
            CraftDockItem.FILTERS -> CraftFilterGallery(state, selected, onAction)
            CraftDockItem.LAYERS -> CraftLayersPanel(
                state,
                onAction,
                draggingLayer,
                onDraggingLayerChange,
                onOpenTool = onOpenTool,
                onOpenCanvasSize = onOpenCanvasSize,
                onTransformBoxActiveChange = onTransformBoxActiveChange,
            )
            CraftDockItem.ALL -> if (selected != null) CraftCommandForm(state, onAction, showTitle = false)
            else -> {
                CraftContextTools(state, onAction)
                if (selected != null) CraftCommandForm(state, onAction)
            }
        }
    }
}


// A studio owns its selected command. Route only commands it can display or it will
// silently replace the selection with its default when it opens.
internal fun photoPickerPane(tool: CraftTool): CraftDockItem {
    val id = tool.id
    return when {
        id in setOf(PHOTO_CROP_COMMAND, "image.imageSize", "image.canvasSize", "image.perspectiveCrop", "edit.transform.warp") -> CraftDockItem.CROP
        id == "filter.liquify" -> CraftDockItem.LIQUIFY
        id in setOf("shape.create", "shape.edit", "path.set") -> CraftDockItem.SHAPES
        id.startsWith("filter.") || tool.category == "Filter" -> CraftDockItem.FILTERS
        id in photoRetouchToolIds -> CraftDockItem.HEAL
        photoDrawStudioSupports(id) -> CraftDockItem.DRAW
        photoSelectionPanelSupports(id) -> CraftDockItem.SELECT
        id == "type.create" -> CraftDockItem.TEXT
        else -> CraftDockItem.ALL
    }
}
