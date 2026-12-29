package dev.hearth.feature.photo

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs

@Composable
fun PhotoCropScreen(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (Modifier) -> Unit,
) {
    var draft by
        rememberSaveable(
            state.project.id,
            state.documentRevision,
            state.draftGeneration,
            state.width,
            state.height,
            stateSaver = PhotoCropDraft.saver(state.project.id, state.documentRevision),
        ) {
            mutableStateOf(PhotoCropDraft(state.project.id, state.documentRevision))
        }
    val ratio = draft.crop.ratio
    val selection = draft.crop.selection
    var exactInputsValid by
        rememberSaveable(state.project.id, state.documentRevision, state.draftGeneration) {
            mutableStateOf(true)
        }
    var resetGeneration by
        rememberSaveable(state.project.id, state.documentRevision, state.draftGeneration) {
            mutableIntStateOf(0)
        }
    val dirty = draft.dirty || !exactInputsValid
    var applying by remember(state.project.id, state.documentRevision) { mutableStateOf(false) }
    val controlsState = state.copy(busy = state.busy || applying)
    LaunchedEffect(dirty, state.project.id, state.documentRevision) {
        onAction(PhotoAction.DraftChanged(dirty))
    }
    LaunchedEffect(
        draft,
        exactInputsValid,
        state.busy,
        state.documentRevision,
        state.draftGeneration,
    ) {
        if (!state.busy)
            onAction(
                PhotoAction.PreviewDocument(
                    if (exactInputsValid)
                        runCatching {
                                draft.preview(
                                    state.project,
                                    state.documentRevision,
                                    state.width,
                                    state.height,
                                )
                            }
                            .getOrNull()
                    else null
                )
            )
    }
    val latestAction by rememberUpdatedState(onAction)
    DisposableEffect(state.project.id) {
        onDispose { latestAction(PhotoAction.PreviewDocument(null)) }
    }

    fun reset() {
        draft = draft.reset()
        exactInputsValid = true
        resetGeneration++
        onAction(PhotoAction.PreviewDocument(null))
        onAction(PhotoAction.DraftChanged(false))
    }

    fun retryPreview() {
        if (exactInputsValid)
            onAction(
                PhotoAction.PreviewDocument(
                    draft.preview(state.project, state.documentRevision, state.width, state.height)
                )
            )
    }

    var previewHeight by rememberSaveable(state.project.id) { mutableFloatStateOf(280f) }
    var showResult by rememberSaveable(state.project.id) { mutableStateOf(false) }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding().imePadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            PhotoEditorHeader(controlsState, onAction, draftDirty = dirty)
            BoxWithConstraints(Modifier.weight(1f)) {
                val range = hearthPreviewHeightRange(maxHeight)
                Column(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.fillMaxWidth()
                            .height(previewHeight.coerceIn(range).dp)
                            .hearthTag("photo.crop.preview")
                    ) {
                        if (showResult && dirty) {
                            Box(
                                Modifier.fillMaxSize()
                                    .padding(16.dp)
                                    .background(HearthColors.surface1)
                            ) {
                                val preview = state.previewImage
                                if (preview != null)
                                    Image(
                                        preview,
                                        state.text(
                                            "Unsaved crop result",
                                            "نتيجة قص غير محفوظة",
                                            "未保存的裁剪结果",
                                        ),
                                        Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit,
                                    )
                                else image(Modifier.fillMaxSize())
                            }
                        } else {
                            Box(
                                Modifier.fillMaxWidth().fillMaxSize().padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.aspectRatio(
                                        state.width.toFloat() / state.height,
                                        matchHeightConstraintsFirst = true,
                                    )
                                ) {
                                    image(Modifier.fillMaxSize())
                                    CropOverlay(
                                        selection,
                                        { candidate ->
                                            val dx = .5f - (candidate.left + candidate.right) / 2
                                            val dy = .5f - (candidate.top + candidate.bottom) / 2
                                            val applied =
                                                if (state.snapToGuides)
                                                    candidate.move(
                                                        if (abs(dx) < .015f) dx else 0f,
                                                        if (abs(dy) < .015f) dy else 0f,
                                                    )
                                                else candidate
                                            if (!controlsState.busy) {
                                                draft = draft.copy(crop = draft.crop.drag(applied))
                                                applied
                                            } else selection
                                        },
                                        {
                                            if (!controlsState.busy)
                                                draft = draft.copy(crop = draft.crop.drag(it))
                                        },
                                        Modifier.fillMaxSize(),
                                        freeResize = ratio == CropRatio.FREE,
                                        minWidth = 1f / state.width,
                                        minHeight = 1f / state.height,
                                    )
                                    PhotoCropSizeChip(
                                        state,
                                        ratio,
                                        selection,
                                        Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                                    )
                                }
                            }
                        }
                    }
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
                        Modifier.hearthTag("photo.crop.preview.resize"),
                    )
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    ) {
                        HearthChoiceRow(Modifier.padding(horizontal = 16.dp)) {
                            HearthChoiceChip(
                                state.text("Crop frame", "إطار القص", "裁剪框"),
                                !showResult,
                                { showResult = false },
                            )
                            HearthChoiceChip(
                                state.text("Live result", "النتيجة المباشرة", "实时结果"),
                                showResult,
                                { showResult = true },
                            )
                        }
                        if (dirty) PhotoDraftPreviewStatus(state, true, ::retryPreview)
                        PhotoStraightenControl(
                            controlsState,
                            draft.straighten,
                            {
                                draft = draft.copy(straighten = it)
                                showResult = true
                            },
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        PhotoCropRatioRail(controlsState, ratio) {
                            showResult = true
                            draft =
                                draft.copy(
                                    crop = draft.crop.selectRatio(it, state.width, state.height)
                                )
                        }
                        PhotoCropActionRow(
                            controlsState,
                            {
                                draft = draft.rotate()
                                showResult = true
                            },
                            {
                                draft =
                                    draft.copy(
                                        flipHorizontal = !draft.flipHorizontal,
                                        straighten = -draft.straighten,
                                    )
                                showResult = true
                            },
                            {
                                draft =
                                    draft.copy(
                                        flipVertical = !draft.flipVertical,
                                        straighten = -draft.straighten,
                                    )
                                showResult = true
                            },
                            ::reset,
                            dirty,
                        )
                        if (dirty) {
                            Text(
                                state.text(
                                    "Crop uses the saved canvas. The result previews crop, rotation, flips and straighten together.",
                                    "القص يستخدم الصورة المحفوظة. النتيجة تعاين القص والتدوير والقلب والاستقامة معًا.",
                                    "裁剪框使用已保存的画布。结果一起预览裁剪、旋转、翻转和校正倾斜。",
                                ),
                                style = HearthType.caption,
                                color = HearthColors.textTertiary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                        key(resetGeneration) {
                            CropPositionControls(
                                controlsState,
                                selection,
                                {
                                    draft = draft.copy(crop = draft.crop.setExact(it))
                                    showResult = true
                                },
                                { exactInputsValid = it },
                            )
                        }
                        Text(
                            state.text(
                                "Drag the frame to position the crop. Use Exact crop for pixel values.",
                                "اسحب الإطار لتحديد القص. استخدم القص الدقيق لقيم البكسل.",
                                "拖动裁剪框定位，或用精确裁剪输入像素值。",
                            ),
                            style = HearthType.caption,
                            color = HearthColors.textTertiary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            PhotoCropFooter(
                state = controlsState,
                canApply =
                    dirty &&
                        exactInputsValid &&
                        !controlsState.busy &&
                        photoDraftPreviewReady(state) &&
                        draft.command(state.width, state.height) != null,
                onCancel = {
                    reset()
                    onAction(PhotoAction.DraftChanged(false))
                    onAction(PhotoAction.Page(PhotoPage.EDITOR))
                },
                onApply = {
                    if (
                        !applying &&
                            !state.busy &&
                            exactInputsValid &&
                            photoDraftPreviewReady(state)
                    ) {
                        draft.command(state.width, state.height)?.let { command ->
                            applying = true
                            onAction(
                                PhotoAction.ApplyBaseDraft(
                                    command,
                                    closeCrop = true,
                                    onComplete = { applying = false },
                                )
                            )
                        }
                    }
                },
            )
        }
    }
}
