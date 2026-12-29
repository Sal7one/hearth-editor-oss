package dev.hearth.feature.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import dev.hearth.core.ui.HearthColors
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.PhotoLayers
import dev.hearth.editor.core.PhotoStrokeMode
import dev.hearth.editor.core.PhotoStrokeTarget
import dev.hearth.editor.core.photoLayers
import kotlin.math.roundToInt

/** Maps the fitted, centred photo between overlay pixels and base-photo pixels. */
internal class PhotoFit(canvas: IntSize, val imageWidth: Int, val imageHeight: Int) {
    val scale: Float =
        if (canvas.width <= 0 || canvas.height <= 0 || imageWidth <= 0 || imageHeight <= 0) 0f
        else minOf(canvas.width / imageWidth.toFloat(), canvas.height / imageHeight.toFloat())
    val left: Float = (canvas.width - imageWidth * scale) / 2f
    val top: Float = (canvas.height - imageHeight * scale) / 2f

    fun toImage(point: Offset): Pair<Float, Float> =
        ((point.x - left) / scale) to ((point.y - top) / scale)

    fun toCanvas(x: Float, y: Float): Offset = Offset(left + x * scale, top + y * scale)
}

/**
 * Canvas gestures only form a temporary command. Move renders live while dragging; a bounded stroke
 * is drawn while the finger is down and evaluated on release. Apply saves either gesture.
 */
