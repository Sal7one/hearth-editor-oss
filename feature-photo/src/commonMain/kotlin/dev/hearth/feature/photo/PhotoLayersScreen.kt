package dev.hearth.feature.photo

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.AddGeneratedPhotoLayer
import dev.hearth.editor.core.AddPhotoLayer
import dev.hearth.editor.core.DuplicatePhotoLayer
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.photoLayers

/**
 * The Layers screen's view state and one temporary adjustment. Only the explicit Apply action sends
 * a previewed command to the host; changing a control never writes a project.
 */
internal class LayerSession(
    val selected: PhotoLayer?,
    val tool: LayerTool,
    val maskEditing: Boolean,
    val brush: BrushSettings,
    val select: (String) -> Unit,
    val setTool: (LayerTool) -> Unit,
    val setMaskEditing: (Boolean) -> Unit,
    val setBrush: (BrushSettings) -> Unit,
    val baseLayer: PhotoLayer?,
    val draftDirty: Boolean,
    val draftKind: LayerDraftKind?,
    val generation: Int,
    val discardPreview: () -> Unit,
    val reportInvalid: (Boolean) -> Unit,
)

private val BrushSaver =
    listSaver<BrushSettings, Int>(
        save = { listOf(it.radiusPx, it.hardnessPercent, it.opacityPercent, it.argb) },
        restore = { BrushSettings(it[0], it[1], it[2], it[3]) },
    )

private val LayerDraftSaver =
    listSaver<PhotoLayerDraft, String>(
        save = { it.save() },
        restore = {
            runCatching { PhotoLayerDraft.restore(it) }.getOrNull()
        },
    )

