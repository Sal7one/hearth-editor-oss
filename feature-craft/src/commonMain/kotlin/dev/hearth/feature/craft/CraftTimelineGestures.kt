package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** The marker follows every pointer event. Bound decoder requests, always delivering the release. */
@Composable
internal fun Modifier.timelineRuler(
    state: CraftWorkspaceState, playhead: State<Long>, enabled: Boolean, frame: Long?, magnets: List<Long>,
    marker: MutableState<Long?>, onAction: (CraftAction) -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val action by rememberUpdatedState(onAction)
    val duration = state.duration
    val previewBusy by rememberUpdatedState(state.previewBusy)
    val ruler = hearthTag("craft.video.ruler")
    val accessible = if (enabled && frame != null && frame > 0 && duration > frame) {
        val last = (duration - 1) / frame
        ruler.semantics(mergeDescendants = true) {
            val current = (playhead.value / frame).coerceIn(0, last)
            contentDescription = state.text("Timeline ruler", "مسطرة الخط الزمني", "时间线标尺")
            stateDescription = state.text("Frame $current", "الإطار $current", "第 $current 帧")
            progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..last.toFloat())
            setProgress { index ->
                val target = timelineProgressTarget(index, duration, frame)
                if (target == null || (target == playhead.value && !state.playing)) false else {
                    action(CraftAction.Seek(target))
                    true
                }
            }
        }.onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val forward = when (event.key) {
                Key.DirectionLeft -> false
                Key.DirectionRight -> true
                else -> return@onKeyEvent false
            }
            if (!previewBusy && (state.timelineSeekReady || state.playing)) {
                craftTimelineFrameStep(playhead.value, duration, frame, forward)?.let { action(CraftAction.Seek(it)) }
            }
            true
        }.focusable()
    } else ruler
    return accessible.pointerInput(state.projectId, state.activeVideoSequenceId, state.revision, duration, frame, magnets, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val radius = timelineTouchTicks(8.dp.toPx(), size.width, duration)
            val scrub = TimelineScrub(down.uptimeMillis)
            var snapped: Long? = null
            try {
                var change = down
                do {
                    val tick = timelineTouchTicks(change.position.x, size.width, duration)
                    val edge = magnets.timelineMagnet(tick, radius)
                    if (change === down || (edge != null && edge != snapped)) haptic.hearthTick()
                    snapped = edge
                    val target = timelineSeekTick(edge ?: tick, duration, frame)
                    marker.value = target
                    if (scrub.needsSeek(target, change.uptimeMillis, released = !change.pressed, previewBusy = previewBusy)) {
                        action(CraftAction.Seek(target))
                    }
                    if (!change.pressed) break
                    val event = awaitPointerEvent()
                    change = event.changes.singleOrNull() ?: break
                    if (change.isConsumed || change.id != down.id) break
                    change.consume()
                } while (true)
            } finally {
                marker.value = null
            }
        }
    }
}

/** A second finger hands control to zoom. A cancelled drag never publishes a draft. */
@Composable
internal fun Modifier.timelineEdgeDrag(
    target: Any, fromStart: Boolean, railWidth: Dp, duration: Long,
    frames: (distance: Long, radius: Long) -> Int,
    onDrag: (Int) -> Unit, onRelease: (Int) -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val release by rememberUpdatedState(onRelease)
    return pointerInput(target, fromStart, duration, railWidth) {
        val pixels = railWidth.roundToPx()
        val radius = timelineTouchTicks(8.dp.toPx(), pixels, duration)
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var active = false
            var previous = 0
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.isConsumed || change.id != down.id) break
                    change.consume()
                    val dx = (change.position.x - down.position.x) * if (fromStart) 1 else -1
                    if (dx > viewConfiguration.touchSlop) active = true
                    if (active) {
                        val count = frames(timelineTouchTicks(dx, pixels, duration), radius)
                        if (count != previous) {
                            if (count > 0 && previous == 0) haptic.hearthTick()
                            previous = count
                            onDrag(count)
                        }
                    }
                    if (!change.pressed) {
                        if (previous > 0) release(previous)
                        break
                    }
                }
            } finally {
                onDrag(0)
            }
        }
    }
}

/** Only eligible, wide-enough clips get two independent touch targets. The inspector covers narrow clips. */
@Composable
internal fun CraftTimelineTrimHandles(
    state: CraftWorkspaceState, context: CraftVideoTrimContext, magnets: List<Long>,
    width: Dp, railWidth: Dp, onAction: (CraftAction) -> Unit, modifier: Modifier,
) {
    val action by rememberUpdatedState(onAction)
    var drag by remember(context) { mutableStateOf<CraftVideoTrimDraft?>(null) }
    fun stage(draft: CraftVideoTrimDraft) {
        if (craftVideoTrimPlan(context, state.revision, state.clips, draft) == null) return
        val params = craftVideoTrimParams(draft, context.audioPartnerId) ?: return
        action(CraftAction.Parameters(CRAFT_VIDEO_TRIM_COMMAND, params))
    }
    Box(modifier.width(width).fillMaxHeight()) {
        drag?.let { draft ->
            val removed = context.ticksPerFrame * draft.frames
            val fromStart = draft.edge == CraftVideoTrimEdge.START
            Box(
                Modifier.align(if (fromStart) Alignment.CenterStart else Alignment.CenterEnd)
                    .fillMaxHeight().width(width * (removed.toDouble() / context.duration).toFloat())
                    .background(HearthColors.ember.copy(alpha = .45f))
            )
            Text(
                state.text("−${draft.frames} fr", "−${draft.frames} إطار", "−${draft.frames} 帧"),
                Modifier.align(Alignment.Center).background(HearthColors.surface1, HearthShapes.field)
                    .padding(horizontal = 6.dp),
                color = HearthColors.textPrimary, style = HearthType.caption, maxLines = 1,
            )
        }
        CraftVideoTrimEdge.entries.forEach { edge ->
            val fromStart = edge == CraftVideoTrimEdge.START
            val label = if (fromStart) state.text("Trim start", "قص البداية", "修剪起点")
                else state.text("Trim end", "قص النهاية", "修剪终点")
            val oneFrame = state.text("Trim one frame", "قص إطار واحد", "修剪一帧")
            val align = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd
            Box(
                Modifier.align(align).width(44.dp).fillMaxHeight()
                    .semantics {
                        contentDescription = label
                        customActions = listOf(CustomAccessibilityAction(oneFrame) {
                            stage(CraftVideoTrimDraft(context.clipId, edge, 1))
                            true
                        })
                    }
                    .timelineEdgeDrag(
                        context to magnets, fromStart, railWidth, state.duration,
                        frames = { ticks, radius -> context.dragFrames(edge, ticks, magnets, radius) },
                        onDrag = { drag = if (it > 0) CraftVideoTrimDraft(context.clipId, edge, it) else null },
                        onRelease = { stage(CraftVideoTrimDraft(context.clipId, edge, it)) },
                    ),
                contentAlignment = align,
            ) {
                Box(
                    Modifier.padding(horizontal = 3.dp).width(8.dp).height(32.dp)
                        .background(HearthColors.ember, HearthShapes.field),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.width(2.dp).height(14.dp).background(HearthColors.surface1))
                }
            }
        }
    }
}
