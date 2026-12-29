package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthConfirm
import dev.hearth.core.ui.hearthExcludeSystemBackGesture
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthSnappySpring
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.hearthTick
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

private val SNAP_ANGLES_DEG = doubleArrayOf(-180.0, -135.0, -90.0, -45.0, 0.0, 45.0, 90.0, 135.0, 180.0)
private val SNAP_SCALES_PCT = doubleArrayOf(50.0, 100.0, 150.0, 200.0)
private val TransformSnapCyan = Color(0xFF4DD6E8)
private const val SNAP_EPSILON = 1e-9

data class LayerSnapResult(
    val dx: Int,
    val dy: Int,
    val snappedX: Boolean,
    val snappedY: Boolean,
)

data class TransformSnapResult(
    val values: PhotoFreeTransformValues,
    val snappedScale: Boolean,
    val snappedAngle: Boolean,
    val snappedCenterX: Boolean,
    val snappedCenterY: Boolean,
)

internal enum class TransformHandle {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    ROTATE,
    BODY,
}

private fun roundTransformTenth(value: Double): Double = round(value * 10.0) / 10.0 + 0.0

private fun normalizeTransformAngleDeg(deg: Double): Double {
    if (!deg.isFinite()) return 0.0
    var normalized = ((deg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    if (normalized == -180.0 && deg > 0.0) normalized = 180.0
    return normalized + 0.0
}

/**
 * Magnetically snaps integer layer translation offsets [rawDx]/[rawDy] to `0` when within
 * [thresholdPx] of canvas center.
 */
internal fun snapLayerTranslation(
    rawDx: Int,
    rawDy: Int,
    thresholdPx: Int = 8,
    snapEnabled: Boolean = true,
): LayerSnapResult {
    if (!snapEnabled) {
        return LayerSnapResult(dx = rawDx, dy = rawDy, snappedX = false, snappedY = false)
    }
    val threshold = thresholdPx.coerceAtLeast(0)
    val snappedX = rawDx in -threshold..threshold
    val snappedY = rawDy in -threshold..threshold
    return LayerSnapResult(
        dx = if (snappedX) 0 else rawDx,
        dy = if (snappedY) 0 else rawDy,
        snappedX = snappedX,
        snappedY = snappedY,
    )
}

/**
 * Magnetically snaps [PhotoFreeTransformValues]:
 * - `rotate` to the nearest 45° cardinal/diagonal (`-180..180`) within [angleThresholdDeg]
 * - `scaleX` / `scaleY` to `50%`, `100%`, `150%`, or `200%` within [scaleThresholdPct]
 * - `dx` / `dy` to `0 px` within [translateThresholdPx]
 */
internal fun snapFreeTransform(
    raw: PhotoFreeTransformValues,
    snapEnabled: Boolean = true,
    angleThresholdDeg: Double = 3.5,
    scaleThresholdPct: Double = 3.0,
    translateThresholdPx: Int = 8,
): TransformSnapResult {
    if (!snapEnabled) {
        return TransformSnapResult(
            values = raw,
            snappedScale = false,
            snappedAngle = false,
            snappedCenterX = false,
            snappedCenterY = false,
        )
    }

    val angleThreshold = angleThresholdDeg.coerceAtLeast(0.0)
    val scaleThreshold = scaleThresholdPct.coerceAtLeast(0.0)

    val normAngle = normalizeTransformAngleDeg(raw.rotate)
    var bestAngle = normAngle
    var snappedAngle = false
    if (raw.rotate.isFinite()) {
        var bestDist = Double.POSITIVE_INFINITY
        for (target in SNAP_ANGLES_DEG) {
            val dist = abs(normAngle - target)
            if (dist <= angleThreshold + SNAP_EPSILON && dist < bestDist) {
                bestDist = dist
                bestAngle = target
                snappedAngle = true
            }
        }
    }

    fun snapScaleAxis(rawScale: Double): Pair<Double, Boolean> {
        if (!rawScale.isFinite()) return rawScale to false
        var best = rawScale
        var bestDist = Double.POSITIVE_INFINITY
        var snapped = false
        for (target in SNAP_SCALES_PCT) {
            val dist = abs(rawScale - target)
            if (dist <= scaleThreshold + SNAP_EPSILON && dist < bestDist) {
                bestDist = dist
                best = target
                snapped = true
            }
        }
        return best to snapped
    }

    val (snappedScaleX, didSnapX) = snapScaleAxis(raw.scaleX)
    val (snappedScaleY, didSnapY) = snapScaleAxis(raw.scaleY)
    val layerSnap = snapLayerTranslation(
        rawDx = raw.dx,
        rawDy = raw.dy,
        thresholdPx = translateThresholdPx,
        snapEnabled = true,
    )

    return TransformSnapResult(
        values = PhotoFreeTransformValues(
            scaleX = snappedScaleX,
            scaleY = snappedScaleY,
            rotate = bestAngle,
            dx = layerSnap.dx,
            dy = layerSnap.dy,
        ),
        snappedScale = didSnapX || didSnapY,
        snappedAngle = snappedAngle,
        snappedCenterX = layerSnap.snappedX,
        snappedCenterY = layerSnap.snappedY,
    )
}

/** Corner drags keep the starting aspect ratio, even when only one axis reaches a magnet. */
internal fun scaleTransformCorner(
    start: PhotoFreeTransformValues,
    distanceRatio: Double,
    snapEnabled: Boolean,
): Pair<PhotoFreeTransformValues, Boolean> {
    val x = start.scaleX
    val y = start.scaleY
    if (x !in 5.0..500.0 || y !in 5.0..500.0 || !distanceRatio.isFinite()) return start to false
    val lower = max(5.0 / x, 5.0 / y)
    val upper = min(500.0 / x, 500.0 / y)
    val ratio = distanceRatio.coerceIn(lower, upper)
    var chosen = ratio
    var nearest = Double.POSITIVE_INFINITY
    if (snapEnabled) {
        // Choose the smallest correction in finger space. Never clamp one axis independently.
        for (axis in doubleArrayOf(x, y)) {
            for (target in SNAP_SCALES_PCT) {
                val candidate = target / axis
                val correction = abs(candidate - ratio)
                if (candidate in lower..upper && correction < nearest &&
                    abs(target - axis * ratio) <= 3.0 + SNAP_EPSILON) {
                    nearest = correction
                    chosen = candidate
                }
            }
        }
    }
    return start.copy(
        scaleX = roundTransformTenth(x * chosen),
        scaleY = roundTransformTenth(y * chosen),
    ) to nearest.isFinite()
}

/**
 * Computes the 4 screen-space bounding quad corners in clockwise order
 * `[TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT]`.
 *
 * [scaleX] and [scaleY] are unitless scale multipliers (`1f` = 100%, `2f` = 200%), and [rotateDeg]
 * rotates clockwise in screen coordinates (+X right, +Y down) around [center].
 */
internal fun computeTransformBoxCorners(
    center: Offset,
    halfW: Float,
    halfH: Float,
    scaleX: Float,
    scaleY: Float,
    rotateDeg: Float,
): List<Offset> {
    val sw = halfW * scaleX
    val sh = halfH * scaleY
    val rad = rotateDeg.toDouble() * PI / 180.0
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    fun corner(lx: Float, ly: Float): Offset = Offset(
        x = center.x + lx * c - ly * s,
        y = center.y + lx * s + ly * c,
    )
    return listOf(
        corner(-sw, -sh), // TOP_LEFT
        corner(sw, -sh),  // TOP_RIGHT
        corner(sw, sh),   // BOTTOM_RIGHT
        corner(-sw, sh),  // BOTTOM_LEFT
    )
}

/**
 * Computes the screen-space position of the rotation handle extending outward by [stemLengthPx]
 * from the midpoint of the top edge (`corners[0]..corners[1]`).
 */
internal fun computeRotateHandlePosition(
    corners: List<Offset>,
    stemLengthPx: Float = 32f,
): Offset {
    if (corners.size < 4) return Offset.Zero
    val topLeft = corners[0]
    val topRight = corners[1]
    val topMid = Offset((topLeft.x + topRight.x) * 0.5f, (topLeft.y + topRight.y) * 0.5f)
    val ex = topRight.x - topLeft.x
    val ey = topRight.y - topLeft.y
    val edgeLen = hypot(ex, ey)
    if (!edgeLen.isFinite() || edgeLen < 1e-4f) {
        return Offset(topMid.x, topMid.y - stemLengthPx)
    }
    val nx = ey / edgeLen
    val ny = -ex / edgeLen
    return Offset(topMid.x + nx * stemLengthPx, topMid.y + ny * stemLengthPx)
}

/**
 * Hit-tests a screen-space [point] against the rotation knob, 4 corner handles (choosing the
 * closest handle within [hitRadiusPx]), and finally the interior quad (`BODY`).
 */
internal fun hitTestTransformHandle(
    point: Offset,
    corners: List<Offset>,
    rotateHandle: Offset,
    hitRadiusPx: Float,
    bodyCorners: List<Offset> = corners,
): TransformHandle {
    if (corners.size != 4 || !point.x.isFinite() || !point.y.isFinite()) {
        return TransformHandle.NONE
    }
    val radius = hitRadiusPx.coerceAtLeast(0f)
    var bestHandle = TransformHandle.NONE
    var bestDist = radius

    fun testHandle(handle: TransformHandle, target: Offset) {
        if (!target.x.isFinite() || !target.y.isFinite()) return
        val dist = hypot(point.x - target.x, point.y - target.y)
        if (dist <= bestDist && (bestHandle == TransformHandle.NONE || dist < bestDist)) {
            bestDist = dist
            bestHandle = handle
        }
    }

    testHandle(TransformHandle.ROTATE, rotateHandle)
    testHandle(TransformHandle.TOP_LEFT, corners[0])
    testHandle(TransformHandle.TOP_RIGHT, corners[1])
    testHandle(TransformHandle.BOTTOM_RIGHT, corners[2])
    testHandle(TransformHandle.BOTTOM_LEFT, corners[3])
    if (bestHandle != TransformHandle.NONE) return bestHandle

    return if (isPointInsideConvexQuad(point, bodyCorners)) TransformHandle.BODY else TransformHandle.NONE
}

private fun isPointInsideConvexQuad(point: Offset, corners: List<Offset>): Boolean {
    if (corners.size != 4) return false
    var hasPositive = false
    var hasNegative = false
    var twiceArea = 0f
    for (i in 0 until 4) {
        val a = corners[i]
        val b = corners[(i + 1) % 4]
        twiceArea += a.x * b.y - b.x * a.y
        val cross = (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x)
        if (cross > 1e-4f) {
            hasPositive = true
        } else if (cross < -1e-4f) {
            hasNegative = true
        }
    }
    if (abs(twiceArea) < 1e-2f) return false
    return !(hasPositive && hasNegative)
}

internal fun clampHandleIntoViewport(
    handle: Offset,
    viewport: IntSize,
    marginPx: Float,
    pivot: Offset? = null,
): Offset {
    if (viewport.width <= 0 || viewport.height <= 0) return handle
    val insetX = marginPx.coerceIn(0f, viewport.width * 0.5f)
    val insetY = marginPx.coerceIn(0f, viewport.height * 0.5f)
    // Clip along the ray so rotate and scale handles keep distinct directions.
    if (pivot != null && pivot.x > insetX && pivot.x < viewport.width - insetX &&
        pivot.y > insetY && pivot.y < viewport.height - insetY) {
        val delta = handle - pivot
        fun limit(origin: Float, change: Float, low: Float, high: Float) = when {
            change < 0f -> (low - origin) / change
            change > 0f -> (high - origin) / change
            else -> 1f
        }
        val fraction = minOf(1f,
            limit(pivot.x, delta.x, insetX, viewport.width - insetX),
            limit(pivot.y, delta.y, insetY, viewport.height - insetY))
        return pivot + delta * fraction
    }
    return Offset(
        x = handle.x.coerceIn(insetX, viewport.width - insetX),
        y = handle.y.coerceIn(insetY, viewport.height - insetY),
    )
}

private fun formatTransformHudText(
    state: CraftWorkspaceState,
    values: PhotoFreeTransformValues,
): String {
    val scaleLabel = state.text("Scale", "الحجم", "缩放")
    val scaleText = if (abs(values.scaleX - values.scaleY) < 0.5) {
        "${values.scaleX.roundToInt()}%"
    } else {
        "${values.scaleX.roundToInt()}×${values.scaleY.roundToInt()}%"
    }
    val rotInt = values.rotate.roundToInt()
    val rotText = if (rotInt > 0) "+${rotInt}°" else "${rotInt}°"
    val dxText = if (values.dx > 0) "+${values.dx}" else "${values.dx}"
    val dyText = if (values.dy > 0) "+${values.dy}" else "${values.dy}"
    return "$scaleLabel $scaleText · $rotText · X $dxText Y $dyText"
}

/**
 * Interactive on-canvas Free Transform box with tactile corner scale handles, top rotation handle,
 * body translation drag, 45°/scale/center magnetic snap guides, haptic ticks, and live HUD readout.
 * Multi-touch gestures (2+ pointers) abort immediately and pass through cleanly to pinch-zoom.
 */
@Composable
internal fun PhotoTransformBoxOverlay(
    state: CraftWorkspaceState,
    values: PhotoFreeTransformValues,
    enabled: Boolean,
    snapEnabled: Boolean,
    onCommit: (PhotoFreeTransformValues) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.width <= 0 || state.height <= 0) return

    val haptic = LocalHapticFeedback.current
    val latestValues by rememberUpdatedState(values)
    val latestSnapEnabled by rememberUpdatedState(snapEnabled)
    val latestOnCommit by rememberUpdatedState(onCommit)

    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf(TransformHandle.NONE) }
    var liveValues by remember { mutableStateOf<PhotoFreeTransformValues?>(null) }
    var snappedScale by remember { mutableStateOf(false) }
    var snappedAngle by remember { mutableStateOf(false) }
    var snappedCenterX by remember { mutableStateOf(false) }
    var snappedCenterY by remember { mutableStateOf(false) }

    LaunchedEffect(enabled, state.projectId, state.width, state.height) {
        if (!enabled) {
            activeHandle = TransformHandle.NONE
            liveValues = null
            snappedScale = false
            snappedAngle = false
            snappedCenterX = false
            snappedCenterY = false
        }
    }

    val displayedValues = liveValues ?: values
    val isDragging = activeHandle != TransformHandle.NONE
    val anySnapped = snappedScale || snappedAngle || snappedCenterX || snappedCenterY
    val gridAlpha by animateFloatAsState(
        targetValue = if (isDragging) 0.72f else 0f,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "transform box guide grid",
    )
    val accessibilityLabel = state.text(
        "Free transform box",
        "إطار التحويل الحر",
        "自由变换框",
    )

    Box(modifier) {
        Canvas(
            Modifier
                .fillMaxSize()
                .hearthExcludeSystemBackGesture()
                .onSizeChanged { viewport = it }
                .hearthTag("craft.transform.box")
                .semantics { contentDescription = accessibilityLabel }
                .pointerInput(
                    enabled, state.projectId, state.revision, state.layers.firstOrNull { it.selected }?.id,
                    state.width, state.height, viewport,
                ) {
                    if (!enabled || viewport.width <= 0 || viewport.height <= 0) return@pointerInput
                    val docWInt = state.width
                    val docHInt = state.height
                    if (docWInt <= 0 || docHInt <= 0) return@pointerInput

                    val fitScale = min(
                        viewport.width.toFloat() / docWInt.toFloat(),
                        viewport.height.toFloat() / docHInt.toFloat(),
                    )
                    val docW = docWInt * fitScale
                    val docH = docHInt * fitScale
                    val originX = (viewport.width - docW) * 0.5f
                    val originY = (viewport.height - docH) * 0.5f
                    val canvasCenter = Offset(originX + docW * 0.5f, originY + docH * 0.5f)
                    val halfW = docW * 0.5f
                    val halfH = docH * 0.5f
                    val stemLenPx = 28.dp.toPx()
                    val hitRadiusPx = 28.dp.toPx()
                    val handleMarginPx = 18.dp.toPx()

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.isConsumed || currentEvent.changes.count { it.pressed } >= 2) {
                            return@awaitEachGesture
                        }

                        val startValues = latestValues
                        val startBoxCenter = Offset(
                            canvasCenter.x + startValues.dx * fitScale,
                            canvasCenter.y + startValues.dy * fitScale,
                        )
                        val startCorners = computeTransformBoxCorners(
                            center = startBoxCenter,
                            halfW = halfW,
                            halfH = halfH,
                            scaleX = (startValues.scaleX / 100.0).toFloat(),
                            scaleY = (startValues.scaleY / 100.0).toFloat(),
                            rotateDeg = startValues.rotate.toFloat(),
                        )
                        val startRotateHandle = clampHandleIntoViewport(
                            computeRotateHandlePosition(startCorners, stemLenPx),
                            viewport,
                            handleMarginPx, startBoxCenter,
                        )
                        val hit = hitTestTransformHandle(
                            point = down.position,
                            corners = startCorners.map { clampHandleIntoViewport(it, viewport, handleMarginPx, startBoxCenter) },
                            bodyCorners = startCorners,
                            rotateHandle = startRotateHandle,
                            hitRadiusPx = hitRadiusPx,
                        )
                        if (hit == TransformHandle.NONE) {
                            return@awaitEachGesture
                        }

                        down.consume()
                        activeHandle = hit
                        liveValues = startValues
                        haptic.hearthTick()

                        val initialSnap = snapFreeTransform(startValues, snapEnabled = latestSnapEnabled)
                        var lastSnapScalePair: Pair<Double, Double>? =
                            if (initialSnap.snappedScale) initialSnap.values.scaleX to initialSnap.values.scaleY else null
                        var lastSnapAngleVal: Double? =
                            if (initialSnap.snappedAngle) initialSnap.values.rotate else null
                        var lastSnappedX = initialSnap.snappedCenterX
                        var lastSnappedY = initialSnap.snappedCenterY

                        snappedScale = false
                        snappedAngle = false
                        snappedCenterX = hit == TransformHandle.BODY && initialSnap.snappedCenterX
                        snappedCenterY = hit == TransformHandle.BODY && initialSnap.snappedCenterY

                        val startPointer = down.position
                        val startDist = hypot(
                            startPointer.x - startBoxCenter.x,
                            startPointer.y - startBoxCenter.y,
                        ).coerceAtLeast(1f)
                        val startPointerAngleDeg = atan2(
                            (startPointer.y - startBoxCenter.y).toDouble(),
                            (startPointer.x - startBoxCenter.x).toDouble(),
                        ) * 180.0 / PI

                        var currentValues = startValues
                        var hasMoved = false
                        var aborted = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) {
                                    aborted = true
                                    break
                                }
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || change.isConsumed) {
                                    aborted = true
                                    break
                                }
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }

                                val pos = change.position
                                if (!hasMoved && hypot(pos.x - startPointer.x, pos.y - startPointer.y) < 1.5f) {
                                    change.consume()
                                    continue
                                }
                                hasMoved = true

                                val nextValues = when (hit) {
                                    TransformHandle.TOP_LEFT,
                                    TransformHandle.TOP_RIGHT,
                                    TransformHandle.BOTTOM_RIGHT,
                                    TransformHandle.BOTTOM_LEFT -> {
                                        val curDist = hypot(pos.x - startBoxCenter.x, pos.y - startBoxCenter.y)
                                        val ratio = (curDist / startDist).toDouble()
                                        val (scaled, snapped) = scaleTransformCorner(startValues, ratio, latestSnapEnabled)
                                        snappedScale = snapped
                                        snappedAngle = false
                                        snappedCenterX = false
                                        snappedCenterY = false
                                        val scalePair = if (snapped) scaled.scaleX to scaled.scaleY else null
                                        if (scalePair != null && scalePair != lastSnapScalePair) {
                                            haptic.hearthTick()
                                        }
                                        lastSnapScalePair = scalePair
                                        scaled
                                    }

                                    TransformHandle.ROTATE -> {
                                        val distFromCenter = hypot(pos.x - startBoxCenter.x, pos.y - startBoxCenter.y)
                                        if (distFromCenter < 6f) {
                                            currentValues
                                        } else {
                                            val curAngleDeg = atan2(
                                                (pos.y - startBoxCenter.y).toDouble(),
                                                (pos.x - startBoxCenter.x).toDouble(),
                                            ) * 180.0 / PI
                                            val deltaAngle = curAngleDeg - startPointerAngleDeg
                                            val rawRotate = roundTransformTenth(
                                                normalizeTransformAngleDeg(startValues.rotate + deltaAngle),
                                            )
                                            val candidate = startValues.copy(rotate = rawRotate)
                                            val snap = snapFreeTransform(candidate, snapEnabled = latestSnapEnabled)
                                            snappedScale = false
                                            snappedAngle = snap.snappedAngle
                                            snappedCenterX = false
                                            snappedCenterY = false
                                            val angleTarget = if (snap.snappedAngle) snap.values.rotate else null
                                            if (angleTarget != null && angleTarget != lastSnapAngleVal) {
                                                haptic.hearthTick()
                                            }
                                            lastSnapAngleVal = angleTarget
                                            startValues.copy(rotate = snap.values.rotate.coerceIn(-180.0, 180.0))
                                        }
                                    }

                                    TransformHandle.BODY -> {
                                        val deltaDocX = ((pos.x - startPointer.x) / fitScale).roundToInt()
                                        val deltaDocY = ((pos.y - startPointer.y) / fitScale).roundToInt()
                                        val rawDx = (startValues.dx + deltaDocX).coerceIn(-10_000, 10_000)
                                        val rawDy = (startValues.dy + deltaDocY).coerceIn(-10_000, 10_000)
                                        val candidate = startValues.copy(dx = rawDx, dy = rawDy)
                                        val snap = snapFreeTransform(candidate, snapEnabled = latestSnapEnabled)
                                        snappedScale = false
                                        snappedAngle = false
                                        snappedCenterX = snap.snappedCenterX
                                        snappedCenterY = snap.snappedCenterY
                                        if ((snap.snappedCenterX && !lastSnappedX) ||
                                            (snap.snappedCenterY && !lastSnappedY)
                                        ) {
                                            haptic.hearthTick()
                                        }
                                        lastSnappedX = snap.snappedCenterX
                                        lastSnappedY = snap.snappedCenterY
                                        startValues.copy(dx = snap.values.dx, dy = snap.values.dy)
                                    }

                                    TransformHandle.NONE -> currentValues
                                }

                                currentValues = nextValues
                                liveValues = nextValues
                                change.consume()
                            }
                        } finally {
                            activeHandle = TransformHandle.NONE
                            liveValues = null
                            snappedScale = false
                            snappedAngle = false
                            snappedCenterX = false
                            snappedCenterY = false
                        }

                        if (!aborted && hasMoved && currentValues != startValues) {
                            haptic.hearthConfirm()
                            latestOnCommit(currentValues)
                        }
                    }
                },
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val fitScale = min(size.width / state.width, size.height / state.height)
            val docW = state.width * fitScale
            val docH = state.height * fitScale
            val originX = (size.width - docW) * 0.5f
            val originY = (size.height - docH) * 0.5f
            val canvasCenter = Offset(originX + docW * 0.5f, originY + docH * 0.5f)
            val boxCenter = Offset(
                canvasCenter.x + displayedValues.dx * fitScale,
                canvasCenter.y + displayedValues.dy * fitScale,
            )
            val halfW = docW * 0.5f
            val halfH = docH * 0.5f

            val corners = computeTransformBoxCorners(
                center = boxCenter,
                halfW = halfW,
                halfH = halfH,
                scaleX = (displayedValues.scaleX / 100.0).toFloat(),
                scaleY = (displayedValues.scaleY / 100.0).toFloat(),
                rotateDeg = displayedValues.rotate.toFloat(),
            )
            val topMid = Offset(
                (corners[0].x + corners[1].x) * 0.5f,
                (corners[0].y + corners[1].y) * 0.5f,
            )
            val rawRotateHandle = computeRotateHandlePosition(corners, 28.dp.toPx())
            val displayRotateHandle = clampHandleIntoViewport(
                rawRotateHandle,
                IntSize(size.width.roundToInt(), size.height.roundToInt()),
                18.dp.toPx(), boxCenter,
            )

            // 1. Center magnetic snap guide lines (cyan with crisp dark halo)
            if (snappedCenterX) {
                drawLine(
                    color = Color.Black.copy(alpha = 0.48f),
                    start = Offset(canvasCenter.x, originY),
                    end = Offset(canvasCenter.x, originY + docH),
                    strokeWidth = 3.2.dp.toPx(),
                )
                drawLine(
                    color = TransformSnapCyan.copy(alpha = 0.94f),
                    start = Offset(canvasCenter.x, originY),
                    end = Offset(canvasCenter.x, originY + docH),
                    strokeWidth = 1.6.dp.toPx(),
                )
            }
            if (snappedCenterY) {
                drawLine(
                    color = Color.Black.copy(alpha = 0.48f),
                    start = Offset(originX, canvasCenter.y),
                    end = Offset(originX + docW, canvasCenter.y),
                    strokeWidth = 3.2.dp.toPx(),
                )
                drawLine(
                    color = TransformSnapCyan.copy(alpha = 0.94f),
                    start = Offset(originX, canvasCenter.y),
                    end = Offset(originX + docW, canvasCenter.y),
                    strokeWidth = 1.6.dp.toPx(),
                )
            }

            // Optional dashed cardinal/45° lock axis through box center when angle snaps
            if (snappedAngle && activeHandle == TransformHandle.ROTATE) {
                val rad = displayedValues.rotate * PI / 180.0
                val axisLen = max(docW, docH) * 0.65f
                val ux = cos(rad).toFloat()
                val uy = sin(rad).toFloat()
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                drawLine(
                    color = TransformSnapCyan.copy(alpha = 0.78f),
                    start = Offset(boxCenter.x - ux * axisLen, boxCenter.y - uy * axisLen),
                    end = Offset(boxCenter.x + ux * axisLen, boxCenter.y + uy * axisLen),
                    strokeWidth = 1.3.dp.toPx(),
                    pathEffect = dash,
                )
                drawLine(
                    color = TransformSnapCyan.copy(alpha = 0.78f),
                    start = Offset(boxCenter.x + uy * axisLen, boxCenter.y - ux * axisLen),
                    end = Offset(boxCenter.x - uy * axisLen, boxCenter.y + ux * axisLen),
                    strokeWidth = 1.3.dp.toPx(),
                    pathEffect = dash,
                )
            }

            // 2. Bounding quad path + subtle body tint while moving
            val quadPath = Path().apply {
                moveTo(corners[0].x, corners[0].y)
                lineTo(corners[1].x, corners[1].y)
                lineTo(corners[2].x, corners[2].y)
                lineTo(corners[3].x, corners[3].y)
                close()
            }
            if (activeHandle == TransformHandle.BODY) {
                drawPath(quadPath, HearthColors.ember.copy(alpha = 0.06f))
            }

            // 3. Subtle 3x3 interior guide lines fading in while dragging
            if (gridAlpha > 0.01f) {
                fun lerpOffset(a: Offset, b: Offset, t: Float) =
                    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                val gridHalo = Color.Black.copy(alpha = 0.28f * gridAlpha)
                val gridStroke = HearthColors.textPrimary.copy(alpha = 0.56f * gridAlpha)
                val tValues = floatArrayOf(1f / 3f, 2f / 3f)
                for (t in tValues) {
                    val vStart = lerpOffset(corners[0], corners[1], t)
                    val vEnd = lerpOffset(corners[3], corners[2], t)
                    drawLine(gridHalo, vStart, vEnd, 2.dp.toPx())
                    drawLine(gridStroke, vStart, vEnd, 1.dp.toPx())

                    val hStart = lerpOffset(corners[0], corners[3], t)
                    val hEnd = lerpOffset(corners[1], corners[2], t)
                    drawLine(gridHalo, hStart, hEnd, 2.dp.toPx())
                    drawLine(gridStroke, hStart, hEnd, 1.dp.toPx())
                }
            }

            // 4. Bounding quad dark halo + ember/snap border
            val borderColor = if (snappedScale || snappedAngle) TransformSnapCyan else HearthColors.ember
            drawPath(
                path = quadPath,
                color = Color.Black.copy(alpha = 0.58f),
                style = Stroke(width = 3.8.dp.toPx(), join = StrokeJoin.Round),
            )
            drawPath(
                path = quadPath,
                color = borderColor,
                style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round),
            )

            // 5. Center pivot crosshair
            val pivotArm = 6.5.dp.toPx()
            val pivotRadius = 3.5.dp.toPx()
            val pivotColor = if (snappedCenterX || snappedCenterY) TransformSnapCyan else HearthColors.textPrimary
            drawCircle(Color.Black.copy(alpha = 0.55f), pivotRadius + 1.8.dp.toPx(), boxCenter)
            drawLine(
                Color.Black.copy(alpha = 0.55f),
                Offset(boxCenter.x - pivotArm, boxCenter.y),
                Offset(boxCenter.x + pivotArm, boxCenter.y),
                2.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                Color.Black.copy(alpha = 0.55f),
                Offset(boxCenter.x, boxCenter.y - pivotArm),
                Offset(boxCenter.x, boxCenter.y + pivotArm),
                2.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                pivotColor,
                Offset(boxCenter.x - pivotArm, boxCenter.y),
                Offset(boxCenter.x + pivotArm, boxCenter.y),
                1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                pivotColor,
                Offset(boxCenter.x, boxCenter.y - pivotArm),
                Offset(boxCenter.x, boxCenter.y + pivotArm),
                1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(HearthColors.background.copy(alpha = 0.9f), pivotRadius, boxCenter)
            drawCircle(pivotColor, pivotRadius, boxCenter, style = Stroke(1.5.dp.toPx()))

            // 6. Top rotation stem & circular rotate knob
            val rotateActive = activeHandle == TransformHandle.ROTATE
            val rotateAccent = when {
                rotateActive -> Color.White
                snappedAngle -> TransformSnapCyan
                else -> HearthColors.ember
            }
            drawLine(
                color = Color.Black.copy(alpha = 0.55f),
                start = topMid,
                end = displayRotateHandle,
                strokeWidth = 3.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = if (snappedAngle || rotateActive) TransformSnapCyan else HearthColors.ember,
                start = topMid,
                end = displayRotateHandle,
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            val knobR = if (rotateActive) 13.dp.toPx() else 11.dp.toPx()
            if (rotateActive) {
                drawCircle(
                    color = (if (snappedAngle) TransformSnapCyan else HearthColors.ember).copy(alpha = 0.28f),
                    radius = knobR + 6.dp.toPx(),
                    center = displayRotateHandle,
                )
            }
            drawCircle(Color.Black.copy(alpha = 0.58f), knobR + 2.dp.toPx(), displayRotateHandle)
            drawCircle(HearthColors.background.copy(alpha = 0.94f), knobR, displayRotateHandle)
            drawCircle(rotateAccent, knobR, displayRotateHandle, style = Stroke(2.2.dp.toPx()))
            val iconR = knobR * 0.44f
            drawArc(
                color = rotateAccent,
                startAngle = -145f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = Offset(displayRotateHandle.x - iconR, displayRotateHandle.y - iconR),
                size = Size(iconR * 2f, iconR * 2f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            )
            val tipRad = 105.0 * PI / 180.0
            drawCircle(
                color = rotateAccent,
                radius = 1.6.dp.toPx(),
                center = Offset(
                    displayRotateHandle.x + (iconR * cos(tipRad)).toFloat(),
                    displayRotateHandle.y + (iconR * sin(tipRad)).toFloat(),
                ),
            )

            // 7. 4 tactile circular corner handles
            val cornerHandles = listOf(
                TransformHandle.TOP_LEFT to corners[0],
                TransformHandle.TOP_RIGHT to corners[1],
                TransformHandle.BOTTOM_RIGHT to corners[2],
                TransformHandle.BOTTOM_LEFT to corners[3],
            )
            val baseCornerR = 10.dp.toPx()
            for ((handle, corner) in cornerHandles) {
                val pt = clampHandleIntoViewport(corner, viewport, 18.dp.toPx(), boxCenter)
                val active = activeHandle == handle
                val r = if (active) baseCornerR * 1.25f else baseCornerR
                val ringColor = when {
                    active -> Color.White
                    snappedScale -> TransformSnapCyan
                    else -> HearthColors.ember
                }
                if (active) {
                    drawCircle(
                        color = (if (snappedScale) TransformSnapCyan else HearthColors.ember).copy(alpha = 0.28f),
                        radius = r + 5.dp.toPx(),
                        center = pt,
                    )
                }
                drawCircle(Color.Black.copy(alpha = 0.58f), r + 2.dp.toPx(), pt)
                drawCircle(HearthColors.background.copy(alpha = 0.94f), r, pt)
                drawCircle(ringColor, r, pt, style = Stroke(2.2.dp.toPx()))
                drawCircle(if (snappedScale) TransformSnapCyan else HearthColors.ember, 3.2.dp.toPx(), pt)
            }
        }

        // Compact live HUD pill at top-center while dragging
        AnimatedVisibility(
            visible = isDragging,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            enter = fadeIn(hearthMotionSpec(HearthMotion.quickMillis)) +
                scaleIn(hearthSnappySpring(), initialScale = 0.85f),
            exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) +
                scaleOut(hearthMotionSpec(HearthMotion.quickMillis), targetScale = 0.85f),
        ) {
            val hudAccent = if (anySnapped) TransformSnapCyan else HearthColors.ember
            Text(
                text = formatTransformHudText(state, displayedValues),
                modifier = Modifier
                    .background(HearthColors.background.copy(alpha = 0.88f), HearthShapes.pill)
                    .border(1.dp, hudAccent.copy(alpha = 0.55f), HearthShapes.pill)
                    .padding(horizontal = 11.dp, vertical = 5.dp)
                    .hearthTag("craft.transform.hud"),
                style = HearthType.numeric,
                color = hudAccent,
            )
        }
    }
}
