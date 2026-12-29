package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
fun PhotoEditorScreen(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (Modifier) -> Unit,
) {
    var selected by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.draftGeneration,
        ) {
            mutableStateOf("Adjust")
        }
    var resizeDraft by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            state.width,
            state.height,
            stateSaver =
                ResizeDraft.saver(
                    state.project.id,
                    state.documentRevision,
                    state.width,
                    state.height,
                ),
        ) {
            mutableStateOf(ResizeDraft(state.width, state.height))
        }
    var resizeWidthValid by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            state.width,
            state.height,
        ) {
            mutableStateOf(true)
        }
    var resizeHeightValid by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            state.width,
            state.height,
        ) {
            mutableStateOf(true)
        }
    var resizeReset by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            state.width,
            state.height,
        ) {
            mutableIntStateOf(0)
        }
    val resizeDirty = resizeDraftDirty(resizeDraft, resizeWidthValid, resizeHeightValid)
    var toneDraft by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            stateSaver = PhotoAdjustmentDraft.saver(state.project.id, state.documentRevision),
        ) {
            mutableStateOf(PhotoAdjustmentDraft(state.project.id, state.documentRevision))
        }
    var toolsOpen by
        androidx.compose.runtime.saveable.rememberSaveable(
            state.project.id,
            state.draftGeneration,
        ) {
            mutableStateOf(false)
        }
    val toolsFocusRequester = remember { FocusRequester() }
    var applying by remember(state.project.id, state.documentRevision) { mutableStateOf(false) }
    val controlsState = state.copy(busy = state.busy || applying)
    val canvasState =
        state.previewImage?.let {
            state.copy(width = it.width, height = it.height)
        } ?: state
    val draftAction: (PhotoAction) -> Unit = { action ->
        if (action is PhotoAction.ApplyBaseDraft) {
            if (!applying && !state.busy) {
                applying = true
                onAction(
                    action.copy(
                        onComplete = { saved ->
                            applying = false
                            action.onComplete(saved)
                        }
                    )
                )
            }
        } else onAction(action)
    }
    val toolsEnabled = !controlsState.busy && !resizeDirty
    LaunchedEffect(resizeDirty, toneDraft.dirty, state.project.id, state.documentRevision) {
        onAction(PhotoAction.DraftChanged(resizeDirty || toneDraft.dirty))
    }
    LaunchedEffect(
        toneDraft,
        resizeDraft,
        resizeWidthValid,
        resizeHeightValid,
        selected,
        state.busy,
        state.documentRevision,
        state.draftGeneration,
    ) {
        if (!state.busy) {
            val document =
                runCatching {
                        if (selected == "Resize") {
                            if (
                                resizeDirty &&
                                    resizeWidthValid &&
                                    resizeHeightValid &&
                                    resizeDraft.valid
                            )
                                DocumentCommand.AddPhotoEdit(resizeDraft.edit())
                                    .applyTo(state.project)
                            else null
                        } else toneDraft.preview(state.project, state.documentRevision)
                    }
                    .getOrNull()
            onAction(PhotoAction.PreviewDocument(document))
        }
    }
    val latestAction by rememberUpdatedState(onAction)
    DisposableEffect(state.project.id) {
        onDispose { latestAction(PhotoAction.PreviewDocument(null)) }
    }
    @Composable
    fun Inspector(compactRail: Boolean = false) {
        PhotoToolsTrigger(controlsState, toolsEnabled, toolsFocusRequester) { toolsOpen = true }
        if (selected == "Resize")
            key(resizeReset) {
                PhotoResizePanel(
                    controlsState,
                    draftAction,
                    resizeDraft,
                    { resizeDraft = it },
                    resizeWidthValid,
                    { resizeWidthValid = it },
                    resizeHeightValid,
                    { resizeHeightValid = it },
                    {
                        resizeDraft = ResizeDraft(state.width, state.height)
                        resizeWidthValid = true
                        resizeHeightValid = true
                        resizeReset++
                        onAction(PhotoAction.PreviewDocument(null))
                        onAction(PhotoAction.DraftChanged(false))
                    },
                )
            }
        else PhotoAdjustmentPanel(controlsState, draftAction, toneDraft) { toneDraft = it }
        PhotoToolRail(
            controlsState,
            selected,
            compactRail,
            resizeDraftDirty = resizeDirty,
            adjustmentDraftDirty = toneDraft.dirty,
        ) { tool ->
            when (tool) {
                "Crop" -> onAction(PhotoAction.Page(PhotoPage.CROP))
                "Layers" -> onAction(PhotoAction.Page(PhotoPage.LAYERS))
                "Compare" -> onAction(PhotoAction.Page(PhotoPage.COMPARE))
                else -> selected = tool
            }
        }
    }
    var previewHeight by
        androidx.compose.runtime.saveable.rememberSaveable(state.project.id) {
            mutableFloatStateOf(280f)
        }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().imePadding()
    ) {
        val landscape =
            maxWidth > maxHeight &&
                maxWidth >= 650.dp &&
                androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.5f
        Column(Modifier.fillMaxSize()) {
            PhotoEditorHeader(controlsState, onAction, draftDirty = resizeDirty || toneDraft.dirty)
            BoxWithConstraints(Modifier.weight(1f)) {
                val range = hearthPreviewHeightRange(maxHeight)
                @Composable
                fun Preview() {
                    PhotoCanvas(
                        canvasState,
                        Modifier.fillMaxWidth()
                            .height(previewHeight.coerceIn(range).dp)
                            .padding(horizontal = 16.dp)
                            .hearthTag("photo.preview"),
                        { onAction(PhotoAction.Page(PhotoPage.LAYERS)) },
                        image,
                    )
                    HearthPreviewResizeHandle(
                        previewHeight,
                        range,
                        { previewHeight = it },
                        state.text(
                            "Preview · drag to resize",
                            "المعاينة · اسحب لتغيير الحجم",
                            "预览 · 拖动调整大小",
                        ),
                        state.text("Smaller preview", "تصغير المعاينة", "缩小预览"),
                        state.text("Larger preview", "تكبير المعاينة", "放大预览"),
                        Modifier.hearthTag("photo.preview.resize"),
                    )
                }
                if (landscape)
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f)) { Preview() }
                        Column(
                            Modifier.width(300.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Inspector(compactRail = true)
                        }
                    }
                else
                    Column(Modifier.fillMaxSize()) {
                        Preview()
                        Column(
                            Modifier.weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .hearthTag("photo.inspector")
                        ) {
                            Inspector()
                        }
                    }
            }
        }
    }
    if (toolsOpen)
        PhotoToolsSheet(
            state,
            toolsEnabled,
            onSelect = { entry ->
                val destination =
                    photoToolSelection(
                        entry.id,
                        state.busy,
                        resizeDirty,
                        state.videoInsertAvailable,
                    )
                if (destination != null) {
                    toolsOpen = false
                    when (destination) {
                        is PhotoToolDestination.Page -> onAction(PhotoAction.Page(destination.page))
                        is PhotoToolDestination.Adjustment -> {
                            toneDraft = toneDraft.select(destination.kind)
                            selected = "Adjust"
                        }
                        PhotoToolDestination.ColorFilter -> {
                            toneDraft =
                                toneDraft.withColor(true, state.project.blackAndWhiteEnabled())
                            selected = "Adjust"
                        }
                        PhotoToolDestination.Resize -> {
                            toneDraft = toneDraft.reset()
                            selected = "Resize"
                        }
                    }
                }
            },
            onDismiss = { toolsOpen = false },
            focusReturnRequester = toolsFocusRequester,
        )
}
