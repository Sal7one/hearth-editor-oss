package dev.hearth.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.round

fun hearthQuantizeSlider(value: Float, range: ClosedFloatingPointRange<Float>, step: Float): Float {
    require(
        range.start.isFinite() && range.endInclusive.isFinite() && range.start < range.endInclusive
    )
    require(step.isFinite() && step > 0 && value.isFinite())
    return (range.start +
            round((value.coerceIn(range.start, range.endInclusive) - range.start) / step) * step)
        .coerceIn(range.start, range.endInclusive)
}

@Composable
fun HearthRulerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = -1f..1f,
    step: Float = .05f,
    enabled: Boolean = true,
    onEditValue: (() -> Unit)? = null,
    showHeader: Boolean = true,
    compactTrack: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val trackInsetPx = with(density) { 12.dp.toPx() }
    val checkedValue = hearthQuantizeSlider(value, range, step)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(checkedValue) }
    val shownValue = if (dragging) dragValue else checkedValue
    var width by remember { mutableFloatStateOf(1f) }
    val callback by rememberUpdatedState(onValueChange)
    val currentValue by rememberUpdatedState(checkedValue)
    var lastEmitted by remember { mutableFloatStateOf(checkedValue) }
    var lastHapticBucket by remember { mutableIntStateOf(Int.MIN_VALUE) }
    val haloScale by animateFloatAsState(
        targetValue = if (dragging) 1.32f else 1f,
        animationSpec = hearthSnappySpring(visibilityThreshold = 0.01f),
        label = "slider halo",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.14f else 1f,
        animationSpec = hearthSnappySpring(visibilityThreshold = 0.01f),
        label = "slider thumb",
    )
    LaunchedEffect(checkedValue, dragging) {
        if (!dragging) {
            dragValue = checkedValue
            lastEmitted = checkedValue
        }
    }
    fun update(x: Float, force: Boolean = false, fromDrag: Boolean = false) {
        if (!enabled) return
        val usable = (width - trackInsetPx * 2f).coerceAtLeast(1f)
        val fraction = ((x - trackInsetPx) / usable).coerceIn(0f, 1f)
        val rawNext = range.start + fraction * (range.endInclusive - range.start)
        // Subtle magnetic detent strictly within 0.6 of a single step around zero so nearby values
        // like 1 or 2 are never swallowed back to 0 on wide ranges.
        val span = range.endInclusive - range.start
        val snappedZero = fromDrag && 0f in range && abs(rawNext) <= step * 0.6f
        val next = if (snappedZero) 0f else hearthQuantizeSlider(rawNext, range, step)
        dragValue = next
        if (force || next != lastEmitted) {
            val prev = lastEmitted
            lastEmitted = next
            val crossedZero = 0f in range && ((prev < 0f && next >= 0f) || (prev > 0f && next <= 0f) || (prev != 0f && next == 0f))
            val bucket = ((next - range.start) / span * 16f).toInt()
            if (crossedZero) {
                haptic.hearthTick()
                lastHapticBucket = bucket
            } else if (fromDrag && bucket != lastHapticBucket) {
                lastHapticBucket = bucket
                haptic.hearthTick()
            }
            callback(next)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showHeader) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    label,
                    style = HearthType.label,
                    color = if (dragging) HearthColors.ember else HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (onEditValue != null)
                    HearthButton(
                        valueText,
                        onEditValue,
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
                else HearthTimecode(valueText)
            }
        }
        HearthMediaLtr {
            Canvas(
                Modifier.fillMaxWidth()
                    .height(44.dp)
                    .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                    .semantics {
                        contentDescription = label
                        stateDescription = valueText
                        progressBarRangeInfo = ProgressBarRangeInfo(shownValue, range)
                        if (!enabled) disabled()
                        else
                            setProgress {
                                val next = hearthQuantizeSlider(it, range, step)
                                lastEmitted = next
                                callback(next)
                                true
                            }
                    }
                    .onKeyEvent {
                        if (!enabled || it.type != KeyEventType.KeyDown) false
                        else
                            when (it.key) {
                                Key.DirectionLeft -> {
                                    val next = hearthQuantizeSlider(shownValue - step, range, step)
                                    lastEmitted = next
                                    callback(next)
                                    true
                                }
                                Key.DirectionRight -> {
                                    val next = hearthQuantizeSlider(shownValue + step, range, step)
                                    lastEmitted = next
                                    callback(next)
                                    true
                                }
                                else -> false
                            }
                    }
                    .focusable(enabled)
                    .pointerInput(range, step, enabled) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (enabled && 0f in range && currentValue != 0f) {
                                    haptic.hearthConfirm()
                                    dragValue = 0f
                                    lastEmitted = 0f
                                    callback(0f)
                                }
                            },
                            onTap = {
                                haptic.hearthTick()
                                update(it.x, force = true)
                            },
                        )
                    }
                    .pointerInput(range, step, enabled) {
                        var dragStartValue = currentValue
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragStartValue = currentValue
                                dragging = true
                                lastHapticBucket = Int.MIN_VALUE
                                haptic.hearthTick()
                                update(it.x, force = true, fromDrag = true)
                            },
                            onDragEnd = { dragging = false },
                            onDragCancel = {
                                dragging = false
                                dragValue = dragStartValue
                                lastEmitted = dragStartValue
                                callback(dragStartValue)
                            },
                        ) { change, _ ->
                            change.consume()
                            update(change.position.x, fromDrag = true)
                        }
                    }
            ) {
                val mid = size.height / 2f
                val trackInset = trackInsetPx
                val usableWidth = (size.width - trackInset * 2f).coerceAtLeast(1f)
                val span = range.endInclusive - range.start
                val zero = if (0f in range) -range.start / span else 0f
                val fraction = ((shownValue - range.start) / span).coerceIn(0f, 1f)
                val zeroX = trackInset + usableWidth * zero
                val thumbX = trackInset + usableWidth * fraction
                val activeLow = minOf(zeroX, thumbX)
                val activeHigh = maxOf(zeroX, thumbX)
                // Inline inspector rows retain the zero detent without crowding short tracks.
                if (!compactTrack) for (i in 0..32) {
                    val x = trackInset + usableWidth * i / 32f
                    val major = i % 8 == 0
                    val inActive = x in activeLow..activeHigh && abs(thumbX - zeroX) > 2f
                    val half = if (major) 7.dp.toPx() else 3.dp.toPx()
                    drawLine(
                        when {
                            inActive -> HearthColors.ember.copy(alpha = if (major) .72f else .42f)
                            major -> HearthColors.textTertiary.copy(alpha = .55f)
                            else -> HearthColors.line.copy(alpha = .75f)
                        },
                        Offset(x, mid - half),
                        Offset(x, mid + half),
                        if (major) 1.5.dp.toPx() else 1.dp.toPx(),
                        StrokeCap.Round,
                    )
                }
                val tint = HearthColors.ember.copy(alpha = if (enabled) 1f else .38f)
                drawLine(
                    HearthColors.surface4,
                    Offset(trackInset, mid),
                    Offset(trackInset + usableWidth, mid),
                    3.dp.toPx(),
                    StrokeCap.Round,
                )
                drawLine(
                    tint,
                    Offset(zeroX, mid),
                    Offset(thumbX, mid),
                    if (dragging) 4.dp.toPx() else 3.5.dp.toPx(),
                    StrokeCap.Round,
                )
                if (0f in range) {
                    val atZero = abs(shownValue) < step * 0.5f
                    drawCircle(
                        if (atZero) HearthColors.ember else HearthColors.textTertiary,
                        if (atZero) 3.dp.toPx() else 2.5.dp.toPx(),
                        Offset(zeroX, mid),
                    )
                }
                if (compactTrack && !dragging) {
                    drawCircle(
                        if (thumbX != zeroX) tint else HearthColors.textSecondary,
                        6.dp.toPx(), Offset(thumbX, mid),
                    )
                    return@Canvas
                }
                drawCircle(
                    if (dragging) HearthColors.ember.copy(alpha = .24f) else HearthColors.surface3,
                    12.dp.toPx() * haloScale,
                    Offset(thumbX, mid),
                )
                drawCircle(
                    HearthColors.textPrimary.copy(alpha = if (enabled) 1f else .5f),
                    8.5.dp.toPx() * thumbScale,
                    Offset(thumbX, mid),
                )
                drawCircle(tint, 5.5.dp.toPx() * thumbScale, Offset(thumbX, mid))
            }
        }
    }
}
