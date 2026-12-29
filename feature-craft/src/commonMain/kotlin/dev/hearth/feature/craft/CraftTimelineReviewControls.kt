package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthTag
import kotlin.math.abs
import kotlin.math.roundToLong

private const val REVIEW_TICKS_PER_SECOND = 254_016_000_000L
private const val RANGE_TAG = "craft.assistant.timeline.range"
private val rangeTrackInset = 10.dp

private enum class ReviewRangeEdge(val tag: String) {
    FROM("from"),
    TO("to"),
}

private data class ReviewFrameRange(val from: Long, val to: Long) {
    fun boundary(edge: ReviewRangeEdge): Long = if (edge == ReviewRangeEdge.FROM) from else to

    fun move(edge: ReviewRangeEdge, frame: Long): ReviewFrameRange =
        if (edge == ReviewRangeEdge.FROM) copy(from = frame) else copy(to = frame)
}

private data class ReviewClipFrames(
    val start: Long,
    val count: Long,
    val ticksPerFrame: Long,
    val minimumFrames: Long,
) {
    fun tick(frame: Long): Long = start + frame * ticksPerFrame

    // FilmCraft needs two frames on either side of an internal cut.
    fun canPlaceBoundary(frame: Long): Boolean =
        frame == 0L || frame == count || (frame >= 2 && count - frame >= 2)

    fun nudge(range: ReviewFrameRange, edge: ReviewRangeEdge, direction: Long): ReviewFrameRange? {
        val limits = bounds(range, edge)
        val frame = range.boundary(edge)
        if ((direction < 0 && frame == limits.first) || (direction > 0 && frame == limits.last)) return null
        return findBoundary(frame + direction, limits, direction)?.let { range.move(edge, it) }
    }

    fun drag(range: ReviewFrameRange, edge: ReviewRangeEdge, deltaFraction: Double): ReviewFrameRange {
        val limits = bounds(range, edge)
        val origin = range.boundary(edge)
        val delta = (count.toDouble() * deltaFraction).roundToLong()
            .coerceIn(limits.first - origin, limits.last - origin)
        val frame = origin + delta
        // Match the native projection at the two unsplittable positions adjacent to the ends.
        val outward = if (frame == 1L) -1L else 1L
        val target = findBoundary(frame, limits, outward) ?: findBoundary(frame, limits, -outward)
        return target?.let { range.move(edge, it) } ?: range
    }

    private fun bounds(range: ReviewFrameRange, edge: ReviewRangeEdge): LongRange =
        if (edge == ReviewRangeEdge.FROM) 0L..(range.to - minimumFrames)
        else (range.from + minimumFrames)..count

    private fun findBoundary(candidate: Long, limits: LongRange, direction: Long): Long? {
        var frame = candidate
        while (frame in limits) {
            if (canPlaceBoundary(frame)) return frame
            frame += direction
        }
        return null
    }
}

/**
 * The review supplies a frame-aligned clip and an exclusive range. During a drag the controls
 * display a local draft. Releasing a changed drag or pressing a nudge requests one new preview.
 * Use a [gestureKey] that identifies the step and clip for the lifetime of a review.
 */
