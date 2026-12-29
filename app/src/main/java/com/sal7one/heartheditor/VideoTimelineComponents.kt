package com.sal7one.heartheditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Source-space trim geometry. Zoom is anchored to the fixed centre playhead. */
internal data class VideoTimelineGeometry(
    val durationUs: Long,
    val playheadUs: Long,
    val widthPx: Float,
    val paddingPx: Float,
    val zoom: Float,
) {
    init {
        require(durationUs > 0 && zoom > 0)
    }

    private val pixelsPerUs: Double
        get() = (widthPx - 2 * paddingPx).coerceAtLeast(1f).toDouble() * zoom / durationUs

    fun xAt(timeUs: Long): Float =
        (widthPx / 2.0 + (timeUs.toDouble() - playheadUs) * pixelsPerUs).toFloat()

    fun deltaUs(deltaPx: Float): Long = (deltaPx / pixelsPerUs).roundToLong()

    fun timeAt(x: Float): Long =
        playheadUs + deltaUs(x - widthPx / 2).coerceIn(-playheadUs, durationUs - playheadUs)

    fun pan(deltaPx: Float): Long = timeAt(widthPx / 2 - deltaPx)
}

/**
 * No inferred frame rate: drag precision is microseconds; source playback seeking is approximate.
 */
internal fun constrainedTrimEdge(
    startUs: Long,
    endUs: Long,
    durationUs: Long,
    start: Boolean,
    deltaUs: Long,
): Long {
    val original = if (start) startUs else endUs
    val lower = if (start) 0 else startUs + 1
    val upper = if (start) endUs - 1 else durationUs
    return original + deltaUs.coerceIn(lower - original, upper - original)
}