@Composable
fun PhotoLayersScreen(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (Modifier) -> Unit,
) {
    var selectedId by rememberSaveable(state.project.id) { mutableStateOf<String?>(null) }
    var draft by
        rememberSaveable(state.project.id, state.draftGeneration, stateSaver = LayerDraftSaver) {
            mutableStateOf(PhotoLayerDraft.begin(state.project, state.documentRevision))
        }
    var invalid by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var generation by rememberSaveable(state.project.id) { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val latestState by rememberUpdatedState(state)
    val latestAction by rememberUpdatedState(onAction)
    val stale = !draft.isCurrent(state.project, state.documentRevision)
    val dirty = draft.dirty || invalid
    fun discard(showNotice: Boolean = false) {
        draft = PhotoLayerDraft.begin(latestState.project, latestState.documentRevision)
        invalid = false
        generation++
        notice =
            if (showNotice)
                state.text(
                    "Previous preview discarded",
                    "أُلغيت المعاينة السابقة",
                    "已放弃上一个预览",
                )
            else null
        latestAction(PhotoAction.PreviewDocument(null))
    }
    LaunchedEffect(state.documentRevision, state.project) {
        if (!dirty) draft = PhotoLayerDraft.begin(state.project, state.documentRevision)
    }
    LaunchedEffect(draft, invalid, stale) {
        onAction(PhotoAction.PreviewDocument(draft.document.takeIf { draft.dirty && !stale }))
        onAction(PhotoAction.DraftChanged(dirty))
    }
    DisposableEffect(state.project.id) {
        onDispose {
            latestAction(PhotoAction.PreviewDocument(null))
            latestAction(PhotoAction.DraftChanged(false))
        }
    }
    val layerAction: (PhotoAction) -> Unit = { action ->
        when (action) {
            is PhotoAction.ChangeLayer -> {
                val intentional = action.command is AddPhotoLayer
                if (intentional) {
                    if (!dirty && !saving) onAction(action)
                } else if (!saving && !state.busy && !stale) {
                    val kind = runCatching { action.command.layerDraftKind() }.getOrNull()
                    val switched = dirty && kind != draft.kind
                    runCatching { draft.preview(action.command) }
                        .fold(
                            onSuccess = {
                                draft = it
                                when (val command = action.command) {
                                    is AddGeneratedPhotoLayer -> selectedId = command.layer.id
                                    is DuplicatePhotoLayer -> selectedId = command.newId
                                    else -> Unit
                                }
                                invalid = false
                                if (switched) {
                                    generation++
                                    notice =
                                        state.text(
                                            "Previous preview discarded",
                                            "أُلغيت المعاينة السابقة",
                                            "已放弃上一个预览",
                                        )
                                }
                            },
                            onFailure = { notice = it.message },
                        )
                }
            }
            PhotoAction.Back -> onAction(action)
            is PhotoAction.Page -> {
                if (!saving && !state.busy) {
                    discard(showNotice = dirty)
                    onAction(action)
                }
            }
            else -> if (!dirty && !saving) onAction(action)
        }
    }
    val displayState =
        state.copy(
            project = draft.document.takeUnless { stale } ?: state.project,
            busy = state.busy || saving,
        )
    var toolName by rememberSaveable(state.project.id) { mutableStateOf(LayerTool.NONE.name) }
    var maskEditing by rememberSaveable(state.project.id) { mutableStateOf(false) }
    var brush by
        rememberSaveable(state.project.id, stateSaver = BrushSaver) {
            mutableStateOf(BrushSettings())
        }
    val layers = displayState.project.photoLayers()
    // A removed or undone selection falls back to the top layer, as the list shows it first.
    val selected = layers.firstOrNull { it.id == selectedId } ?: layers.lastOrNull()
    val session =
        LayerSession(
            selected,
            LayerTool.valueOf(toolName),
            maskEditing && selected?.masked == true,
            brush,
            {
                if (!saving) {
                    if (dirty && selected?.id != it) discard(showNotice = true)
                    selectedId = it
                }
            },
            {
                if (!saving) {
                    if (dirty) discard(showNotice = true)
                    toolName = it.name
                }
            },
            { maskEditing = it },
            { brush = it },
            state.project.photoLayers().firstOrNull { it.id == selected?.id },
            dirty,
            draft.kind,
            generation,
            { discard(showNotice = dirty) },
            { invalid = it },
        )
    val draftBar: @Composable () -> Unit = {
        PhotoLayerDraftBar(
            state,
            draft,
            invalid,
            stale,
            saving,
            notice,
            onRetry = { onAction(PhotoAction.PreviewDocument(draft.document)) },
        ) { apply ->
            if (apply) {
                val command = draft.commandFor(state.project, state.documentRevision)
                if (command != null && !saving) {
                    saving = true
                    onAction(
                        PhotoAction.ApplyLayerDraft(command, draft.baseRevision) { success ->
                            saving = false
                            if (success) discard()
                        }
                    )
                }
            } else discard()
        }
    }
    var previewHeight by rememberSaveable(state.project.id) { mutableFloatStateOf(280f) }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().imePadding()
    ) {
        val sidePanel =
            maxWidth > maxHeight && maxWidth >= 650.dp && LocalDensity.current.fontScale < 1.5f
        val canvas: @Composable (Modifier) -> Unit = { canvasModifier ->
            Box(canvasModifier, contentAlignment = Alignment.Center) {
                val preview =
                    state.previewImage.takeIf {
                        draft.dirty && !stale
                    }
                if (preview != null)
                    Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else image(Modifier.fillMaxSize())
                PhotoLayerCanvasOverlay(displayState, session, layerAction, Modifier.fillMaxSize())
            }
        }
        Column(Modifier.fillMaxSize()) {
            PhotoEditorHeader(displayState, layerAction, draftDirty = dirty)
            BoxWithConstraints(Modifier.weight(1f)) {
                val range = hearthPreviewHeightRange(maxHeight)
                @Composable
                fun Preview() {
                    canvas(
                        Modifier.fillMaxWidth()
                            .height(previewHeight.coerceIn(range).dp)
                            .padding(horizontal = 16.dp)
                            .hearthTag("photo.layers.preview")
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
                        Modifier.hearthTag("photo.layers.preview.resize"),
                    )
                }
                if (sidePanel) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f)) { Preview() }
                        PhotoLayerPanel(
                            displayState,
                            layerAction,
                            image,
                            session,
                            draftBar,
                            Modifier.width(360.dp).fillMaxHeight(),
                        )
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Preview()
                        PhotoLayerPanel(
                            displayState,
                            layerAction,
                            image,
                            session,
                            draftBar,
                            Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
