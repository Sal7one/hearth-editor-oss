package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

/** Shows the selected rectangle over the engine-rendered crop view. */
@Composable
internal fun PhotoCropStage(
    state: CraftWorkspaceState,
    geometry: PhotoGeometry,
    onAction: (CraftAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val space = remember(geometry.view, state.width, state.height) {
        photoCropSpace(geometry, state.width, state.height)
    } ?: return
    val ratio = photoCropRatio(geometry.aspect, space)
    val frame = photoCropFrame(geometry, space)
    PhotoCropFrameOverlay(
        space = space,
        ratio = ratio,
        frame = frame,
        language = state.language,
        enabled = !state.busy && state.tools.any {
            it.id == PHOTO_CROP_COMMAND && it.enabled && it.previewable
        },
        gestureKey = Triple(state.projectId, state.revision, geometry.view),
        onFrame = { onAction(PhotoLaneAAction.Frame(it)) },
        modifier = modifier,
    )
}

/** Interactive crop stage with animated dim scrim, micro-grid, haptics, and live output dimensions. */
@Composable
internal fun PhotoCropFrameOverlay(
    space: PhotoCropSpace,
    ratio: Double?,
    frame: PhotoCropFrame,
    language: AppLanguage,
    enabled: Boolean,
    gestureKey: Any?,
    onFrame: (PhotoCropFrame) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val latestFrame by rememberUpdatedState(frame)
    val update by rememberUpdatedState(onFrame)
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val fit = remember(viewport, space) { photoCropFit(viewport.width, viewport.height, space) }
    var localFrame by remember(gestureKey, fit, ratio, enabled) {
        mutableStateOf<PhotoCropFrame?>(null)
    }
    var activeHandle by remember(gestureKey, fit, ratio, enabled) {
        mutableStateOf<PhotoCropHandle?>(null)
    }
    val dragging = localFrame != null
    val dimAlpha by animateFloatAsState(
        targetValue = if (dragging) 0.78f else 0.58f,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "crop dim",
    )
    val gridAlpha by animateFloatAsState(
        targetValue = if (dragging) 0.72f else 0.36f,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "crop grid",
    )
    val fineGridAlpha by animateFloatAsState(
        targetValue = if (dragging) 0.24f else 0f,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "crop fine grid",
    )
    val shade = HearthColors.background.copy(alpha = dimAlpha)
    val edge = HearthColors.textPrimary
    val grab = HearthColors.ember
    val label = language.photoControlText("Crop frame", "إطار القص", "裁剪框")
    val activeRect = localFrame ?: frame
    val liveW = (activeRect.right - activeRect.left).roundToInt().coerceAtLeast(1)
    val liveH = (activeRect.bottom - activeRect.top).roundToInt().coerceAtLeast(1)

    Box(modifier) {
        Canvas(
            Modifier
                .fillMaxSize()
                .hearthExcludeSystemBackGesture()
                .onSizeChanged { viewport = it }
                .hearthTag("craft.crop.frame")
                .semantics { contentDescription = label }
                .pointerInput(fit, ratio, enabled, gestureKey) {
                    if (fit == null || !enabled) return@pointerInput
                    var start = latestFrame
                    var handle: PhotoCropHandle? = null
                    var drag = Offset.Zero
                    detectDragGestures(
                        onDragStart = { point ->
                            start = latestFrame
                            drag = Offset.Zero
                            handle = photoCropHandleAt(
                                start, (point.x - fit.left) / fit.scale, (point.y - fit.top) / fit.scale,
                                reach = 32.dp.toPx() / fit.scale, edges = ratio == null,
                            )
                            activeHandle = handle
                            if (handle != null) haptic.hearthTick()
                        },
                        onDrag = { change, delta ->
                            handle?.let {
                                change.consume()
                                drag += delta
                                localFrame = photoCropDragged(
                                    start, it, drag.x / fit.scale, drag.y / fit.scale, ratio, space, minimum = 1.0,
                                )
                            }
                        },
                        onDragEnd = {
                            val changed = localFrame?.takeIf { it != start }
                            if (changed != null) {
                                haptic.hearthConfirm()
                                update(changed)
                            }
                            localFrame = null
                            activeHandle = null
                        },
                        onDragCancel = {
                            localFrame = null
                            activeHandle = null
                        },
                    )
                },
        ) {
            val view = fit ?: return@Canvas
            val rect = localFrame ?: frame
            fun x(value: Double) = (view.left + value * view.scale).toFloat()
            fun y(value: Double) = (view.top + value * view.scale).toFloat()
            val left = x(rect.left)
            val right = x(rect.right)
            val top = y(rect.top)
            val bottom = y(rect.bottom)
            fun dim(l: Float, t: Float, r: Float, b: Float) {
                drawRect(shade, Offset(l, t), Size((r - l).coerceAtLeast(0f), (b - t).coerceAtLeast(0f)))
            }
            dim(x(0.0), y(0.0), x(space.width), top)
            dim(x(0.0), bottom, x(space.width), y(space.height))
            dim(x(0.0), top, left, bottom)
            dim(right, top, x(space.width), bottom)
            drawRect(edge, Offset(left, top), Size(right - left, bottom - top), style = Stroke(1.5.dp.toPx()))
            // Fine 9x9 alignment sub-grid fades in while dragging (Apple Photos / Lightroom feel)
            if (fineGridAlpha > 0.01f) {
                for (sub in 1..8) {
                    if (sub % 3 == 0) continue
                    val col = left + (right - left) * sub / 9f
                    val row = top + (bottom - top) * sub / 9f
                    drawLine(edge.copy(alpha = fineGridAlpha), Offset(col, top), Offset(col, bottom), 0.75.dp.toPx())
                    drawLine(edge.copy(alpha = fineGridAlpha), Offset(left, row), Offset(right, row), 0.75.dp.toPx())
                }
            }
            for (part in 1..2) {
                val column = left + (right - left) * part / 3f
                val row = top + (bottom - top) * part / 3f
                drawLine(edge.copy(alpha = gridAlpha), Offset(column, top), Offset(column, bottom), 1.dp.toPx())
                drawLine(edge.copy(alpha = gridAlpha), Offset(left, row), Offset(right, row), 1.dp.toPx())
            }
            // Bold L-shaped corner brackets so corners are unmistakable and easy to grab away from screen edges.
            val arm = minOf(18.dp.toPx(), (right - left) * 0.25f, (bottom - top) * 0.25f).coerceAtLeast(8.dp.toPx())
            val stroke = if (dragging) 4.dp.toPx() else 3.5.dp.toPx()
            val glowStroke = 8.dp.toPx()
            val glowColor = grab.copy(alpha = 0.28f)
            fun corner(cx: Float, cy: Float, dx: Float, dy: Float, active: Boolean) {
                if (active) {
                    drawLine(glowColor, Offset(cx, cy), Offset(cx + dx, cy), glowStroke, cap = StrokeCap.Round)
                    drawLine(glowColor, Offset(cx, cy), Offset(cx, cy + dy), glowStroke, cap = StrokeCap.Round)
                }
                drawLine(grab, Offset(cx, cy), Offset(cx + dx, cy), stroke, cap = StrokeCap.Round)
                drawLine(grab, Offset(cx, cy), Offset(cx, cy + dy), stroke, cap = StrokeCap.Round)
            }
            corner(left, top, arm, arm, activeHandle == PhotoCropHandle.TOP_LEFT)
            corner(right, top, -arm, arm, activeHandle == PhotoCropHandle.TOP_RIGHT)
            corner(left, bottom, arm, -arm, activeHandle == PhotoCropHandle.BOTTOM_LEFT)
            corner(right, bottom, -arm, -arm, activeHandle == PhotoCropHandle.BOTTOM_RIGHT)
            // Centered edge grab pills in Free ratio mode so dragging sides is effortless.
            if (ratio == null) {
                val barLen = minOf(22.dp.toPx(), (right - left) * 0.28f).coerceAtLeast(10.dp.toPx())
                val barVert = minOf(22.dp.toPx(), (bottom - top) * 0.28f).coerceAtLeast(10.dp.toPx())
                val barThick = 4.dp.toPx()
                val cr = CornerRadius(barThick / 2f, barThick / 2f)
                val midX = (left + right) / 2f
                val midY = (top + bottom) / 2f
                drawRoundRect(if (activeHandle == PhotoCropHandle.TOP) grab else edge, Offset(midX - barLen / 2f, top - barThick / 2f), Size(barLen, barThick), cr)
                drawRoundRect(if (activeHandle == PhotoCropHandle.BOTTOM) grab else edge, Offset(midX - barLen / 2f, bottom - barThick / 2f), Size(barLen, barThick), cr)
                drawRoundRect(if (activeHandle == PhotoCropHandle.LEFT) grab else edge, Offset(left - barThick / 2f, midY - barVert / 2f), Size(barThick, barVert), cr)
                drawRoundRect(if (activeHandle == PhotoCropHandle.RIGHT) grab else edge, Offset(right - barThick / 2f, midY - barVert / 2f), Size(barThick, barVert), cr)
            }
        }
        AnimatedVisibility(
            visible = dragging,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)) + scaleIn(hearthSnappySpring(), initialScale = 0.85f),
            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.85f),
        ) {
            Text(
                "$liveW × $liveH px",
                Modifier
                    .background(HearthColors.background.copy(alpha = 0.86f), HearthShapes.pill)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = HearthType.numeric,
                color = HearthColors.ember,
            )
        }
    }
}