@Composable
fun CraftTimelineReviewRange(
    clipLabel: String,
    clipStartTicks: Long,
    clipEndExclusiveTicks: Long,
    ticksPerFrame: Long,
    fromTicks: Long,
    toExclusiveTicks: Long,
    language: AppLanguage,
    enabled: Boolean,
    onRange: (fromTicks: Long, toExclusiveTicks: Long) -> Unit,
    modifier: Modifier = Modifier,
    gestureKey: Any? = null,
    minimumFrames: Long = 1,
) {
    if (
        ticksPerFrame <= 0 ||
        clipStartTicks < 0 ||
        clipEndExclusiveTicks <= clipStartTicks ||
        fromTicks < clipStartTicks ||
        toExclusiveTicks > clipEndExclusiveTicks ||
        fromTicks >= toExclusiveTicks
    ) {
        return
    }
    val length = clipEndExclusiveTicks - clipStartTicks
    val localFrom = fromTicks - clipStartTicks
    val localTo = toExclusiveTicks - clipStartTicks
    if (length % ticksPerFrame != 0L || localFrom % ticksPerFrame != 0L || localTo % ticksPerFrame != 0L) return
    val clip = ReviewClipFrames(clipStartTicks, length / ticksPerFrame, ticksPerFrame, minimumFrames)
    val range = ReviewFrameRange(localFrom / ticksPerFrame, localTo / ticksPerFrame)
    if (
        minimumFrames !in 1L..(range.to - range.from) ||
        !clip.canPlaceBoundary(range.from) ||
        !clip.canPlaceBoundary(range.to)
    ) {
        return
    }

    var dragRange by remember(gestureKey, clip, enabled, range) { mutableStateOf<ReviewFrameRange?>(null) }
    val displayed = dragRange ?: range
    val latestRange by rememberUpdatedState(range)
    val setDragRange by rememberUpdatedState<(ReviewFrameRange?) -> Unit>({ dragRange = it })
    val updateRange by rememberUpdatedState(onRange)
    val trackGestures = if (enabled) {
        Modifier.pointerInput(gestureKey, clip) {
            fun inset() = rangeTrackInset.toPx().toDouble().coerceAtMost(size.width / 2.0)
            fun span() = (size.width - 2 * inset()).coerceAtLeast(1.0)
            var initial = latestRange
            var edge = ReviewRangeEdge.FROM
            var delta = 0.0
            detectHorizontalDragGestures(
                onDragStart = { touch ->
                    initial = latestRange
                    val fraction = ((touch.x - inset()) / span()).coerceIn(0.0, 1.0)
                    val position = fraction * clip.count
                    edge =
                        if (abs(position - initial.from) <= abs(position - initial.to)) ReviewRangeEdge.FROM
                        else ReviewRangeEdge.TO
                    delta = 0.0
                    setDragRange(initial)
                },
                onDragEnd = {
                    val changed = clip.drag(initial, edge, delta / span())
                    setDragRange(null)
                    if (changed != initial && initial == latestRange) {
                        updateRange(clip.tick(changed.from), clip.tick(changed.to))
                    }
                },
                onDragCancel = { setDragRange(null) },
            ) { _, amount ->
                if (amount.isFinite() && initial == latestRange) {
                    delta += amount.toDouble()
                    setDragRange(clip.drag(initial, edge, delta / span()))
                }
            }
        }
    } else Modifier

    Column(modifier.fillMaxWidth().hearthTag(RANGE_TAG)) {
        Text(
            clipLabel,
            Modifier.hearthTag("$RANGE_TAG.clip"),
            style = HearthType.label,
            color = HearthColors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Canvas(
            Modifier.fillMaxWidth().height(44.dp).hearthTag("$RANGE_TAG.track").then(trackGestures),
        ) {
            val inset = rangeTrackInset.toPx().coerceAtMost(size.width / 2)
            val span = size.width - 2 * inset
            val y = center.y
            fun x(frame: Long): Float = inset + (span * (frame.toDouble() / clip.count)).toFloat()
            val from = x(displayed.from)
            val to = x(displayed.to)
            val tint = HearthColors.video.copy(alpha = if (enabled) 1f else .55f)
            drawLine(
                HearthColors.line,
                Offset(inset, y),
                Offset(size.width - inset, y),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(tint, Offset(from, y), Offset(to, y), strokeWidth = 4.dp.toPx())
            val handle = Size(8.dp.toPx(), 24.dp.toPx())
            for (position in listOf(from, to)) {
                drawRoundRect(
                    tint,
                    topLeft = Offset(position - handle.width / 2, y - handle.height / 2),
                    size = handle,
                    cornerRadius = CornerRadius(handle.width / 2),
                )
            }
        }
        for (edge in ReviewRangeEdge.entries) {
            val previous = clip.nudge(range, edge, -1)
            val next = clip.nudge(range, edge, 1)
            val canNudge = enabled && dragRange == null
            TimelineReviewBoundary(
                edge,
                clip.tick(displayed.boundary(edge)),
                language,
                earlier = previous?.takeIf { canNudge }?.let { { onRange(clip.tick(it.from), clip.tick(it.to)) } },
                later = next?.takeIf { canNudge }?.let { { onRange(clip.tick(it.from), clip.tick(it.to)) } },
            )
        }
    }
}

@Composable
private fun TimelineReviewBoundary(
    edge: ReviewRangeEdge,
    tick: Long,
    language: AppLanguage,
    earlier: (() -> Unit)?,
    later: (() -> Unit)?,
) {
    val start = edge == ReviewRangeEdge.FROM
    val tag = "$RANGE_TAG.${edge.tag}"
    Row(
        Modifier.fillMaxWidth().hearthTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (start) language.timelineReviewText("From", "من", "起点")
                else language.timelineReviewText("To (exclusive)", "إلى (غير شامل)", "终点（不含）"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Text(
                reviewTimecode(tick),
                Modifier.hearthTag("$tag.timecode"),
                style = HearthType.numeric,
                color = HearthColors.textPrimary,
            )
        }
        HearthIconButton(
            HearthIconName.Remove,
            if (start) language.timelineReviewText("Move start earlier", "قدّم البداية", "提前起点")
            else language.timelineReviewText("Move end earlier", "قدّم النهاية", "提前终点"),
            { earlier?.invoke() },
            Modifier.hearthTag("$tag.minus"),
            enabled = earlier != null,
        )
        HearthIconButton(
            HearthIconName.Add,
            if (start) language.timelineReviewText("Move start later", "أخّر البداية", "推迟起点")
            else language.timelineReviewText("Move end later", "أخّر النهاية", "推迟终点"),
            { later?.invoke() },
            Modifier.hearthTag("$tag.plus"),
            enabled = later != null,
        )
    }
}

private fun reviewTimecode(ticks: Long): String {
    val seconds = ticks / REVIEW_TICKS_PER_SECOND
    val millis = ticks % REVIEW_TICKS_PER_SECOND * 1000 / REVIEW_TICKS_PER_SECOND
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}.${millis.toString().padStart(3, '0')}"
}

private fun AppLanguage.timelineReviewText(en: String, ar: String, zh: String): String =
    when (this) {
        AppLanguage.AR -> ar
        AppLanguage.ZH -> zh
        else -> en
    }
