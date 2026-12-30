package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.*

private val strokeTools =
    setOf(
        "paint.stroke",
        "paint.pencil",
        "paint.mixerBrush",
        "paint.remove",
        "paint.spotHealing",
        "paint.cloneStamp",
        "paint.healingBrush",
        "paint.colorReplacement",
        "paint.blur",
        "paint.sharpen",
        "paint.smudge",
        "paint.dodge",
        "paint.burn",
        "paint.sponge",
        "paint.backgroundEraser",
        "paint.historyBrush",
    )
private val sourceTools = setOf("paint.cloneStamp", "paint.healingBrush")
private val tapTools = setOf("paint.bucket", "paint.magicEraser", "paint.redEye", "select.magicWand")
private val twoPointDragTools = setOf("image.crop", "select.rect", "paint.gradient", "shape.create", "select.object")
private val freehandPathTools = photoPaintPathCommands + setOf(PHOTO_SELECTION_BRUSH, "path.set", "select.lasso", "select.magneticLasso")
internal fun photoPaintGesture(id: String): Boolean =
    id.startsWith("paint.") && (id in strokeTools || id in tapTools || id in twoPointDragTools || id in photoPaintPathCommands)

private const val LIQUIFY_TOOL = "filter.liquify"

private fun downsamplePoints(samples: List<StrokeSample>, minDistPx: Float, maxPoints: Int): List<StrokeSample> {
    if (samples.size <= 2) return samples
    val kept = mutableListOf(samples.first())
    var last = samples.first()
    for (i in 1 until samples.lastIndex) {
        val cur = samples[i]
        if (hypot(cur.x - last.x, cur.y - last.y) >= minDistPx) {
            kept.add(cur)
            last = cur
            if (kept.size >= maxPoints - 1) break
        }
    }
    kept.add(samples.last())
    return kept
}

private data class StrokeSample(val x: Float, val y: Float, val pressure: Float = 1f) {
    val offset: Offset get() = Offset(x, y)
}

private sealed interface PendingCanvasOverlay {
    data class Brush(
        val points: List<StrokeSample>,
        val color: Color,
        val sizeDocPx: Float,
        val symmetryMode: String,
    ) : PendingCanvasOverlay

    data class Shape(
        val a: Offset,
        val b: Offset,
        val kind: String,
        val fillColor: Color?,
        val strokeColor: Color?,
        val strokeWidthDocPx: Float,
        val radiiDocPx: Float,
        val sides: Int,
        val starRatio: Float,
    ) : PendingCanvasOverlay
}

private fun effectivePointerPressure(change: PointerInputChange): Float =
    if (change.type == PointerType.Stylus) {
        change.pressure.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.05f, 1f) ?: 1f
    } else {
        1f
    }

private fun buildSmoothStrokePath(points: List<Offset>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points.first().x, points.first().y)
    if (points.size == 2) {
        lineTo(points[1].x, points[1].y)
    } else if (points.size > 2) {
        for (i in 1 until points.lastIndex) {
            val prev = points[i]
            val next = points[i + 1]
            val midX = (prev.x + next.x) * 0.5f
            val midY = (prev.y + next.y) * 0.5f
            quadraticTo(prev.x, prev.y, midX, midY)
        }
        lineTo(points.last().x, points.last().y)
    }
}