@Composable
internal fun PhotoLayerCanvasOverlay(
    state: PhotoState,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val fit = PhotoFit(size, state.width, state.height)
    val latestState by rememberUpdatedState(state)
    val latestSession by rememberUpdatedState(session)
    val latestAction by rememberUpdatedState(onAction)
    var moveDelta by remember { mutableStateOf<Offset?>(null) }
    var moveStart by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val stroke = remember { mutableStateListOf<Pair<Float, Float>>() }
    val layer = session.selected
    val box = layer?.let { boxOf(state, it) }
    val target = layer?.let { strokeTarget(it, session.maskEditing) }
    val active =
        !state.busy &&
            fit.scale > 0f &&
            layer != null &&
            session.baseLayer != null &&
            session.draftKind != LayerDraftKind.STROKE
    val description =
        when (session.tool) {
            LayerTool.MOVE ->
                state.text(
                    "Drag to move the selected layer",
                    "اسحب لتحريك الطبقة المحددة",
                    "拖动以移动所选图层",
                )
            LayerTool.BRUSH,
            LayerTool.ERASE -> state.text("Draw on the photo", "ارسم على الصورة", "在照片上绘制")
            LayerTool.SELECT ->
                state.text("Tap a layer to select it", "انقر على طبقة لتحديدها", "点按图层以选中")
            LayerTool.NONE -> ""
        }

    fun commitStroke() {
        val current = latestSession.selected ?: return
        val strokeTarget = strokeTarget(current, latestSession.maskEditing) ?: return
        val mode =
            if (latestSession.tool == LayerTool.ERASE) PhotoStrokeMode.ERASE
            else PhotoStrokeMode.PAINT
        strokeCommand(current, strokeTarget, mode, latestSession.brush, stroke.toList())?.let {
            latestAction(PhotoAction.ChangeLayer(it))
        }
        stroke.clear()
    }

    fun addStrokePoint(point: Offset) {
        val image = PhotoFit(size, latestState.width, latestState.height).toImage(point)
        val spacing = maxOf(1f, latestSession.brush.radiusPx / 4f)
        val last = stroke.lastOrNull()
        if (last != null) {
            val dx = image.first - last.first
            val dy = image.second - last.second
            if (dx * dx + dy * dy < spacing * spacing) return
        }
        // No autosaved chunks: keep one gesture within the existing document's point bound.
        if (stroke.size < PhotoLayers.MAX_STROKE_POINTS) stroke += image
    }

    fun previewMove() {
        val delta = moveDelta ?: return
        val start = moveStart ?: return
        val current = latestSession.selected ?: return
        val scale = PhotoFit(size, latestState.width, latestState.height).scale
        if (scale > 0f)
            moveCommand(
                    current,
                    start.first + (delta.x / scale).roundToInt(),
                    start.second + (delta.y / scale).roundToInt(),
                )
                ?.let { latestAction(PhotoAction.ChangeLayer(it)) }
    }

    val gestures =
        when {
            !active -> Modifier
            session.tool == LayerTool.MOVE && layer?.kind != PhotoLayerKind.PAINT ->
                Modifier.pointerInput(layer?.id, session.tool, state.busy) {
                    detectDragGestures(
                        onDragStart = {
                            moveDelta = Offset.Zero
                            moveStart = latestSession.selected?.let { it.x to it.y }
                        },
                        onDragCancel = {
                            moveDelta = null
                            moveStart = null
                            latestSession.discardPreview()
                        },
                        onDragEnd = {
                            previewMove()
                            moveDelta = null
                            moveStart = null
                        },
                    ) { change, drag ->
                        change.consume()
                        moveDelta = (moveDelta ?: Offset.Zero) + drag
                        previewMove()
                    }
                }
            (session.tool == LayerTool.BRUSH || session.tool == LayerTool.ERASE) &&
                target != null ->
                Modifier.pointerInput(layer?.id, session.tool, session.maskEditing, state.busy) {
                        detectDragGestures(
                            onDragStart = {
                                stroke.clear()
                                addStrokePoint(it)
                            },
                            onDragCancel = { stroke.clear() },
                            onDragEnd = { commitStroke() },
                        ) { change, _ ->
                            change.consume()
                            addStrokePoint(change.position)
                        }
                    }
                    .pointerInput(layer?.id, session.tool, session.maskEditing, state.busy) {
                        detectTapGestures { point ->
                            stroke.clear()
                            addStrokePoint(point)
                            commitStroke()
                        }
                    }
            else -> Modifier
        }
    val selectGesture =
        if (session.tool == LayerTool.SELECT && fit.scale > 0f)
            Modifier.pointerInput(session.tool, state.project) {
                detectTapGestures { point ->
                    val (x, y) =
                        PhotoFit(size, latestState.width, latestState.height).toImage(point)
                    latestState.project
                        .photoLayers()
                        .asReversed()
                        .firstOrNull {
                            it.visible && boxOf(latestState, it)?.contains(x, y) == true
                        }
                        ?.let { latestSession.select(it.id) }
                }
            }
        else Modifier
    Box(
        modifier
            .onSizeChanged { size = it }
            .then(
                if (description.isEmpty()) Modifier
                else Modifier.semantics { contentDescription = description }
            )
            .then(gestures)
            .then(selectGesture)
    ) {
        Canvas(Modifier.matchParentSize()) {
            if (fit.scale <= 0f || layer == null || box == null) return@Canvas
            val shift =
                if (session.draftKind == LayerDraftKind.POSITION) Offset.Zero
                else moveDelta ?: Offset.Zero
            val topLeft = fit.toCanvas(box.x.toFloat(), box.y.toFloat()) + shift
            drawRect(
                HearthColors.ember,
                topLeft,
                Size(box.width * fit.scale, box.height * fit.scale),
                style =
                    Stroke(
                        width = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
                    ),
            )
            if (stroke.isNotEmpty()) {
                val path = Path()
                stroke.forEachIndexed { index, (x, y) ->
                    val point = fit.toCanvas(x, y)
                    if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                if (stroke.size == 1) {
                    val point = fit.toCanvas(stroke[0].first, stroke[0].second)
                    path.lineTo(point.x + 0.1f, point.y)
                }
                val colour =
                    when {
                        session.tool == LayerTool.ERASE -> Color(0x99FFFFFF)
                        target == PhotoStrokeTarget.MASK -> Color(0x9900C2FF)
                        else -> Color(session.brush.argb).copy(alpha = .6f)
                    }
                drawPath(
                    path,
                    colour,
                    style =
                        Stroke(
                            width = 2f * session.brush.radiusPx * fit.scale,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                )
            }
        }
    }
}

/** A layer's box in base pixels: the host's measurement, or a paint layer's own canvas. */
internal fun boxOf(state: PhotoState, layer: PhotoLayer): LayerBox? =
    if (layer.kind == PhotoLayerKind.PAINT) LayerBox(0, 0, layer.width, layer.height)
    else state.layerBoxes[layer.id]?.copy(x = layer.x, y = layer.y)