@Composable
internal fun VideoSourceTimeline(
    zoomState: MutableFloatState,
    durationUs: Long,
    startUs: Long,
    endUs: Long,
    playheadUs: Long,
    title: String,
    selected: Boolean,
    editable: Boolean,
    onSelected: () -> Unit,
    onScrub: (Long) -> Unit,
    onRange: (Long, Long, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Replaces "Source range" when the ruler shows output time (the V1 sequence). */
    rangeLabel: String? = null,
) {
    var width by remember { mutableFloatStateOf(1f) }
    var zoom by zoomState
    val density = LocalDensity.current
    val handleWidth = with(density) { 44.dp.toPx() }
    val geometry = VideoTimelineGeometry(durationUs, playheadUs, width, handleWidth, zoom)
    val latestGeometry by rememberUpdatedState(geometry)
    val latestScrub by rememberUpdatedState(onScrub)
    val latestRange by rememberUpdatedState(onRange)
    val latestStart by rememberUpdatedState(startUs)
    val latestEnd by rememberUpdatedState(endUs)
    val rulerLabel = stringResource(R.string.video_source_ruler)
    val previous = stringResource(R.string.video_previous_second)
    val next = stringResource(R.string.video_next_second)
    val earlier = stringResource(R.string.video_edge_earlier)
    val later = stringResource(R.string.video_edge_later)
    val startLabel = stringResource(R.string.video_trim_start)
    val endLabel = stringResource(R.string.video_trim_end)
    val seconds = stringResource(R.string.video_seconds_short)
    val zoomIn = stringResource(R.string.video_zoom_in)
    val zoomOut = stringResource(R.string.video_zoom_out)
    val zoomLevel = stringResource(R.string.video_zoom_level, zoom)
    val zoomValue = stringResource(R.string.video_zoom_value, zoom)
    val measurer = rememberTextMeasurer()
    val fontScale = density.fontScale.coerceAtMost(1.3f) / density.fontScale
    val rulerStyle =
        HearthType.numeric.copy(
            fontSize = (10 * fontScale).sp,
            lineHeight = (14 * fontScale).sp,
            color = HearthColors.textSecondary,
        )
    val clipStyle =
        HearthType.clipLabel.copy(
            fontSize = (11.5 * fontScale).sp,
            lineHeight = (14 * fontScale).sp,
        )

    Column(
        modifier
            .background(HearthColors.surface1, RoundedCornerShape(16.dp))
            .padding(vertical = 8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    rangeLabel ?: stringResource(R.string.video_source_range),
                    color = HearthColors.textSecondary,
                    style = HearthType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(zoomValue, color = HearthColors.ember, style = HearthType.numeric)
            }
            HearthIconButton(
                HearthIconName.Remove,
                zoomOut,
                { zoom = (zoom / 2).coerceAtLeast(0.5f) },
                modifier = Modifier.semantics { stateDescription = zoomLevel },
                enabled = zoom > 0.5f,
            )
            HearthIconButton(
                HearthIconName.Add,
                zoomIn,
                { zoom = (zoom * 2).coerceAtMost(32f) },
                modifier = Modifier.semantics { stateDescription = zoomLevel },
                enabled = zoom < 32f,
            )
            HearthButton(
                stringResource(R.string.video_fit),
                {
                    zoom = 1f
                    onScrub(durationUs / 2)
                },
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        }
        // Time and media geometry stay physically left-to-right in Arabic chrome as well.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(44.dp).height(130.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        HearthIcon(
                            HearthIconName.Video,
                            null,
                            Modifier.size(18.dp),
                            HearthColors.video,
                        )
                        Text("V1", color = HearthColors.video, style = HearthType.numeric)
                    }
                }
                Column(
                    Modifier.weight(1f).onSizeChanged { width = it.width.toFloat() }.clipToBounds()
                ) {
                    Canvas(
                        Modifier.fillMaxWidth()
                            .height(44.dp)
                            .semantics {
                                contentDescription = rulerLabel
                                stateDescription = "${formatVideoSeconds(playheadUs)} $seconds"
                                progressBarRangeInfo =
                                    ProgressBarRangeInfo(
                                        playheadUs.toFloat(),
                                        0f..durationUs.toFloat(),
                                    )
                                setProgress {
                                    onScrub(it.toLong().coerceIn(0, durationUs))
                                    true
                                }
                                customActions =
                                    listOf(
                                        CustomAccessibilityAction(previous) {
                                            onScrub((playheadUs - 1_000_000).coerceAtLeast(0))
                                            true
                                        },
                                        CustomAccessibilityAction(next) {
                                            onScrub(
                                                (playheadUs + 1_000_000).coerceAtMost(durationUs)
                                            )
                                            true
                                        },
                                    )
                            }
                            .onKeyEvent {
                                if (it.type != KeyEventType.KeyDown) false
                                else
                                    when (it.key) {
                                        Key.DirectionLeft -> {
                                            onScrub((playheadUs - 1_000_000).coerceAtLeast(0))
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            onScrub(
                                                (playheadUs + 1_000_000).coerceAtMost(durationUs)
                                            )
                                            true
                                        }
                                        else -> false
                                    }
                            }
                            .focusable()
                            .pointerInput(durationUs) {
                                detectTapGestures(
                                    onTap = { latestScrub(latestGeometry.timeAt(it.x)) },
                                    onDoubleTap = {
                                        zoom = 1f
                                        latestScrub(durationUs / 2)
                                    },
                                )
                            }
                            .pointerInput(durationUs) {
                                // A vertical one-finger swipe belongs to the outer inspector
                                // scroller. Capture only a horizontal scrub or a real pinch;
                                // detectTransformGestures captured both and trapped portrait
                                // scrolling when the touch started on the ruler.
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var accumulatedPan = Offset.Zero
                                    var accumulatedZoom = 1f
                                    var captured = false
                                    do {
                                        val event = awaitPointerEvent()
                                        if (event.changes.any { it.isConsumed }) break
                                        val pan = event.calculatePan()
                                        val zoomDelta = event.calculateZoom()
                                        accumulatedPan += pan
                                        accumulatedZoom *= zoomDelta
                                        if (!captured) {
                                            val intent =
                                                rulerGestureIntent(
                                                    accumulatedPan.x,
                                                    accumulatedPan.y,
                                                    abs(1f - accumulatedZoom) *
                                                        event.calculateCentroidSize(
                                                            useCurrent = false
                                                        ),
                                                    event.changes.count { it.pressed },
                                                    viewConfiguration.touchSlop,
                                                )
                                            if (intent == RulerGestureIntent.SCROLL) break
                                            captured = intent == RulerGestureIntent.SCRUB
                                        }
                                        if (captured) {
                                            if (
                                                zoomDelta.isFinite() &&
                                                    zoomDelta > 0f &&
                                                    zoomDelta != 1f
                                            )
                                                zoom = (zoom * zoomDelta).coerceIn(0.5f, 32f)
                                            if (pan.x != 0f) latestScrub(latestGeometry.pan(pan.x))
                                            event.changes.forEach {
                                                if (it.positionChanged()) it.consume()
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                    ) {
                        val visibleSpan = geometry.deltaUs(size.width).coerceAtLeast(1)
                        val rawStep = visibleSpan / 5.0
                        val base = 10.0.pow(floor(log10(rawStep.coerceAtLeast(1.0))))
                        val step =
                            (listOf(1.0, 2.0, 5.0, 10.0).first { it * base >= rawStep } * base)
                                .roundToLong()
                                .coerceAtLeast(1)
                        val first = ceil(geometry.timeAt(0f).toDouble() / step).toLong() * step
                        val last = geometry.timeAt(size.width)
                        var tick = first
                        var count = 0
                        while (tick <= last && count++ < 100) {
                            val x = geometry.xAt(tick)
                            drawLine(
                                HearthColors.line,
                                Offset(x, size.height - 10.dp.toPx()),
                                Offset(x, size.height),
                                1.dp.toPx(),
                            )
                            drawRulerTickLabel(
                                measurer = measurer,
                                label = formatVideoSeconds(tick),
                                tickX = x,
                                topPx = 2.dp.toPx(),
                                gapPx = 3.dp.toPx(),
                                style = rulerStyle,
                            )
                            if (Long.MAX_VALUE - step < tick) break
                            tick += step
                        }
                        drawLine(
                            HearthColors.ember,
                            Offset(size.width / 2, 24.dp.toPx()),
                            Offset(size.width / 2, size.height),
                            2.dp.toPx(),
                        )
                        drawRoundRect(
                            HearthColors.ember,
                            Offset(size.width / 2 - 4.dp.toPx(), 22.dp.toPx()),
                            Size(8.dp.toPx(), 7.dp.toPx()),
                            CornerRadius(2.dp.toPx()),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(88.dp)) {
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(Unit) {
                                detectTapGestures { onSelected() }
                            }
                        ) {
                            val left = geometry.xAt(startUs)
                            val right = geometry.xAt(endUs)
                            drawRoundRect(
                                Color(0xFF272B52),
                                Offset(left, 4.dp.toPx()),
                                Size((right - left).coerceAtLeast(1f), 76.dp.toPx()),
                                CornerRadius(8.dp.toPx()),
                            )
                            drawRoundRect(
                                if (selected) Color(0xFFFFF4EA) else HearthColors.video,
                                Offset(left, 4.dp.toPx()),
                                Size((right - left).coerceAtLeast(1f), 76.dp.toPx()),
                                CornerRadius(8.dp.toPx()),
                                style = Stroke(if (selected) 2.dp.toPx() else 1.dp.toPx()),
                            )
                            drawLine(
                                HearthColors.ember,
                                Offset(size.width / 2, 0f),
                                Offset(size.width / 2, size.height),
                                2.dp.toPx(),
                            )
                        }
                        val labelLeft = geometry.xAt(startUs).coerceAtLeast(0f)
                        val labelWidth =
                            (geometry.xAt(endUs).coerceAtMost(width) - labelLeft).coerceAtLeast(0f)
                        if (labelWidth > with(density) { 48.dp.toPx() }) {
                            Text(
                                title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = HearthColors.textPrimary,
                                style = clipStyle,
                                modifier =
                                    Modifier.offset { IntOffset(labelLeft.roundToInt(), 0) }
                                        .width(with(density) { labelWidth.toDp() })
                                        .padding(14.dp),
                            )
                        }
                        if (selected)
                            listOf(true, false).forEach { isStart ->
                                val edge = if (isStart) startUs else endUs
                                val x = geometry.xAt(edge)
                                val hitLeft = if (isStart) x - handleWidth else x
                                if (hitLeft >= 0 && hitLeft + handleWidth <= width) {
                                    TrimHandle(
                                        label = if (isStart) startLabel else endLabel,
                                        value = "${formatVideoSeconds(edge)} $seconds",
                                        start = isStart,
                                        enabled = editable,
                                        earlier = earlier,
                                        later = later,
                                        nudge = { delta ->
                                            val value =
                                                constrainedTrimEdge(
                                                    startUs,
                                                    endUs,
                                                    durationUs,
                                                    isStart,
                                                    delta,
                                                )
                                            onRange(
                                                if (isStart) value else startUs,
                                                if (isStart) endUs else value,
                                                isStart,
                                            )
                                        },
                                        modifier =
                                            Modifier.offset { IntOffset(hitLeft.roundToInt(), 0) }
                                                .pointerInput(isStart, editable, durationUs) {
                                                    if (!editable) return@pointerInput
                                                    awaitEachGesture {
                                                        val down =
                                                            awaitFirstDown(
                                                                requireUnconsumed = false
                                                            )
                                                        down.consume()
                                                        val originalStart = latestStart
                                                        val originalEnd = latestEnd
                                                        val dragGeometry = latestGeometry
                                                        var delta = 0f
                                                        var cancelled = false
                                                        try {
                                                            do {
                                                                val event = awaitPointerEvent()
                                                                if (
                                                                    event.changes.count {
                                                                        it.pressed
                                                                    } > 1
                                                                )
                                                                    cancelled = true
                                                                val change =
                                                                    event.changes.firstOrNull {
                                                                        it.id == down.id
                                                                    } ?: break
                                                                if (!cancelled) {
                                                                    delta +=
                                                                        change.position.x -
                                                                            change.previousPosition
                                                                                .x
                                                                    val value =
                                                                        constrainedTrimEdge(
                                                                            originalStart,
                                                                            originalEnd,
                                                                            durationUs,
                                                                            isStart,
                                                                            dragGeometry.deltaUs(
                                                                                delta
                                                                            ),
                                                                        )
                                                                    latestRange(
                                                                        if (isStart) value
                                                                        else originalStart,
                                                                        if (isStart) originalEnd
                                                                        else value,
                                                                        isStart,
                                                                    )
                                                                }
                                                                change.consume()
                                                            } while (
                                                                event.changes.any { it.pressed }
                                                            )
                                                        } catch (
                                                            cancel:
                                                                kotlinx.coroutines.CancellationException) {
                                                            cancelled = true
                                                            throw cancel
                                                        } finally {
                                                            if (cancelled)
                                                                latestRange(
                                                                    originalStart,
                                                                    originalEnd,
                                                                    isStart,
                                                                )
                                                        }
                                                    }
                                                },
                                    )
                                }
                            }
                    }
                }
            }
        }
        Text(
            // The output ruler has no selection: only its extent is summarised.
            if (rangeLabel != null)
                "${formatVideoSeconds(startUs)}–${formatVideoSeconds(endUs)} $seconds"
            else
                stringResource(
                    R.string.video_range_summary,
                    formatVideoSeconds(startUs),
                    formatVideoSeconds(endUs),
                    formatVideoSeconds(endUs - startUs),
                ),
            color = HearthColors.textSecondary,
            style = HearthType.caption,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun TrimHandle(
    label: String,
    value: String,
    start: Boolean,
    enabled: Boolean,
    earlier: String,
    later: String,
    nudge: (Long) -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier
            .width(44.dp)
            .height(88.dp)
            .semantics {
                contentDescription = label
                stateDescription = value
                if (!enabled) disabled()
                else
                    customActions =
                        listOf(
                            CustomAccessibilityAction(earlier) {
                                nudge(-100_000)
                                true
                            },
                            CustomAccessibilityAction(later) {
                                nudge(100_000)
                                true
                            },
                        )
            }
            .onKeyEvent {
                if (!enabled || it.type != KeyEventType.KeyDown) false
                else
                    when (it.key) {
                        Key.DirectionLeft -> {
                            nudge(-100_000)
                            true
                        }
                        Key.DirectionRight -> {
                            nudge(100_000)
                            true
                        }
                        else -> false
                    }
            }
            .focusable(enabled),
        contentAlignment = if (start) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier.width(14.dp)
                .height(76.dp)
                .background(
                    if (enabled) HearthColors.ember else HearthColors.textSecondary,
                    RoundedCornerShape(4.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(2.dp).height(24.dp).background(Color(0xFF1B0C04)))
        }
    }
}

/** Direction lock before capture prevents the ruler stealing the portrait parent's scroll. */
internal enum class RulerGestureIntent {
    WAIT,
    SCRUB,
    SCROLL,
}

internal fun rulerGestureIntent(
    panX: Float,
    panY: Float,
    pinchMotion: Float,
    pointers: Int,
    slop: Float,
): RulerGestureIntent =
    when {
        pointers >= 2 && pinchMotion > slop -> RulerGestureIntent.SCRUB
        abs(panX) > slop && abs(panX) >= abs(panY) -> RulerGestureIntent.SCRUB
        abs(panY) > slop && abs(panY) > abs(panX) -> RulerGestureIntent.SCROLL
        else -> RulerGestureIntent.WAIT
    }