private fun DrawScope.drawLiveShapePreview(
    a: Offset,
    b: Offset,
    kind: String,
    fillColor: Color?,
    strokeColor: Color?,
    strokeWidthPx: Float,
    radiiPx: Float,
    sides: Int,
    starRatio: Float,
) {
    val outline = strokeColor ?: fillColor ?: HearthColors.ember
    val outlineWidth = strokeWidthPx.coerceAtLeast(2.dp.toPx())
    if (kind == "line" || kind == "arrow") {
        val lineColor = fillColor ?: strokeColor ?: HearthColors.ember
        val lineW = strokeWidthPx.coerceAtLeast(3.dp.toPx())
        drawLine(lineColor, a, b, lineW, cap = StrokeCap.Round)
        if (kind == "arrow") {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len > 4f) {
                val angle = atan2(dy, dx)
                val headLen = (lineW * 3.2f).coerceIn(14.dp.toPx(), len * 0.45f)
                val spread = 0.52f
                val left = Offset(b.x - headLen * cos(angle - spread), b.y - headLen * sin(angle - spread))
                val right = Offset(b.x - headLen * cos(angle + spread), b.y - headLen * sin(angle + spread))
                val head = Path().apply {
                    moveTo(b.x, b.y)
                    lineTo(left.x, left.y)
                    lineTo(right.x, right.y)
                    close()
                }
                drawPath(head, lineColor)
            }
        }
        return
    }
    val left = min(a.x, b.x)
    val top = min(a.y, b.y)
    val w = abs(b.x - a.x).coerceAtLeast(2f)
    val h = abs(b.y - a.y).coerceAtLeast(2f)
    val tl = Offset(left, top)
    val sz = Size(w, h)
    when (kind) {
        "ellipse" -> {
            if (fillColor != null) drawOval(fillColor.copy(alpha = 0.42f), tl, sz)
            drawOval(outline, tl, sz, style = Stroke(outlineWidth))
        }
        "triangle" -> {
            val path = Path().apply {
                moveTo(left + w * 0.5f, top)
                lineTo(left + w, top + h)
                lineTo(left, top + h)
                close()
            }
            if (fillColor != null) drawPath(path, fillColor.copy(alpha = 0.42f))
            drawPath(path, outline, style = Stroke(outlineWidth, join = StrokeJoin.Round))
        }
        "polygon", "star" -> {
            val n = sides.coerceIn(3, 24)
            val cx = left + w * 0.5f
            val cy = top + h * 0.5f
            val rx = w * 0.5f
            val ry = h * 0.5f
            val isStar = kind == "star"
            val ratio = starRatio.coerceIn(0.15f, 0.95f)
            val count = if (isStar) n * 2 else n
            val path = Path().apply {
                for (i in 0 until count) {
                    val theta = -PI / 2.0 + (2.0 * PI * i) / count
                    val rScale = if (isStar && i % 2 == 1) ratio else 1f
                    val px = cx + (rx * rScale * cos(theta)).toFloat()
                    val py = cy + (ry * rScale * sin(theta)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            if (fillColor != null) drawPath(path, fillColor.copy(alpha = 0.42f))
            drawPath(path, outline, style = Stroke(outlineWidth, join = StrokeJoin.Round))
        }
        "roundedRect" -> {
            val clampedR = radiiPx.coerceIn(0f, min(w, h) * 0.5f)
            val cr = CornerRadius(clampedR, clampedR)
            if (fillColor != null) drawRoundRect(fillColor.copy(alpha = 0.42f), tl, sz, cr)
            drawRoundRect(outline, tl, sz, cr, style = Stroke(outlineWidth))
        }
        else -> {
            if (fillColor != null) drawRect(fillColor.copy(alpha = 0.42f), tl, sz)
            drawRect(outline, tl, sz, style = Stroke(outlineWidth))
        }
    }
}

/** Retain the last rendered preview while a replacement comparison frame is unavailable. */
internal fun <T> craftVisiblePreview(showBefore: Boolean, before: T?, current: T?): T? =
    if (showBefore) before ?: current else current

/** Maps a fitted image to native document coordinates, excluding its letterbox. */
internal fun craftImagePoint(point: Offset, viewport: IntSize, width: Int, height: Int): Offset? {
    if (width <= 0 || height <= 0 || viewport.width <= 0 || viewport.height <= 0) return null
    val scale = min(viewport.width.toFloat() / width, viewport.height.toFloat() / height)
    val left = (viewport.width - width * scale) / 2f
    val top = (viewport.height - height * scale) / 2f
    val x = (point.x - left) / scale
    val y = (point.y - top) / scale
    return if (x >= 0f && x < width && y >= 0f && y < height) Offset(x, y) else null
}

private fun craftClampedImagePoint(point: Offset, viewport: IntSize, width: Int, height: Int): Offset? {
    if (width <= 0 || height <= 0 || viewport.width <= 0 || viewport.height <= 0) return null
    val scale = min(viewport.width.toFloat() / width, viewport.height.toFloat() / height)
    val left = (viewport.width - width * scale) / 2f
    val top = (viewport.height - height * scale) / 2f
    val x = ((point.x - left) / scale).coerceIn(0f, width.toFloat())
    val y = ((point.y - top) / scale).coerceIn(0f, height.toFloat())
    return Offset(x, y)
}

private fun mirrorImagePoint(pt: Offset, width: Float, height: Float, mode: String): List<Offset> = when (mode) {
    "vertical" -> listOf(Offset(width - pt.x, pt.y))
    "horizontal" -> listOf(Offset(pt.x, height - pt.y))
    "dual" -> listOf(
        Offset(width - pt.x, pt.y),
        Offset(pt.x, height - pt.y),
        Offset(width - pt.x, height - pt.y),
    )
    "diagonal" -> {
        val cx = width / 2f
        val cy = height / 2f
        val dx = pt.x - cx
        val dy = pt.y - cy
        listOf(Offset(cx + dy, cy + dx))
    }
    else -> emptyList()
}

private fun DrawScope.drawAlphaCheckerboard(imageWidth: Int, imageHeight: Int) {
    if (imageWidth <= 0 || imageHeight <= 0 || size.width <= 0f || size.height <= 0f) return
    val fitScale = min(size.width / imageWidth, size.height / imageHeight)
    val fitW = imageWidth * fitScale
    val fitH = imageHeight * fitScale
    val ox = (size.width - fitW) / 2f
    val oy = (size.height - fitH) / 2f
    val cell = 8.dp.toPx().coerceAtLeast(6f)
    val dark = Color(0xFF232328)
    val light = Color(0xFF313138)
    clipRect(left = ox, top = oy, right = ox + fitW, bottom = oy + fitH) {
        drawRect(dark, topLeft = Offset(ox, oy), size = Size(fitW, fitH))
        val cols = ((fitW / cell).toInt() + 1).coerceAtMost(240)
        val rows = ((fitH / cell).toInt() + 1).coerceAtMost(240)
        for (r in 0 until rows) {
            val cy = oy + r * cell
            val startCol = if (r % 2 == 0) 0 else 1
            var c = startCol
            while (c < cols) {
                drawRect(light, topLeft = Offset(ox + c * cell, cy), size = Size(cell, cell))
                c += 2
            }
        }
    }
    drawRect(
        Color.White.copy(alpha = 0.16f),
        topLeft = Offset(ox, oy),
        size = Size(fitW, fitH),
        style = Stroke(1.dp.toPx()),
    )
}

private enum class CraftCompareMode { OFF, PAIRED, SPLIT, BEFORE }

@Composable
internal fun CraftPreviewPane(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier = Modifier,
    cropEditor: Boolean = false,
    pickingSource: Boolean = false,
    onSourcePicked: () -> Unit = {},
    symmetryMode: String = "off",
    pickingColor: Boolean = false,
    onColorSampled: (Int, Int) -> Unit = { _, _ -> },
    draggingLayer: Boolean = false,
    freeTransformActive: Boolean = false,
    guideMode: PhotoCanvasGuideMode = PhotoCanvasGuideMode.OFF,
    onCycleGuideMode: (() -> Unit)? = null,
    onOpenDocumentInfo: (() -> Unit)? = null,
    videoPositionClip: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var compareMode by remember(state.projectId) { mutableStateOf(CraftCompareMode.OFF) }
    var splitFraction by remember(state.projectId) { mutableFloatStateOf(0.5f) }
    val showBefore = compareMode == CraftCompareMode.BEFORE
    val splitCompare = compareMode == CraftCompareMode.SPLIT
    val comparing = compareMode != CraftCompareMode.OFF
    var canvasScale by remember(state.projectId) { mutableFloatStateOf(1f) }
    var canvasPan by remember(state.projectId) { mutableStateOf(Offset.Zero) }
    var directPinchActive by remember(state.projectId) { mutableStateOf(false) }
    val smoothScale by animateFloatAsState(
        targetValue = canvasScale,
        animationSpec = hearthGentleSpring(visibilityThreshold = 0.002f),
        label = "canvas zoom",
    )
    val smoothPanX by animateFloatAsState(
        targetValue = canvasPan.x,
        animationSpec = hearthGentleSpring(visibilityThreshold = 0.5f),
        label = "canvas pan x",
    )
    val smoothPanY by animateFloatAsState(
        targetValue = canvasPan.y,
        animationSpec = hearthGentleSpring(visibilityThreshold = 0.5f),
        label = "canvas pan y",
    )
    val activeRenderScale = if (directPinchActive) canvasScale else smoothScale
    val activeRenderPanX = if (directPinchActive) canvasPan.x else smoothPanX
    val activeRenderPanY = if (directPinchActive) canvasPan.y else smoothPanY
    val pendingOverlays = remember(state.projectId) { mutableStateListOf<PendingCanvasOverlay>() }
    var lastDraftCount by remember(state.projectId) { mutableIntStateOf(state.draftCount) }

    val hasSvgPreview =
        state.photo &&
            state.committedImage != null &&
            state.image != null &&
            (!state.svgStudio.processedSvg.isNullOrBlank() ||
                (state.svgStudio.running && state.image !== state.committedImage))
    val beforeImage =
        if (state.photo) {
            if (hasSvgPreview && state.draftBeforeImage != null) state.draftBeforeImage
            else state.committedImage
        } else {
            state.draftBeforeImage
        }
    val canCompare = beforeImage != null && (state.draftCount > 0 || hasSvgPreview)

    // Show both complete images on entering SVG review. Recoloring keeps the chosen comparison.
    LaunchedEffect(state.projectId, hasSvgPreview) {
        if (hasSvgPreview && !cropEditor) compareMode = CraftCompareMode.PAIRED
        else if (compareMode == CraftCompareMode.PAIRED) compareMode = CraftCompareMode.OFF
    }
    LaunchedEffect(cropEditor, comparing) {
        if (cropEditor || comparing) {
            canvasScale = 1f
            canvasPan = Offset.Zero
        }
    }
    LaunchedEffect(state.draftCount, hasSvgPreview, state.previewReady, state.previewBusy, state.revision, state.error) {
        if (state.draftCount == 0) {
            if (!hasSvgPreview) compareMode = CraftCompareMode.OFF
            pendingOverlays.clear()
        } else if ((state.previewReady && !state.previewBusy) || state.draftCount < lastDraftCount || state.error != null) {
            pendingOverlays.clear()
        }
        lastDraftCount = state.draftCount
    }
    LaunchedEffect(state.projectId, state.photo, state.parameters) {
        if (state.photo && compareMode == CraftCompareMode.BEFORE) {
            compareMode = CraftCompareMode.OFF
        }
    }
    LaunchedEffect(beforeImage) { if (beforeImage == null) compareMode = CraftCompareMode.OFF }
    val trace = remember(state.selectedTool) { mutableStateListOf<StrokeSample>() }
    var liveTextPos by remember(state.projectId, state.selectedTool) { mutableStateOf<Offset?>(null) }
    var layerDragStart by remember(state.projectId, draggingLayer) { mutableStateOf<Offset?>(null) }
    var layerDragDelta by remember(state.projectId, draggingLayer) { mutableStateOf<Offset?>(null) }
    var layerDragFine by remember(state.projectId) { mutableStateOf(false) }
    var layerSnapEnabled by remember(state.projectId) { mutableStateOf(true) }
    var layerSnappedX by remember(state.projectId, draggingLayer) { mutableStateOf(false) }
    var layerSnappedY by remember(state.projectId, draggingLayer) { mutableStateOf(false) }
    var pendingLayerShift by remember(state.projectId, state.revision) {
        mutableStateOf<Pair<Offset, androidx.compose.ui.graphics.ImageBitmap?>?>(null)
    }
    if (state.photo) LaunchedEffect(state.image, state.revision, state.error, state.draftCount) {
        val pending = pendingLayerShift
        if (pending != null && (state.image !== pending.second || state.error != null || state.draftCount == 0)) {
            pendingLayerShift = null
        }
    }
    var perspectiveEditPins by remember(state.projectId, state.revision, state.selectedTool) {
        mutableStateOf(state.selectedTool == PHOTO_PERSPECTIVE_CROP && PHOTO_PERSPECTIVE_CROP !in state.stagedTools)
    }
    var perspectiveLiveQuad by remember(state.projectId, state.revision, state.selectedTool) {
        mutableStateOf<PhotoPerspectiveQuad?>(null)
    }
    var perspectiveActiveCorner by remember(state.projectId, state.revision, state.selectedTool) {
        mutableStateOf<Int?>(null)
    }
    var lastPinEmitJson by remember(state.projectId, state.revision, state.selectedTool) {
        mutableStateOf<String?>(null)
    }

    val tool = state.tools.firstOrNull { it.id == state.selectedTool }
    val id = tool?.id.orEmpty()
    val rawParameters = state.parameters[id] ?: craftDefaultParameters(tool?.parameters.orEmpty())
    val parsedParams = remember(id, state.parameters[id], rawParameters) {
        parseCraftParameters(rawParameters)
    }
    val validParameters = remember(id, state.parameters[id], parsedParams) {
        if (id == "paint.gradient") state.parameters[id]?.let { parseCraftParameters(it) != null } ?: true
        else parsedParams != null
    }
    val image = state.image
    val cropGeometry = state.photoLiveGeometry()
    val cropSource = state.photoLaneA?.takeIf {
        cropEditor && !comparing && it.frameRevision == state.revision &&
            it.frameView == cropGeometry.view && photoLaneABlockedReason(state, geometry = true) == null
    }?.frame
    val sameAspect =
        image != null &&
            state.width > 0 &&
            state.height > 0 &&
            abs(image.width.toFloat() / image.height - state.width.toFloat() / state.height) < 0.01f

    val textInteractive =
        state.photo && !cropEditor && id == "type.create" &&
            tool?.enabled == true && tool.previewable &&
            sameAspect && !comparing && photoTextCreateCanStage(state) && parsedParams != null
    val textValues = remember(textInteractive, parsedParams, state.width, state.height) {
        if (textInteractive && parsedParams != null) photoStyledTextValues(parsedParams, state.width, state.height)
        else null
    }

    val cloneSource = remember(id, parsedParams, state.width, state.height) {
        if (id in sourceTools) {
            photoRetouchSource(parsedParams, state.width, state.height)?.let { (x, y) -> Offset(x, y) }
        } else null
    }
    val needsSourcePick = id in sourceTools && (pickingSource || cloneSource == null)

    val wantsGesture =
        state.photo && !cropEditor &&
            tool?.enabled == true &&
            tool.previewable &&
            id in (strokeTools + tapTools + twoPointDragTools + freehandPathTools + setOf(LIQUIFY_TOOL)) &&
            (id != "paint.gradient" || photoGradientCanStage(state))
    val gesture = wantsGesture && state.canvasGeometryStable && sameAspect && !state.busy && validParameters && !comparing &&
        "type.create" !in state.stagedTools && "layer.setProps" !in state.stagedTools && "edit.fill" !in state.stagedTools &&
        "layer.renameLayer" !in state.stagedTools && "layer.duplicate" !in state.stagedTools && "layer.delete" !in state.stagedTools &&
        "layer.translate" !in state.stagedTools && state.stagedTools.none { it in photoMaskCommands || it == PHOTO_MASK_EDIT } &&
        ("paint.gradient" !in state.stagedTools || id == "paint.gradient")

    // Always read live state/params/callbacks inside pointerInput lambdas (never stale closures!).
    val latestState by rememberUpdatedState(state)
    val latestParams by rememberUpdatedState(parsedParams)
    val latestRaw by rememberUpdatedState(rawParameters)
    val latestNeedsSourcePick by rememberUpdatedState(needsSourcePick)
    val latestOnSourcePicked by rememberUpdatedState(onSourcePicked)
    val latestOnAction by rememberUpdatedState(onAction)
    val latestOnColorSampled by rememberUpdatedState(onColorSampled)
    val latestScale by rememberUpdatedState(canvasScale)
    val latestPan by rememberUpdatedState(canvasPan)
    val latestSymmetry by rememberUpdatedState(symmetryMode)
    val latestLayerDragFine by rememberUpdatedState(layerDragFine)
    val latestLayerSnap by rememberUpdatedState(layerSnapEnabled)
    val latestPinchActive by rememberUpdatedState(directPinchActive)

    val freeTransformInteractive =
        state.photo && !cropEditor && !comparing && !pickingColor && freeTransformActive &&
            sameAspect && state.photoLayerTranslateContext != null &&
            state.tools.any { it.id == PHOTO_FREE_TRANSFORM && it.enabled && it.previewable } &&
            (state.draftCount == 0 || state.stagedTools == setOf(PHOTO_FREE_TRANSFORM))
    val freeTransformCommitted = remember(state.parameters[PHOTO_FREE_TRANSFORM]) {
        photoFreeTransformValues(state.parameters[PHOTO_FREE_TRANSFORM]?.let(::parseCraftParameters))
    }
    val layerMoveInteractive =
        state.photo && !cropEditor && !comparing && !pickingColor && draggingLayer && !freeTransformInteractive &&
            sameAspect && photoLayerTranslateCanStage(state, state.photoLayerTranslateContext) &&
            state.tools.any { it.id == "layer.translate" && it.enabled && it.previewable }
    val perspectiveToolActive =
        state.photo && !cropEditor && !comparing && !pickingColor && id == PHOTO_PERSPECTIVE_CROP &&
            tool?.enabled == true && tool.previewable && state.width > 0 && state.height > 0 && !state.busy
    val perspectiveParamRaw = state.parameters[PHOTO_PERSPECTIVE_CROP]
    LaunchedEffect(perspectiveToolActive, perspectiveParamRaw) {
        if (!perspectiveToolActive) {
            perspectiveLiveQuad = null
            perspectiveActiveCorner = null
            perspectiveEditPins = false
        } else if (perspectiveParamRaw == null) {
            perspectiveEditPins = true
            perspectiveLiveQuad = null
        } else if (perspectiveActiveCorner == null && perspectiveParamRaw != lastPinEmitJson) {
            // Parameter changed from keystone sliders / presets: show live warped preview.
            perspectiveEditPins = false
            perspectiveLiveQuad = null
        }
    }
    val perspectiveInteractive = perspectiveToolActive && perspectiveEditPins
    val perspectiveQuad = remember(perspectiveToolActive, parsedParams, state.width, state.height) {
        if (perspectiveToolActive) photoPerspectiveQuadFromParams(parsedParams, state.width, state.height) else null
    }
    val latestPerspectiveQuad by rememberUpdatedState(perspectiveLiveQuad ?: perspectiveQuad)
    val eyedropperInteractive = state.photo && !cropEditor && !comparing && pickingColor && sameAspect && !state.busy
    val splitInteractive = splitCompare && cropSource == null && beforeImage != null && image != null

    fun unzoom(at: Offset): Offset {
        val sc = latestScale
        val p = latestPan
        if (sc <= 1.001f && p == Offset.Zero) return at
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        return Offset(
            cx + (at.x - cx - p.x) / sc,
            cy + (at.y - cy - p.y) / sc,
        )
    }

    fun point(at: Offset) = craftImagePoint(unzoom(at), viewport, latestState.width, latestState.height)
    fun clampedPoint(at: Offset) = craftClampedImagePoint(unzoom(at), viewport, latestState.width, latestState.height)

    fun pickSourceAt(pt: Offset) {
        val cur = latestState
        if (cur.selectedTool != id || cur.busy) return
        val base = photoPickRetouchSource(latestParams ?: return, pt.x, pt.y, cur.width, cur.height) ?: return
        latestOnAction(CraftAction.Parameters(id, base.toString()))
        latestOnSourcePicked()
    }

    fun send(samples: List<StrokeSample>) {
        if (samples.isEmpty()) return
        val cur = latestState
        if (id in sourceTools && latestNeedsSourcePick) {
            pickSourceAt(samples.first().offset)
            return
        }
        if (id == "paint.gradient") {
            if (samples.size < 2) return
            val first = samples.first()
            val last = samples.last()
            val params = photoGradientDragParameters(
                cur.parameters[id], cur.width, cur.height,
                first.x.toDouble(), first.y.toDouble(), last.x.toDouble(), last.y.toDouble(),
            ) ?: return
            latestOnAction(CraftAction.Parameters(id, params.toString()))
            latestOnAction(CraftAction.Stage(id))
            return
        }
        if (id == "shape.create") {
            if (samples.size < 2) return
            val cfg = parseCraftParameters(cur.parameters["shape.create"] ?: defaultShapeConfigJson()) ?: return
            val kind = ((cfg["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "roundedRect")
                .takeIf { it != "freePath" } ?: "roundedRect"
            val fillHex = (cfg["fill"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val strokeHex = (cfg["strokeColor"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "#ffffff"
            val strokeW = ((cfg["strokeWidth"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).roundToInt()
            val radii = ((cfg["radii"] as? JsonPrimitive)?.doubleOrNull ?: 28.0).roundToInt()
            val sides = ((cfg["sides"] as? JsonPrimitive)?.doubleOrNull ?: 5.0).roundToInt().coerceIn(3, 100)
            val starRatio = (cfg["starRatio"] as? JsonPrimitive)?.doubleOrNull ?: 0.48
            val weight = ((cfg["weight"] as? JsonPrimitive)?.doubleOrNull ?: 8.0).roundToInt().coerceAtLeast(2)
            val first = samples.first()
            val last = samples.last()
            val payload = if (kind == "line" || kind == "arrow") {
                if (hypot(last.x - first.x, last.y - first.y) < 4f) return
                buildJsonObject {
                    put("kind", "line")
                    put("from", JsonArray(listOf(JsonPrimitive(first.x.roundToInt()), JsonPrimitive(first.y.roundToInt()))))
                    put("to", JsonArray(listOf(JsonPrimitive(last.x.roundToInt()), JsonPrimitive(last.y.roundToInt()))))
                    put("weight", max(strokeW, weight))
                    if (kind == "arrow") put("arrowEnd", true)
                    put("fill", JsonPrimitive(fillHex ?: strokeHex))
                    if (strokeW >= 1) {
                        put("stroke", buildJsonObject { put("width", strokeW); put("color", strokeHex) })
                    }
                }
            } else {
                val rect = photoRectangle(first.offset, last.offset, cur.width, cur.height) ?: return
                if (rect.width < 4 || rect.height < 4) return
                val effectiveStrokeW = if (fillHex == null && strokeW < 1) 4 else strokeW
                buildJsonObject {
                    put("kind", kind)
                    put("rect", JsonArray(listOf(JsonPrimitive(rect.x), JsonPrimitive(rect.y), JsonPrimitive(rect.width), JsonPrimitive(rect.height))))
                    if (kind == "roundedRect") put("radii", radii)
                    if (kind == "polygon" || kind == "star") put("sides", sides)
                    if (kind == "star") put("starRatio", starRatio)
                    put("fill", if (fillHex != null) JsonPrimitive(fillHex) else JsonNull)
                    if (effectiveStrokeW >= 1) {
                        put("stroke", buildJsonObject { put("width", effectiveStrokeW); put("color", strokeHex) })
                    } else {
                        put("stroke", JsonNull)
                    }
                }
            }
            pendingOverlays.add(
                PendingCanvasOverlay.Shape(
                    a = first.offset,
                    b = last.offset,
                    kind = kind,
                    fillColor = parseHexColorOrNull(fillHex),
                    strokeColor = if (strokeW >= 1 || fillHex == null) parseHexColorOrNull(strokeHex) else null,
                    strokeWidthDocPx = max(strokeW, if (kind in setOf("line", "arrow")) weight else 0).toFloat(),
                    radiiDocPx = radii.toFloat(),
                    sides = sides,
                    starRatio = starRatio.toFloat(),
                ),
            )
            latestOnAction(CraftAction.Gesture("shape.create", payload.toString()))
            return
        }
        if (id in photoPaintPathCommands) {
            val settings = cur.parameters[id]?.let(::parseCraftParameters)
            val payload = photoPaintPathPayload(id, settings, samples.map { it.offset }) ?: return
            latestOnAction(CraftAction.Gesture(id, payload.toString()))
            return
        }
        if (id == PHOTO_SELECTION_BRUSH) {
            val settings = photoSelectionBrushSettings(cur.parameters[id])
            val points = downsamplePoints(samples, minDistPx = 1f, maxPoints = 4096)
            val payload = settings.withPoints(points.map { it.offset })
            latestOnAction(CraftAction.Gesture(id, payload.toString()))
            return
        }
        if (id == "path.set") {
            if (samples.size < 2) return
            val knots = downsamplePoints(samples, minDistPx = 12f, maxPoints = 96)
            val payload = buildJsonObject {
                put("name", "work")
                put("path", buildJsonObject {
                    put("subpaths", JsonArray(listOf(buildJsonObject {
                        put("closed", false)
                        put("knots", JsonArray(knots.map { JsonArray(listOf(JsonPrimitive(it.x.toDouble()), JsonPrimitive(it.y.toDouble()))) }))
                    })))
                })
            }
            latestOnAction(CraftAction.Gesture("path.set", payload.toString()))
            return
        }
        if (id == "select.lasso" || id == "select.magneticLasso") {
            val pts = downsamplePoints(samples, minDistPx = 6f, maxPoints = 512)
            if (pts.size < 3) return
            val payload = buildJsonObject {
                put("points", JsonArray(pts.map { JsonArray(listOf(JsonPrimitive(it.x.toDouble()), JsonPrimitive(it.y.toDouble()))) }))
                put("antiAlias", true)
                if (id == "select.magneticLasso") put("trace", true)
            }
            latestOnAction(CraftAction.Gesture(id, payload.toString()))
            return
        }
        if (id == "select.object") {
            val first = samples.first()
            val last = samples.last()
            val dragRect = if (samples.size >= 2) photoRectangle(first.offset, last.offset, cur.width, cur.height) else null
            val payload = if (dragRect != null && dragRect.width >= 12 && dragRect.height >= 12) {
                buildJsonObject {
                    put("rect", JsonArray(listOf(JsonPrimitive(dragRect.x), JsonPrimitive(dragRect.y), JsonPrimitive(dragRect.width), JsonPrimitive(dragRect.height))))
                    put("mode", "replace")
                }
            } else {
                buildJsonObject {
                    put("point", JsonArray(listOf(JsonPrimitive(first.x.roundToInt()), JsonPrimitive(first.y.roundToInt()))))
                    put("mode", "replace")
                }
            }
            latestOnAction(CraftAction.Gesture("select.object", payload.toString()))
            return
        }
        if (id == LIQUIFY_TOOL) {
            val cfg = parseCraftParameters(cur.parameters[LIQUIFY_TOOL] ?: defaultLiquifyConfigJson()) ?: return
            val mode = (cfg["tool"] as? JsonPrimitive)?.content ?: "forwardWarp"
            val sizePx = ((cfg["size"] as? JsonPrimitive)?.doubleOrNull ?: 140.0).coerceIn(10.0, 1000.0)
            val pressurePct = ((cfg["pressure"] as? JsonPrimitive)?.doubleOrNull ?: 75.0).coerceIn(1.0, 100.0)
            val densityPct = ((cfg["density"] as? JsonPrimitive)?.doubleOrNull ?: 55.0).coerceIn(0.0, 100.0)
            val ratePct = ((cfg["rate"] as? JsonPrimitive)?.doubleOrNull ?: 65.0).coerceIn(1.0, 100.0)
            val pts = if (samples.size == 1) List(5) { samples.first() } else samples.take(1024)
            val payload = buildJsonObject {
                put("strokes", JsonArray(listOf(buildJsonObject {
                    put("tool", mode)
                    put("size", sizePx)
                    put("density", densityPct)
                    put("pressure", pressurePct)
                    put("rate", ratePct)
                    put("points", JsonArray(pts.map {
                        JsonArray(listOf(JsonPrimitive(it.x.toDouble()), JsonPrimitive(it.y.toDouble()), JsonPrimitive(it.pressure.toDouble())))
                    }))
                })))
            }
            latestOnAction(CraftAction.Gesture(LIQUIFY_TOOL, payload.toString()))
            return
        }
        val initial = parseCraftParameters(latestRaw) ?: return
        val params = initial.toMutableMap()
        when (id) {
            in strokeTools -> {
                if (id in sourceTools && photoRetouchSource(initial, cur.width, cur.height) == null) return
                params["points"] =
                    JsonArray(
                        samples.take(2048).map {
                            JsonArray(
                                listOf(
                                    JsonPrimitive(it.x.toDouble()),
                                    JsonPrimitive(it.y.toDouble()),
                                    JsonPrimitive(it.pressure.toDouble()),
                                )
                            )
                        }
                    )
                // Keep stroke visually anchored until Rust returns the updated preview frame.
                val sHex = (params["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val isErase = (params["erase"] as? JsonPrimitive)?.booleanOrNull == true
                val bSize = (params["size"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 24f
                val bOp = (params["opacity"] as? JsonPrimitive)?.doubleOrNull?.toFloat()
                    ?.let { if (it > 1f) it / 100f else it } ?: 0.9f
                val overlayColor = when {
                    isErase || id == "paint.historyBrush" -> HearthColors.textPrimary.copy(alpha = 0.65f)
                    id in photoRetouchToolIds && id != "paint.colorReplacement" -> HearthColors.ember.copy(alpha = 0.55f)
                    else -> (parseHexColorOrNull(sHex) ?: HearthColors.ember).copy(alpha = bOp.coerceIn(0.25f, 0.92f))
                }
                if (pendingOverlays.size >= 16) pendingOverlays.removeAt(0)
                pendingOverlays.add(PendingCanvasOverlay.Brush(samples, overlayColor, bSize, latestSymmetry))
            }
            in tapTools -> {
                params["x"] = JsonPrimitive(samples.first().x.roundToInt().coerceIn(0, cur.width - 1))
                params["y"] = JsonPrimitive(samples.first().y.roundToInt().coerceIn(0, cur.height - 1))
            }
            "image.crop", "select.rect" -> {
                val rect = photoRectangle(samples.first().offset, samples.last().offset, cur.width, cur.height) ?: return
                params["x"] = JsonPrimitive(rect.x)
                params["y"] = JsonPrimitive(rect.y)
                params["width"] = JsonPrimitive(rect.width)
                params["height"] = JsonPrimitive(rect.height)
            }
        }
        val json = JsonObject(params).toString()
        if (id == "image.crop") latestOnAction(CraftAction.Parameters(id, json))
        else latestOnAction(CraftAction.Gesture(id, json))
    }

    fun commitTextPos(pt: Offset) {
        val base = latestParams ?: return
        val cur = latestState
        photoStyledTextUpdate(
            base,
            cur.width,
            cur.height,
            x = pt.x.roundToInt(),
            y = pt.y.roundToInt(),
        )?.let { latestOnAction(CraftAction.Parameters("type.create", it.toString())) }
    }

    // Two-finger pinch-to-zoom (1×–6×) & pan runs on Initial pass so it never paints stray marks.
    val zoomPanModifier =
        if (state.photo && !cropEditor && !comparing && sameAspect) {
            Modifier.pointerInput(state.projectId, viewport) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var multiTouchActive = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            if (!multiTouchActive) {
                                multiTouchActive = true
                                directPinchActive = true
                                trace.clear()
                                liveTextPos = null
                                layerDragStart = null
                                layerDragDelta = null
                            }
                            val zoomDelta = event.calculateZoom()
                            val panDelta = event.calculatePan()
                            if (zoomDelta != 1f || panDelta != Offset.Zero) {
                                val nextScale = (latestScale * zoomDelta).coerceIn(1f, 6f)
                                val maxX = viewport.width * (nextScale - 1f) / 2f
                                val maxY = viewport.height * (nextScale - 1f) / 2f
                                canvasScale = nextScale
                                canvasPan = if (nextScale <= 1.01f) Offset.Zero else Offset(
                                    (latestPan.x + panDelta.x).coerceIn(-maxX, maxX),
                                    (latestPan.y + panDelta.y).coerceIn(-maxY, maxY),
                                )
                            }
                            event.changes.forEach { it.consume() }
                        } else if (multiTouchActive) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (multiTouchActive) directPinchActive = false
                }
            }
        } else Modifier

    val splitDocW = if (state.width > 0) state.width else image?.width ?: 1
    val splitDocH = if (state.height > 0) state.height else image?.height ?: 1
    val interactiveModifier =
        when {
            splitInteractive -> Modifier
                .hearthExcludeSystemBackGesture()
                .pointerInput(viewport, splitDocW, splitDocH) {
                    fun updateSplit(px: Float) {
                        val vpW = viewport.width.toFloat().coerceAtLeast(1f)
                        val vpH = viewport.height.toFloat().coerceAtLeast(1f)
                        val fitScale = min(vpW / splitDocW, vpH / splitDocH)
                        val fitW = (splitDocW * fitScale).coerceAtLeast(1f)
                        val ox = (vpW - fitW) / 2f
                        val raw = ((px - ox) / fitW).coerceIn(0.04f, 0.96f)
                        val prev = splitFraction
                        val next = if (abs(raw - 0.5f) < 0.015f) 0.5f else raw
                        if ((prev < 0.5f && next >= 0.5f) || (prev > 0.5f && next <= 0.5f)) {
                            haptic.hearthTick()
                        }
                        splitFraction = next
                    }
                    detectDragGestures(
                        onDragStart = { at ->
                            haptic.hearthTick()
                            updateSplit(at.x)
                        },
                    ) { change, _ ->
                        updateSplit(change.position.x)
                        change.consume()
                    }
                }
                .pointerInput(viewport) {
                    detectTapGestures(
                        onDoubleTap = {
                            haptic.hearthTick()
                            splitFraction = 0.5f
                        },
                    )
                }
            eyedropperInteractive -> Modifier
                .hearthExcludeSystemBackGesture()
                .pointerInput(viewport, state.width, state.height) {
                    detectTapGestures { at ->
                        val cur = latestState
                        point(at)?.let { pt ->
                            latestOnColorSampled(
                                pt.x.roundToInt().coerceIn(0, cur.width - 1),
                                pt.y.roundToInt().coerceIn(0, cur.height - 1),
                            )
                        }
                    }
                }
            perspectiveInteractive -> Modifier
                .hearthExcludeSystemBackGesture()
                .pointerInput(viewport, state.width, state.height) {
                    detectDragGestures(
                        onDragStart = { at ->
                            val cur = latestState
                            val quad = latestPerspectiveQuad ?: return@detectDragGestures
                            val pt = clampedPoint(at) ?: return@detectDragGestures
                            val scale = min(viewport.width.toFloat() / cur.width, viewport.height.toFloat() / cur.height)
                                .coerceAtLeast(0.01f) * latestScale
                            val reachDoc = (34.dp.toPx() / scale).coerceAtLeast(6f)
                            val hit = quad.corners.mapIndexed { idx, c ->
                                idx to hypot(c.x - pt.x, c.y - pt.y)
                            }.filter { it.second <= reachDoc }.minByOrNull { it.second }?.first
                            if (hit != null) {
                                haptic.hearthTick()
                                perspectiveActiveCorner = hit
                                perspectiveLiveQuad = quad
                            }
                        },
                        onDragEnd = {
                            val quad = perspectiveLiveQuad
                            val cur = latestState
                            perspectiveActiveCorner = null
                            if (quad != null && cur.width > 0 && cur.height > 0 && photoPerspectiveQuadIsConvex(quad)) {
                                val json = photoPerspectiveQuadToParams(quad, cur.width, cur.height).toString()
                                lastPinEmitJson = json
                                latestOnAction(CraftAction.Parameters(PHOTO_PERSPECTIVE_CROP, json))
                            }
                        },
                        onDragCancel = {
                            perspectiveActiveCorner = null
                            perspectiveLiveQuad = null
                        },
                    ) { change, _ ->
                        val cornerIdx = perspectiveActiveCorner
                        val quad = perspectiveLiveQuad
                        if (cornerIdx != null && quad != null) {
                            clampedPoint(change.position)?.let { pt ->
                                val candidate = quad.withCorner(cornerIdx, PhotoPerspectiveCorner(pt.x, pt.y))
                                if (photoPerspectiveQuadIsConvex(candidate)) {
                                    perspectiveLiveQuad = candidate
                                }
                            }
                        }
                        change.consume()
                    }
                }
            layerMoveInteractive -> Modifier
                .hearthExcludeSystemBackGesture()
                .pointerInput(viewport, state.width, state.height) {
                    var accumDoc = Offset.Zero
                    var dragAborted = false
                    detectDragGestures(
                        onDragStart = { at ->
                            if (latestPinchActive) {
                                dragAborted = true
                                return@detectDragGestures
                            }
                            dragAborted = false
                            accumDoc = Offset.Zero
                            layerSnappedX = false
                            layerSnappedY = false
                            layerDragStart = clampedPoint(at) ?: Offset(latestState.width / 2f, latestState.height / 2f)
                            layerDragDelta = Offset.Zero
                            haptic.hearthTick()
                        },
                        onDragEnd = {
                            val delta = if (dragAborted) null else layerDragDelta
                            val cur = latestState
                            val ctx = cur.photoLayerTranslateContext
                            layerDragStart = null
                            layerDragDelta = null
                            layerSnappedX = false
                            layerSnappedY = false
                            if (delta != null && ctx != null) {
                                val stepX = delta.x.roundToInt()
                                val stepY = delta.y.roundToInt()
                                if (stepX != 0 || stepY != 0) {
                                    val existing = cur.parameters["layer.translate"]?.let(::parseCraftParameters)
                                        ?.let { photoLayerTranslation(ctx, it) }
                                        ?: PhotoCraftLayerTranslation(0, 0)
                                    val nextX = (existing.dx + stepX).coerceIn(-10_000, 10_000)
                                    val nextY = (existing.dy + stepY).coerceIn(-10_000, 10_000)
                                    // Hold exact visual shift until the updated Rust frame replaces cur.image (zero flash/snap-back).
                                    pendingLayerShift = Offset((nextX - existing.dx).toFloat(), (nextY - existing.dy).toFloat()) to cur.image
                                    photoLayerTranslateParameters(ctx, PhotoCraftLayerTranslation(nextX, nextY))?.let {
                                        latestOnAction(CraftAction.Parameters("layer.translate", it.toString()))
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            dragAborted = true
                            layerDragStart = null
                            layerDragDelta = null
                            layerSnappedX = false
                            layerSnappedY = false
                        },
                    ) { change, dragAmount ->
                        if (latestPinchActive) {
                            dragAborted = true
                            layerDragStart = null
                            layerDragDelta = null
                            layerSnappedX = false
                            layerSnappedY = false
                            return@detectDragGestures
                        }
                        val cur = latestState
                        if (!dragAborted && cur.width > 0 && cur.height > 0 && viewport.width > 0 && viewport.height > 0) {
                            val fitScale = min(viewport.width.toFloat() / cur.width, viewport.height.toFloat() / cur.height)
                                .coerceAtLeast(0.01f)
                            val effScale = fitScale * latestScale
                            val speed = if (latestLayerDragFine) 0.25f else 1f
                            accumDoc = Offset(
                                accumDoc.x + (dragAmount.x / effScale) * speed,
                                accumDoc.y + (dragAmount.y / effScale) * speed,
                            )
                            val ctx = cur.photoLayerTranslateContext
                            val existing = ctx?.let {
                                cur.parameters["layer.translate"]?.let(::parseCraftParameters)
                                    ?.let { parsed -> photoLayerTranslation(it, parsed) }
                            } ?: PhotoCraftLayerTranslation(0, 0)
                            val snap = snapLayerTranslation(
                                rawDx = existing.dx + accumDoc.x.roundToInt(),
                                rawDy = existing.dy + accumDoc.y.roundToInt(),
                                snapEnabled = latestLayerSnap,
                            )
                            if ((snap.snappedX && !layerSnappedX) || (snap.snappedY && !layerSnappedY)) {
                                haptic.hearthTick()
                            }
                            layerSnappedX = snap.snappedX
                            layerSnappedY = snap.snappedY
                            layerDragDelta = Offset(
                                if (snap.snappedX) (snap.dx - existing.dx).toFloat() else accumDoc.x,
                                if (snap.snappedY) (snap.dy - existing.dy).toFloat() else accumDoc.y,
                            )
                        }
                        change.consume()
                    }
                }
            gesture -> Modifier
                .hearthExcludeSystemBackGesture()
                // Unified zero-slop gesture handler: captures exact pixel 0 on touchdown, never loses dots,
                // cleanly aborts on 2-finger pinch-zoom, and avoids Android finger-pressure jitter.
                .pointerInput(id, viewport, state.width, state.height) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.isConsumed) return@awaitEachGesture
                        val startPt = point(down.position) ?: return@awaitEachGesture
                        val pickingSrc = id in sourceTools && latestNeedsSourcePick
                        trace.clear()
                        if (!pickingSrc) {
                            trace.add(StrokeSample(startPt.x, startPt.y, effectivePointerPressure(down)))
                        }
                        down.consume()
                        var aborted = false
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } >= 2) {
                                aborted = true
                                trace.clear()
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null) {
                                aborted = true
                                trace.clear()
                                break
                            }
                            if (change.isConsumed) {
                                aborted = true
                                trace.clear()
                                break
                            }
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            if (!pickingSrc && trace.isNotEmpty()) {
                                val p = effectivePointerPressure(change)
                                if (id in twoPointDragTools) {
                                    photoRectangleEnd(unzoom(change.position), viewport, latestState.width, latestState.height)?.let { pt ->
                                        val s = StrokeSample(pt.x, pt.y, p)
                                        if (trace.size == 1) trace.add(s) else trace[1] = s
                                    }
                                } else if (id !in tapTools) {
                                    point(change.position)?.let { pt ->
                                        val prev = trace.last()
                                        if (trace.size < 2048 && hypot(pt.x - prev.x, pt.y - prev.y) >= 1.2f) {
                                            trace.add(StrokeSample(pt.x, pt.y, p))
                                        }
                                    }
                                }
                            }
                            change.consume()
                        }
                        if (!aborted) {
                            if (pickingSrc) {
                                pickSourceAt(startPt)
                            } else if (trace.isNotEmpty()) {
                                val finished = trace.toList()
                                trace.clear()
                                send(finished)
                            }
                        } else {
                            trace.clear()
                        }
                    }
                }
            textInteractive -> Modifier
                .hearthExcludeSystemBackGesture()
                .pointerInput(viewport, state.width, state.height) {
                    detectDragGestures(
                        onDragStart = { at -> clampedPoint(at)?.let { liveTextPos = it } },
                        onDragEnd = {
                            liveTextPos?.let(::commitTextPos)
                            liveTextPos = null
                        },
                        onDragCancel = { liveTextPos = null },
                    ) { change, _ ->
                        clampedPoint(change.position)?.let { liveTextPos = it }
                        change.consume()
                    }
                }
                .pointerInput(viewport, state.width, state.height) {
                    detectTapGestures { at ->
                        clampedPoint(at)?.let(::commitTextPos)
                    }
                }
            state.photo && !cropEditor && !comparing && sameAspect -> Modifier
                .pointerInput(state.projectId, viewport) {
                    detectTapGestures(
                        onDoubleTap = { at ->
                            if (latestScale > 1.05f) {
                                canvasScale = 1f
                                canvasPan = Offset.Zero
                            } else {
                                val nextScale = 2.5f
                                val cx = viewport.width / 2f
                                val cy = viewport.height / 2f
                                val maxX = viewport.width * (nextScale - 1f) / 2f
                                val maxY = viewport.height * (nextScale - 1f) / 2f
                                canvasScale = nextScale
                                canvasPan = Offset(
                                    ((cx - at.x) * (nextScale - 1f)).coerceIn(-maxX, maxX),
                                    ((cy - at.y) * (nextScale - 1f)).coerceIn(-maxY, maxY),
                                )
                            }
                        },
                    )
                }
                .pointerInput(state.projectId, viewport) {
                    detectDragGestures { change, dragAmount ->
                        if (latestScale > 1.02f) {
                            val maxX = viewport.width * (latestScale - 1f) / 2f
                            val maxY = viewport.height * (latestScale - 1f) / 2f
                            canvasPan = Offset(
                                (latestPan.x + dragAmount.x).coerceIn(-maxX, maxX),
                                (latestPan.y + dragAmount.y).coerceIn(-maxY, maxY),
                            )
                            change.consume()
                        }
                    }
                }
            else -> Modifier
        }

    // Inset crop stage horizontally and vertically so Free Crop handles never collide with Android back-swipe edges.
    val stagePadding = if (cropEditor) PaddingValues(horizontal = 24.dp, vertical = 14.dp) else PaddingValues(0.dp)

    Box(
        modifier.background(HearthColors.surface2).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize()
                .padding(stagePadding)
                .onSizeChanged { viewport = it }
                .then(zoomPanModifier)
                .then(interactiveModifier),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = activeRenderScale
                    scaleY = activeRenderScale
                    translationX = activeRenderPanX
                    translationY = activeRenderPanY
                },
                contentAlignment = Alignment.Center,
            ) {
            if (compareMode == CraftCompareMode.PAIRED && hasSvgPreview && beforeImage != null && image != null) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        state.text("Original", "الأصل", "原图") to beforeImage,
                        "SVG" to image,
                    ).forEachIndexed { index, (label, bitmap) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                label,
                                style = HearthType.clipLabel,
                                color = if (index == 0) HearthColors.textSecondary else HearthColors.ember,
                            )
                            Image(
                                bitmap, label,
                                Modifier.fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .aspectRatio(bitmap.width.toFloat() / bitmap.height)
                                    .clip(HearthShapes.image)
                                    .hearthTag(if (index == 0) "craft.compare.before" else "craft.preview"),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                }
            } else if (splitInteractive && beforeImage != null && image != null) {
                val docW = if (state.width > 0) state.width else image.width
                val docH = if (state.height > 0) state.height else image.height
                if (state.photo) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawAlphaCheckerboard(image.width, image.height)
                    }
                }
                Image(
                    image,
                    state.title,
                    Modifier.fillMaxSize().hearthTag("craft.preview"),
                    contentScale = ContentScale.Fit,
                )
                Image(
                    beforeImage,
                    null,
                    Modifier.fillMaxSize().drawWithContent {
                        val fitScale = if (docW > 0 && docH > 0) min(size.width / docW, size.height / docH) else 1f
                        val fitW = if (docW > 0 && docH > 0) docW * fitScale else size.width
                        val ox = (size.width - fitW) / 2f
                        val splitX = (ox + fitW * splitFraction).coerceIn(0f, size.width)
                        clipRect(left = 0f, top = 0f, right = splitX, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    },
                    contentScale = ContentScale.Fit,
                )
                Canvas(Modifier.fillMaxSize()) {
                    val fitScale = if (docW > 0 && docH > 0) min(size.width / docW, size.height / docH) else 1f
                    val fitW = if (docW > 0 && docH > 0) docW * fitScale else size.width
                    val fitH = if (docW > 0 && docH > 0) docH * fitScale else size.height
                    val ox = (size.width - fitW) / 2f
                    val oy = (size.height - fitH) / 2f
                    val splitX = (ox + fitW * splitFraction).coerceIn(ox, ox + fitW)
                    val topY = oy
                    val botY = oy + fitH
                    val midY = oy + fitH * 0.5f

                    // Crisp glowing divider line
                    drawLine(
                        Color.Black.copy(alpha = 0.45f),
                        Offset(splitX, topY),
                        Offset(splitX, botY),
                        3.5.dp.toPx(),
                    )
                    drawLine(
                        HearthColors.textPrimary.copy(alpha = 0.94f),
                        Offset(splitX, topY),
                        Offset(splitX, botY),
                        1.5.dp.toPx(),
                    )

                    // Center tactile circular handle with < | > chevrons
                    val handleR = 17.dp.toPx()
                    val center = Offset(splitX, midY)
                    drawCircle(Color.Black.copy(alpha = 0.5f), handleR + 2.dp.toPx(), center)
                    drawCircle(HearthColors.background.copy(alpha = 0.9f), handleR, center)
                    drawCircle(HearthColors.ember, handleR, center, style = Stroke(2.dp.toPx()))
                    val chevW = 4.dp.toPx()
                    val chevH = 5.dp.toPx()
                    val chevGap = 5.5.dp.toPx()
                    val leftChev = Path().apply {
                        moveTo(splitX - chevGap + chevW, midY - chevH)
                        lineTo(splitX - chevGap, midY)
                        lineTo(splitX - chevGap + chevW, midY + chevH)
                    }
                    val rightChev = Path().apply {
                        moveTo(splitX + chevGap - chevW, midY - chevH)
                        lineTo(splitX + chevGap, midY)
                        lineTo(splitX + chevGap - chevW, midY + chevH)
                    }
                    val chevStroke = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    drawPath(leftChev, HearthColors.textPrimary, style = chevStroke)
                    drawPath(rightChev, HearthColors.textPrimary, style = chevStroke)
                }
            } else {
                val shownBitmap =
                    if (perspectiveInteractive) (beforeImage ?: image)
                    else (cropSource ?: craftVisiblePreview(showBefore, beforeImage, image))
                val liveShiftDoc =
                    if (state.photo && !comparing && !cropEditor && state.layers.size == 1 && state.width > 0 && state.height > 0) {
                        layerDragDelta ?: pendingLayerShift?.takeIf { it.second === shownBitmap }?.first
                    } else null
                shownBitmap?.let { bmp ->
                    if (state.photo) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawAlphaCheckerboard(bmp.width, bmp.height)
                        }
                    }
                    val imageMod = if (liveShiftDoc != null && (liveShiftDoc.x != 0f || liveShiftDoc.y != 0f)) {
                        Modifier.fillMaxSize().hearthTag("craft.preview").drawWithContent {
                            val fitScale = min(size.width / state.width, size.height / state.height)
                            val fitW = state.width * fitScale
                            val fitH = state.height * fitScale
                            val ox = (size.width - fitW) / 2f
                            val oy = (size.height - fitH) / 2f
                            clipRect(left = ox, top = oy, right = ox + fitW, bottom = oy + fitH) {
                                translate(left = liveShiftDoc.x * fitScale, top = liveShiftDoc.y * fitScale) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                        }
                    } else {
                        Modifier.fillMaxSize().hearthTag("craft.preview")
                    }
                    Image(
                        bmp,
                        state.title,
                        imageMod,
                        contentScale = ContentScale.Fit,
                    )
                }
                    ?: Text(
                        state.text("Opening preview…", "جارٍ فتح المعاينة…", "正在打开预览…"),
                        color = HearthColors.textSecondary,
                    )
            }
            if (cropSource != null) {
                PhotoCropStage(state, cropGeometry, onAction, Modifier.matchParentSize())
            } else if (!comparing) {
                if (state.photo && guideMode != PhotoCanvasGuideMode.OFF && state.width > 0 && state.height > 0) {
                    Canvas(Modifier.matchParentSize()) {
                        drawPhotoCanvasGuides(guideMode, state.width, state.height)
                    }
                }
                PhotoCraftCommittedSelection(state, state.photoSelectionBounds, state.committedFrameRevision, Modifier.matchParentSize())
                PhotoCraftSelectionOverlay(state, Modifier.matchParentSize())
                PhotoCraftSelectionActionPreview(state, Modifier.matchParentSize())
                if (freeTransformInteractive) {
                    val activeLayerId = state.layers.firstOrNull { it.selected }?.id
                    PhotoTransformBoxOverlay(
                        state = state,
                        values = freeTransformCommitted,
                        enabled = !state.busy,
                        snapEnabled = layerSnapEnabled,
                        onCommit = { next ->
                            onAction(
                                CraftAction.Parameters(
                                    PHOTO_FREE_TRANSFORM,
                                    photoFreeTransformParameters(next, activeLayerId).toString(),
                                ),
                            )
                        },
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }

            // Interactive overlays: Pending anti-flicker strokes/shapes, Symmetry axes, live brush/shape trace,
            // Clone/Heal source crosshair, Free Text anchor, and Layer drag alignment guides.
            val hasOverlay =
                (!comparing && pendingOverlays.isNotEmpty()) ||
                    (gesture && (trace.isNotEmpty() || symmetryMode != "off" || cloneSource != null)) ||
                    (textInteractive && (liveTextPos != null || textValues != null)) ||
                    (layerMoveInteractive && layerDragDelta != null) ||
                    (perspectiveInteractive && (perspectiveLiveQuad ?: perspectiveQuad) != null)
            if (hasOverlay && state.width > 0 && state.height > 0) {
                val strokeHex = (parsedParams?.get("color") as? JsonPrimitive)?.takeIf { it.isString }?.content
                val isErase = (parsedParams?.get("erase") as? JsonPrimitive)?.booleanOrNull == true
                val rawBrushSize = (parsedParams?.get("size") as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 24f
                val rawOpacity = (parsedParams?.get("opacity") as? JsonPrimitive)?.doubleOrNull?.toFloat()
                    ?.let { if (it > 1f) it / 100f else it } ?: 0.9f
                val previewColor = when {
                    isErase || id == "paint.historyBrush" -> HearthColors.textPrimary.copy(alpha = 0.65f)
                    id in photoRetouchToolIds && id != "paint.colorReplacement" -> HearthColors.ember.copy(alpha = 0.6f)
                    else -> (parseHexColorOrNull(strokeHex) ?: HearthColors.ember).copy(alpha = rawOpacity.coerceIn(0.25f, 0.92f))
                }
                Canvas(Modifier.fillMaxSize()) {
                    val scale = min(size.width / state.width, size.height / state.height)
                    val ox = (size.width - state.width * scale) / 2f
                    val oy = (size.height - state.height * scale) / 2f
                    val imgW = state.width * scale
                    val imgH = state.height * scale
                    fun sx(ix: Float) = ox + ix * scale
                    fun sy(iy: Float) = oy + iy * scale

                    fun drawBrushPoints(pts: List<StrokeSample>, col: Color, sizeDocPx: Float, sym: String) {
                        if (pts.isEmpty()) return
                        val strokePx = (sizeDocPx * scale).coerceAtLeast(2.dp.toPx())
                        if (pts.size == 1) {
                            val c = Offset(sx(pts.first().x), sy(pts.first().y))
                            drawCircle(col, strokePx * 0.5f, c)
                            if (sym != "off") {
                                mirrorImagePoint(pts.first().offset, state.width.toFloat(), state.height.toFloat(), sym).forEach { mp ->
                                    drawCircle(col, strokePx * 0.5f, Offset(sx(mp.x), sy(mp.y)))
                                }
                            }
                            return
                        }
                        val style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val screenPts = pts.map { Offset(sx(it.x), sy(it.y)) }
                        drawPath(buildSmoothStrokePath(screenPts), col, style = style)
                        if (sym != "off") {
                            val mirrorCount = mirrorImagePoint(pts.first().offset, state.width.toFloat(), state.height.toFloat(), sym).size
                            for (m in 0 until mirrorCount) {
                                val mPts = pts.map { smp ->
                                    val pm = mirrorImagePoint(smp.offset, state.width.toFloat(), state.height.toFloat(), sym)[m]
                                    Offset(sx(pm.x), sy(pm.y))
                                }
                                drawPath(buildSmoothStrokePath(mPts), col, style = style)
                            }
                        }
                    }

                    // 0. Pending overlays waiting for Rust preview render (prevents lift flicker!)
                    if (!comparing) {
                        pendingOverlays.forEach { pending ->
                            when (pending) {
                                is PendingCanvasOverlay.Brush ->
                                    drawBrushPoints(pending.points, pending.color, pending.sizeDocPx, pending.symmetryMode)
                                is PendingCanvasOverlay.Shape ->
                                    drawLiveShapePreview(
                                        a = Offset(sx(pending.a.x), sy(pending.a.y)),
                                        b = Offset(sx(pending.b.x), sy(pending.b.y)),
                                        kind = pending.kind,
                                        fillColor = pending.fillColor,
                                        strokeColor = pending.strokeColor,
                                        strokeWidthPx = pending.strokeWidthDocPx * scale,
                                        radiiPx = pending.radiiDocPx * scale,
                                        sides = pending.sides,
                                        starRatio = pending.starRatio,
                                    )
                            }
                        }
                    }

                    // 1. Live Painting Symmetry guide axis
                    if (gesture && symmetryMode != "off") {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                        val guideColor = HearthColors.ember.copy(alpha = 0.75f)
                        val wPx = 1.5.dp.toPx()
                        when (symmetryMode) {
                            "vertical" -> drawLine(guideColor, Offset(ox + imgW / 2f, oy), Offset(ox + imgW / 2f, oy + imgH), wPx, pathEffect = dash)
                            "horizontal" -> drawLine(guideColor, Offset(ox, oy + imgH / 2f), Offset(ox + imgW, oy + imgH / 2f), wPx, pathEffect = dash)
                            "dual" -> {
                                drawLine(guideColor, Offset(ox + imgW / 2f, oy), Offset(ox + imgW / 2f, oy + imgH), wPx, pathEffect = dash)
                                drawLine(guideColor, Offset(ox, oy + imgH / 2f), Offset(ox + imgW, oy + imgH / 2f), wPx, pathEffect = dash)
                            }
                            "diagonal" -> drawLine(guideColor, Offset(ox, oy), Offset(ox + imgW, oy + imgH), wPx, pathEffect = dash)
                        }
                    }

                    // 2. Live active drag/tap overlays: Shapes, Object/Rect marquee, Lasso/Path, Liquify, or Brush strokes
                    if (trace.isNotEmpty()) {
                        when {
                            id == "shape.create" && trace.size > 1 -> {
                                val a = Offset(sx(trace.first().x), sy(trace.first().y))
                                val b = Offset(sx(trace.last().x), sy(trace.last().y))
                                val shapeKind = (parsedParams?.get("kind") as? JsonPrimitive)?.content ?: "roundedRect"
                                val fillC = (parsedParams?.get("fill") as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::parseHexColorOrNull)
                                val strokeWDoc = ((parsedParams?.get("strokeWidth") as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat()
                                val weightDoc = ((parsedParams?.get("weight") as? JsonPrimitive)?.doubleOrNull ?: 8.0).toFloat()
                                val strokeC = (parsedParams?.get("strokeColor") as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::parseHexColorOrNull)
                                val radiiDoc = ((parsedParams?.get("radii") as? JsonPrimitive)?.doubleOrNull ?: 28.0).toFloat()
                                val sidesVal = ((parsedParams?.get("sides") as? JsonPrimitive)?.doubleOrNull ?: 5.0).roundToInt()
                                val starRatioVal = ((parsedParams?.get("starRatio") as? JsonPrimitive)?.doubleOrNull ?: 0.48).toFloat()
                                drawLiveShapePreview(
                                    a = a,
                                    b = b,
                                    kind = shapeKind,
                                    fillColor = fillC,
                                    strokeColor = if (strokeWDoc >= 1f || fillC == null) (strokeC ?: HearthColors.ember) else null,
                                    strokeWidthPx = max(strokeWDoc, if (shapeKind in setOf("line", "arrow")) weightDoc else 0f) * scale,
                                    radiiPx = radiiDoc * scale,
                                    sides = sidesVal,
                                    starRatio = starRatioVal,
                                )
                            }
                            (id == "select.object" || id == "select.rect") && trace.size > 1 -> {
                                val a = Offset(sx(trace.first().x), sy(trace.first().y))
                                val b = Offset(sx(trace.last().x), sy(trace.last().y))
                                val tl = Offset(min(a.x, b.x), min(a.y, b.y))
                                val sz = Size(abs(b.x - a.x).coerceAtLeast(2f), abs(b.y - a.y).coerceAtLeast(2f))
                                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                                val isEllipse = id == "select.rect" && (parsedParams?.get("ellipse") as? JsonPrimitive)?.booleanOrNull == true
                                if (isEllipse) {
                                    drawOval(HearthColors.ember, tl, sz, style = Stroke(2.dp.toPx(), pathEffect = dash))
                                } else {
                                    drawRect(HearthColors.ember, tl, sz, style = Stroke(2.dp.toPx(), pathEffect = dash))
                                }
                            }
                            id == PHOTO_OUTLINE_FILL && trace.size >= 3 -> {
                                val shape = Path().apply {
                                    moveTo(sx(trace.first().x), sy(trace.first().y))
                                    trace.drop(1).forEach { lineTo(sx(it.x), sy(it.y)) }
                                    close()
                                }
                                val tint = parseHexColorOrNull(strokeHex ?: "#ff6b35") ?: HearthColors.ember
                                drawPath(shape, tint.copy(alpha = 0.35f))
                                drawPath(shape, tint, style = Stroke(1.dp.toPx()))
                            }
                            id == PHOTO_ADJUSTMENT_BRUSH -> {
                                val size = (parsedParams?.get("size") as? JsonPrimitive)?.floatOrNull ?: 80f
                                val subtract = (parsedParams?.get("subtract") as? JsonPrimitive)?.booleanOrNull == true
                                drawBrushPoints(trace, (if (subtract) Color.Red else HearthColors.ember).copy(alpha = 0.45f), size, "off")
                            }
                            id == PHOTO_SELECTION_BRUSH && trace.isNotEmpty() -> {
                                val brush = photoSelectionBrushSettings(state.parameters[id])
                                val diameter = (brush.size * scale).coerceAtLeast(1f)
                                val points = trace.map { Offset(sx(it.x), sy(it.y)) }
                                val tint = if (brush.subtract) Color.Red else HearthColors.ember
                                val ink = tint.copy(alpha = brush.opacity * 0.005f)
                                if (points.size == 1) drawCircle(ink, diameter / 2f, points.last())
                                else drawPath(buildSmoothStrokePath(points), ink,
                                    style = Stroke(diameter, cap = StrokeCap.Round, join = StrokeJoin.Round))
                                drawCircle(tint, diameter / 2f, points.last(), style = Stroke(1.dp.toPx()))
                            }
                            id in freehandPathTools && trace.size > 1 -> {
                                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
                                val screenPts = trace.map { Offset(sx(it.x), sy(it.y)) }
                                drawPath(
                                    buildSmoothStrokePath(screenPts),
                                    HearthColors.ember,
                                    style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash),
                                )
                            }
                            id == LIQUIFY_TOOL -> {
                                val liqSize = ((parsedParams?.get("size") as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 140f) * scale * 0.5f
                                val cur = Offset(sx(trace.last().x), sy(trace.last().y))
                                if (trace.size > 1) {
                                    val screenPts = trace.map { Offset(sx(it.x), sy(it.y)) }
                                    drawPath(buildSmoothStrokePath(screenPts), HearthColors.ember.copy(alpha = 0.7f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                                }
                                drawCircle(HearthColors.ember.copy(alpha = 0.2f), liqSize.coerceIn(12.dp.toPx(), 120.dp.toPx()), cur)
                                drawCircle(HearthColors.ember, liqSize.coerceIn(12.dp.toPx(), 120.dp.toPx()), cur, style = Stroke(1.8.dp.toPx()))
                            }
                            id == "paint.gradient" && trace.size > 1 -> {
                                val a = Offset(sx(trace.first().x), sy(trace.first().y))
                                val b = Offset(sx(trace.last().x), sy(trace.last().y))
                                drawLine(HearthColors.ember, a, b, 2.dp.toPx(), cap = StrokeCap.Round)
                                drawCircle(HearthColors.textPrimary, 5.dp.toPx(), a)
                                drawCircle(HearthColors.ember, 5.dp.toPx(), b)
                            }
                            id in strokeTools -> {
                                drawBrushPoints(trace, previewColor, rawBrushSize, symmetryMode)
                            }
                        }
                    }

                    // 3. Clone Stamp / Healing Brush source crosshair (tracks delta live while dragging!)
                    if (cloneSource != null) {
                        val delta = if (trace.size >= 2) trace.last().offset - trace.first().offset else Offset.Zero
                        val cx = sx((cloneSource.x + delta.x).coerceIn(0f, state.width.toFloat()))
                        val cy = sy((cloneSource.y + delta.y).coerceIn(0f, state.height.toFloat()))
                        val r = 11.dp.toPx()
                        drawCircle(HearthColors.background.copy(alpha = 0.7f), r, Offset(cx, cy), style = Stroke(3.dp.toPx()))
                        drawCircle(HearthColors.ember, r, Offset(cx, cy), style = Stroke(1.8.dp.toPx()))
                        drawLine(HearthColors.textPrimary, Offset(cx - r * 1.4f, cy), Offset(cx + r * 1.4f, cy), 1.5.dp.toPx())
                        drawLine(HearthColors.textPrimary, Offset(cx, cy - r * 1.4f), Offset(cx, cy + r * 1.4f), 1.5.dp.toPx())
                    }

                    // 4. Free Text draggable anchor handle
                    if (textInteractive) {
                        val anchor = liveTextPos ?: textValues?.let { Offset(it.x, it.y) }
                        if (anchor != null) {
                            val ax = sx(anchor.x)
                            val ay = sy(anchor.y)
                            val r = 9.dp.toPx()
                            if (liveTextPos != null) {
                                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                                drawLine(HearthColors.ember.copy(alpha = 0.55f), Offset(ax, oy), Offset(ax, oy + imgH), 1.dp.toPx(), pathEffect = dash)
                                drawLine(HearthColors.ember.copy(alpha = 0.55f), Offset(ox, ay), Offset(ox + imgW, ay), 1.dp.toPx(), pathEffect = dash)
                            }
                            drawCircle(HearthColors.background.copy(alpha = 0.8f), r + 1.5.dp.toPx(), Offset(ax, ay))
                            drawCircle(HearthColors.ember, r, Offset(ax, ay), style = Stroke(2.dp.toPx()))
                            drawCircle(HearthColors.textPrimary, 3.dp.toPx(), Offset(ax, ay))
                        }
                    }

                    // 5. On-canvas Layer Drag center alignment guides & live displacement vector
                    val dragDelta = layerDragDelta
                    val dragOrigin = layerDragStart
                    if (layerMoveInteractive && dragDelta != null && dragOrigin != null) {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                        val snapCyan = Color(0xFF4DD6E8)
                        val guideColor = HearthColors.ember.copy(alpha = 0.55f)
                        drawLine(
                            if (layerSnappedX) snapCyan else guideColor,
                            Offset(ox + imgW / 2f, oy),
                            Offset(ox + imgW / 2f, oy + imgH),
                            if (layerSnappedX) 2.dp.toPx() else 1.dp.toPx(),
                            pathEffect = if (layerSnappedX) null else dash,
                        )
                        drawLine(
                            if (layerSnappedY) snapCyan else guideColor,
                            Offset(ox, oy + imgH / 2f),
                            Offset(ox + imgW, oy + imgH / 2f),
                            if (layerSnappedY) 2.dp.toPx() else 1.dp.toPx(),
                            pathEffect = if (layerSnappedY) null else dash,
                        )
                        val p0 = Offset(sx(dragOrigin.x), sy(dragOrigin.y))
                        val p1 = Offset(sx((dragOrigin.x + dragDelta.x).coerceIn(0f, state.width.toFloat())), sy((dragOrigin.y + dragDelta.y).coerceIn(0f, state.height.toFloat())))
                        drawLine(if (layerSnappedX || layerSnappedY) snapCyan else HearthColors.ember, p0, p1, 2.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(if (layerSnappedX || layerSnappedY) snapCyan else HearthColors.ember, 5.dp.toPx(), p1)
                    }

                    // 6. Interactive 4-Corner Perspective Crop quad, 3x3 perspective grid, and draggable corner pins
                    val pQuad = perspectiveLiveQuad ?: perspectiveQuad
                    if (perspectiveInteractive && pQuad != null) {
                        val pts = pQuad.corners.map { Offset(sx(it.x), sy(it.y)) }
                        val quadPath = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            lineTo(pts[1].x, pts[1].y)
                            lineTo(pts[2].x, pts[2].y)
                            lineTo(pts[3].x, pts[3].y)
                            close()
                        }
                        // Subtle 3x3 grid inside quad
                        fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                        val gridColor = Color.White.copy(alpha = 0.45f)
                        listOf(1f / 3f, 2f / 3f).forEach { t ->
                            drawLine(gridColor, lerp(pts[0], pts[1], t), lerp(pts[3], pts[2], t), 1.dp.toPx())
                            drawLine(gridColor, lerp(pts[0], pts[3], t), lerp(pts[1], pts[2], t), 1.dp.toPx())
                        }
                        // Crisp dark halo + ember border
                        drawPath(quadPath, Color.Black.copy(alpha = 0.55f), style = Stroke(3.5.dp.toPx(), join = StrokeJoin.Round))
                        drawPath(quadPath, HearthColors.ember, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                        val pinR = 11.dp.toPx()
                        pts.forEachIndexed { idx, p ->
                            val active = perspectiveActiveCorner == idx
                            val r = if (active) pinR * 1.25f else pinR
                            drawCircle(Color.Black.copy(alpha = 0.55f), r + 2.dp.toPx(), p)
                            drawCircle(HearthColors.background.copy(alpha = 0.92f), r, p)
                            drawCircle(if (active) Color.White else HearthColors.ember, r, p, style = Stroke(2.2.dp.toPx()))
                            drawCircle(HearthColors.ember, 3.5.dp.toPx(), p)
                        }
                    }
                }
            }
            }
        }

        if ((videoPositionClip != null || state.videoTitleDraft != null) && !comparing && image != null && !state.photo) {
            CraftVideoPositionMonitor(state, videoPositionClip, viewport, image.width, image.height, onAction)
        }
        val badgeText =
            if (compareMode == CraftCompareMode.PAIRED) null
            else if (!state.photo && !state.timelineSeekReady && !state.previewBusy && !state.playing &&
                state.draftCount == 0 && image != null)
                state.text("Previous frame · preview unavailable", "الإطار السابق · المعاينة غير متاحة", "上一帧 · 预览不可用")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_TRIM_COMMAND in state.stagedTools)
                if (showBefore) state.text("Old clip edge", "حافة المقطع السابقة", "旧剪辑边缘")
                else state.text("New clip edge", "حافة المقطع الجديدة", "新剪辑边缘")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_TRANSITION_COMMAND in state.stagedTools)
                state.text("Transition review", "مراجعة الانتقال", "转场预览")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_FRAME_HOLD_COMMAND in state.stagedTools)
                state.text("Frame hold", "تجميد الإطار", "定格")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_SLIP_COMMAND in state.stagedTools)
                state.text("Slip", "إزاحة المصدر", "滑移")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_ROLL_COMMAND in state.stagedTools)
                state.text("Roll cut", "تحريك القطع", "滚动剪切点")
            else if (!state.photo && state.draftBeforeImage != null && state.videoDuplicateDraft)
                state.text("Duplicate", "نسخة", "复制")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_MOVE_COMMAND in state.stagedTools)
                state.text("Move", "نقل", "移动")
            else if (!state.photo && (CRAFT_CLIP_GAIN_COMMAND in state.stagedTools ||
                    CRAFT_AUDIO_TRACK_COMMAND in state.stagedTools || CRAFT_AUDIO_FADE_COMMAND in state.stagedTools))
                state.text("Audio preview", "معاينة الصوت", "音频预览")
            else if (!state.photo && state.draftBeforeImage != null && state.videoCropDraft != null)
                state.text("Crop preview", "معاينة القص", "裁剪预览")
            else if (!state.photo && state.draftBeforeImage != null && state.videoGradeDraft != null)
                state.text("Color preview", "معاينة الألوان", "色彩预览")
            else if (!state.photo && state.draftBeforeImage != null && state.videoTitleDraft != null)
                state.text("Title preview", "معاينة العنوان", "标题预览")
            else if (!state.photo && state.draftBeforeImage != null && CRAFT_VIDEO_FLIP_COMMAND in state.stagedTools)
                state.text("Flip preview", "معاينة العكس", "翻转预览")
            else if (splitCompare)
                if (hasSvgPreview) state.text("Original / Vector · drag", "الأصل / متجه · اسحب", "原图 / 矢量 · 拖动")
                else state.text("Before / After · drag", "قبل / بعد · اسحب", "对比 · 拖动")
            else if (state.photo && showBefore)
                if (hasSvgPreview) state.text("Original", "الأصل", "原图")
                else state.text("Before", "قبل", "之前")
            else if (cropSource != null)
                null
            else if (state.photo && state.draftCount > 0 && !state.previewReady && !state.previewBusy)
                state.text("Last frame", "آخر صورة", "上次图像")
            else if (state.photo && state.draftCount > 0)
                null
            else if (state.width > 0 && state.height > 0) "${state.width} × ${state.height}"
            else null
        if (splitInteractive) {
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val leftLabel =
                if (hasSvgPreview) state.text("Original", "الأصل", "原图")
                else state.text("Before", "قبل", "之前")
            val rightLabel =
                if (hasSvgPreview) state.text("Vector", "متجه", "矢量")
                else state.text("After", "بعد", "之后")
            AnimatedVisibility(
                visible = splitFraction > 0.14f && !(state.previewBusy && isRtl),
                modifier = Modifier.align(AbsoluteAlignment.TopLeft).padding(10.dp),
                enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)),
                exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
            ) {
                Text(
                    leftLabel,
                    Modifier.background(HearthColors.background.copy(alpha = .78f), HearthShapes.pill)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .hearthTag("craft.compare.before"),
                    style = HearthType.clipLabel,
                    color = HearthColors.textPrimary,
                )
            }
            AnimatedVisibility(
                visible = splitFraction < 0.86f && !(state.previewBusy && !isRtl),
                modifier = Modifier.align(AbsoluteAlignment.TopRight).padding(10.dp),
                enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)),
                exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)),
            ) {
                Text(
                    rightLabel,
                    Modifier.background(HearthColors.background.copy(alpha = .78f), HearthShapes.pill)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .hearthTag("craft.compare.after"),
                    style = HearthType.clipLabel,
                    color = HearthColors.ember,
                )
            }
        }
        if (badgeText != null) {
            val isDimsBadge = state.photo && onOpenDocumentInfo != null &&
                state.width > 0 && state.height > 0 && badgeText == "${state.width} × ${state.height}"
            val badgeMod = Modifier.align(Alignment.BottomStart)
                .padding(10.dp)
                .clip(HearthShapes.pill)
                .background(HearthColors.background.copy(alpha = .76f), HearthShapes.pill)
                .then(
                    if (isDimsBadge) {
                        Modifier.clickable(enabled = !state.busy, role = Role.Button) {
                            haptic.hearthTick()
                            onOpenDocumentInfo.invoke()
                        }.hearthTag("craft.preview.info")
                    } else Modifier,
                )
                .padding(horizontal = 9.dp, vertical = 4.dp)
            Text(
                if (isDimsBadge) "$badgeText · ⓘ" else badgeText,
                badgeMod,
                style = HearthType.clipLabel,
                color = HearthColors.textPrimary,
            )
        }
        AnimatedVisibility(
            visible = state.previewBusy,
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)) + scaleIn(hearthSnappySpring(), initialScale = 0.85f),
            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.85f),
        ) {
            Text(
                state.text("Updating…", "جارٍ التحديث…", "正在更新…"),
                Modifier.background(HearthColors.background.copy(alpha = .82f), HearthShapes.pill)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = HearthType.clipLabel,
                color = HearthColors.ember,
            )
        }
        AnimatedVisibility(
            visible = canCompare,
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
            enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + scaleIn(hearthSnappySpring(), initialScale = 0.8f),
            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.8f),
        ) {
            val canSplit = beforeImage != null && image != null && !cropEditor
            HearthIconButton(
                HearthIconName.Compare,
                when (compareMode) {
                    CraftCompareMode.OFF -> if (hasSvgPreview) state.text("Side by side", "جنبًا إلى جنب", "并排显示")
                        else state.text("Split compare", "مقارنة منقسمة", "分屏对比")
                    CraftCompareMode.PAIRED -> state.text("Split compare", "مقارنة منقسمة", "分屏对比")
                    CraftCompareMode.SPLIT ->
                        if (hasSvgPreview) state.text("Full original", "الأصل بالكامل", "完整原图")
                        else state.text("Full before", "قبل التعديل", "完整原图")
                    CraftCompareMode.BEFORE ->
                        if (hasSvgPreview) state.text("Show vector", "عرض المتجه", "显示矢量")
                        else state.text("Show preview", "عرض المعاينة", "显示预览")
                },
                {
                    compareMode = when (compareMode) {
                        CraftCompareMode.OFF -> if (canSplit && hasSvgPreview) CraftCompareMode.PAIRED
                            else if (canSplit) CraftCompareMode.SPLIT else CraftCompareMode.BEFORE
                        CraftCompareMode.PAIRED -> if (canSplit) CraftCompareMode.SPLIT else CraftCompareMode.BEFORE
                        CraftCompareMode.SPLIT -> CraftCompareMode.BEFORE
                        CraftCompareMode.BEFORE -> CraftCompareMode.OFF
                    }
                },
                selected = comparing,
            )
        }
        val hintText = when {
            splitInteractive -> null
            eyedropperInteractive -> state.text("Tap photo to pick color", "اضغط على الصورة لالتقاط اللون", "点按照片吸取颜色")
            perspectiveInteractive -> state.text("Drag 4 corner pins", "اسحب دبابيس الزوايا الأربع", "拖动四个角点")
            layerMoveInteractive && layerDragDelta != null -> {
                val base = state.photoLayerTranslateContext?.let { ctx ->
                    state.parameters["layer.translate"]?.let(::parseCraftParameters)?.let { photoLayerTranslation(ctx, it) }
                } ?: PhotoCraftLayerTranslation(0, 0)
                val totalX = (base.dx + layerDragDelta!!.x.roundToInt()).coerceIn(-10_000, 10_000)
                val totalY = (base.dy + layerDragDelta!!.y.roundToInt()).coerceIn(-10_000, 10_000)
                val sx = if (totalX >= 0) "+$totalX" else "$totalX"
                val sy = if (totalY >= 0) "+$totalY" else "$totalY"
                state.text("X $sx · Y $sy px", "X $sx · Y $sy بكسل", "X $sx · Y $sy px")
            }
            layerMoveInteractive -> state.text("Drag with 1 finger · Pinch to zoom", "اسحب بإصبع واحد · قرّب بإصبعين", "单指拖动 · 双指缩放")
            gesture && needsSourcePick -> state.text("Tap photo to set source point", "اضغط لتحديد نقطة المصدر", "点按照片设置源点")
            gesture && id == "shape.create" -> state.text("Drag on photo to place shape", "اسحب على الصورة لوضع الشكل", "拖动放置形状")
            gesture && id in tapTools -> state.text("Tap on the photo", "اضغط على الصورة", "点按照片")
            gesture -> state.text("Draw on the photo", "ارسم على الصورة", "在照片上绘制")
            textInteractive -> state.text("Drag to place text", "اسحب لوضع النص", "拖动放置文字")
            wantsGesture && "type.create" in state.stagedTools -> state.text("Apply or cancel text first", "طبّق النص أو ألغِه أولاً", "请先应用或取消文字")
            wantsGesture && "layer.setProps" in state.stagedTools -> state.text("Apply or cancel layer edits first", "طبّق تعديلات الطبقة أولاً", "请先应用或取消图层更改")
            wantsGesture && "paint.gradient" in state.stagedTools && id != "paint.gradient" -> state.text("Apply or cancel gradient first", "طبّق التدرج أولاً", "请先应用或取消渐变")
            wantsGesture && "edit.fill" in state.stagedTools -> state.text("Apply or cancel fill first", "طبّق التعبئة أولاً", "请先应用或取消填充")
            wantsGesture && !state.canvasGeometryStable -> state.text("Apply or cancel crop first", "طبّق القص أولاً", "请先应用或取消裁剪")
            else -> null
        }
        val hasActiveSelection = state.photo && !cropEditor && !comparing &&
            state.panel != CraftPanel.SELECT &&
            "select.deselect" !in state.stagedTools &&
            (state.photoSelectionBounds != null ||
                state.photoSelectionContext?.hasSelection == true ||
                state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" })
        Row(
            Modifier.align(Alignment.TopStart).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (layerMoveInteractive) {
                Text(
                    if (layerDragFine) state.text("¼× Fine", "¼× دقيق", "¼× 微调")
                    else state.text("1× Drag", "1× سحب", "1× 拖动"),
                    Modifier.clip(HearthShapes.pill)
                        .background(
                            if (layerDragFine) HearthColors.ember else HearthColors.background.copy(alpha = .82f),
                            HearthShapes.pill,
                        )
                        .clickable(role = Role.Button) {
                            haptic.hearthTick()
                            layerDragFine = !layerDragFine
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .hearthTag("craft.layer.drag_speed"),
                    style = HearthType.clipLabel,
                    color = if (layerDragFine) HearthColors.background else HearthColors.ember,
                )
            }
            if (perspectiveToolActive && PHOTO_PERSPECTIVE_CROP in state.stagedTools) {
                Text(
                    if (perspectiveEditPins) state.text("Preview crop", "معاينة النتيجة", "预览裁剪")
                    else state.text("Adjust 4 pins", "تعديل الزوايا", "调整四角"),
                    Modifier.clip(HearthShapes.pill)
                        .background(HearthColors.ember, HearthShapes.pill)
                        .clickable(enabled = !state.busy, role = Role.Button) {
                            haptic.hearthTick()
                            perspectiveEditPins = !perspectiveEditPins
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .hearthTag("craft.perspective.toggle_pins"),
                    style = HearthType.clipLabel,
                    color = HearthColors.background,
                )
            }
            if (hasActiveSelection) {
                Text(
                    state.text("Selection active · Clear ✕", "تحديد نشط · إلغاء ✕", "选区激活 · 清除 ✕"),
                    Modifier.clip(HearthShapes.pill)
                        .background(HearthColors.ember, HearthShapes.pill)
                        .clickable(enabled = !state.busy, role = Role.Button) {
                            onAction(CraftAction.ClearSelection)
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .hearthTag("craft.selection.clear"),
                    style = HearthType.clipLabel,
                    color = HearthColors.background,
                )
            }
            if (layerMoveInteractive || freeTransformInteractive) {
                Text(
                    if (layerSnapEnabled) state.text("Snap ON", "التقاط مفعل", "吸附 开")
                    else state.text("Snap OFF", "التقاط متوقف", "吸附 关"),
                    Modifier.clip(HearthShapes.pill)
                        .background(
                            if (layerSnapEnabled) Color(0xFF4DD6E8).copy(alpha = 0.20f)
                            else HearthColors.background.copy(alpha = .82f),
                            HearthShapes.pill,
                        )
                        .clickable(role = Role.Button) {
                            haptic.hearthTick()
                            layerSnapEnabled = !layerSnapEnabled
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .hearthTag("craft.layer.snap_toggle"),
                    style = HearthType.clipLabel,
                    color = if (layerSnapEnabled) Color(0xFF4DD6E8) else HearthColors.textSecondary,
                )
            }
            if (state.photo && !cropEditor && !comparing && !splitInteractive && !layerMoveInteractive && !freeTransformInteractive && onCycleGuideMode != null) {
                PhotoCanvasGuidePill(
                    state = state,
                    mode = guideMode,
                    onCycleMode = onCycleGuideMode,
                )
            }
            if (state.photo && !cropEditor && !comparing && !splitInteractive && sameAspect) {
                PhotoZoomPresetPill(
                    state = state,
                    currentScale = canvasScale,
                    onSelectScale = { nextScale ->
                        canvasScale = nextScale
                        if (nextScale <= 1.01f) canvasPan = Offset.Zero
                    },
                    onResetZoom = {
                        canvasScale = 1f
                        canvasPan = Offset.Zero
                    },
                )
            } else if (canvasScale > 1.02f) {
                val zoomLabel = "${((canvasScale * 10f).roundToInt() / 10f)}× · " +
                    state.text("Reset", "إعادة", "重置")
                Text(
                    zoomLabel,
                    Modifier.clip(HearthShapes.pill)
                        .background(HearthColors.background.copy(alpha = .82f), HearthShapes.pill)
                        .clickable(role = Role.Button) {
                            canvasScale = 1f
                            canvasPan = Offset.Zero
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .hearthTag("craft.zoom.reset"),
                    style = HearthType.clipLabel,
                    color = HearthColors.ember,
                )
            }
            if (hintText != null && !state.previewBusy) {
                Text(
                    hintText,
                    Modifier.background(HearthColors.background.copy(alpha = .78f), HearthShapes.pill)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    style = HearthType.clipLabel,
                    color = if (eyedropperInteractive || layerMoveInteractive || needsSourcePick || (!gesture && !textInteractive)) HearthColors.ember else HearthColors.textPrimary,
                )
            }
        }
    }
}
