package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal fun CraftWorkspaceState.canDragAudioFade(context: CraftAudioFadeContext): Boolean =
    panel == CraftPanel.AUDIO && !photo && !playing && !busy && !previewBusy && !gainAuditionActive &&
        gainAuditionExperimentalAvailable && timelineSeekReady && draftCount == 0 && stagedTools.isEmpty() &&
        !context.track.muted && tools.any { it.id == CRAFT_AUDIO_FADE_COMMAND && it.enabled && it.previewable } &&
        craftAudioTrackTargetValid(context.track, revision, clips, time)

/** Each longer fade includes every shorter range at the same edge. Compute once per inspection. */
internal fun CraftAudioFadeContext.maxDragFrames(edge: CraftAudioFadeEdge): Int {
    var low = 0
    var high = 120
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (craftAudioFadeRange(this, CraftAudioFadeDraft(track.clipId, edge, mid)) != null) low = mid
        else high = mid - 1
    }
    return low
}

internal fun fadeFrames(distance: Long, frame: Long, limit: Int): Int {
    if (distance <= 0 || frame <= 0 || limit !in 1..120) return 0
    val remainder = distance % frame
    return minOf(limit.toLong(), distance / frame + if (remainder >= frame - remainder) 1 else 0).toInt()
}

@Composable
internal fun CraftTimelineFadeHandles(
    state: CraftWorkspaceState, context: CraftAudioFadeContext, width: Dp, railWidth: Dp,
    onAction: (CraftAction) -> Unit, modifier: Modifier,
) {
    var drag by remember(context) { mutableStateOf<CraftAudioFadeDraft?>(null) }
    Box(modifier.width(width).fillMaxHeight()) {
        for (edge in CraftAudioFadeEdge.entries) {
            val limit = remember(context, edge) { context.maxDragFrames(edge) }
            if (limit == 0) continue
            val start = edge == CraftAudioFadeEdge.IN
            val align = if (start) Alignment.CenterStart else Alignment.CenterEnd
            val label = if (start) state.text("Fade in", "تلاشي للداخل", "淡入")
                else state.text("Fade out", "تلاشي للخارج", "淡出")
            fun draft(count: Int) = CraftAudioFadeDraft(context.track.clipId, edge, count)
            fun stage(count: Int): Boolean {
                val raw = craftAudioFadeParams(draft(count)) ?: return false
                if (!craftAudioFadeValid(context, state.revision, state.clips, state.time, raw)) return false
                onAction(CraftAction.Parameters(CRAFT_AUDIO_FADE_COMMAND, raw))
                return true
            }
            Box(
                Modifier.align(align).width(44.dp).fillMaxHeight()
                    .semantics {
                        contentDescription = label
                        customActions = listOf(CustomAccessibilityAction(state.text(
                            "Preview one frame", "معاينة إطار واحد", "预览一帧",
                        )) { stage(1) })
                    }
                    .timelineEdgeDrag(
                        context to state.time, start, railWidth, state.duration,
                        frames = { ticks, _ -> fadeFrames(ticks, context.ticksPerFrame, limit) },
                        onDrag = { drag = if (it > 0) draft(it) else null },
                        onRelease = { stage(it) },
                    ),
                contentAlignment = align,
            ) {
                Canvas(Modifier.size(24.dp).background(HearthColors.surface1, HearthShapes.field)) {
                    val a = Offset(size.width * .2f, size.height * if (start) .8f else .2f)
                    val b = Offset(size.width * .8f, size.height - a.y)
                    drawLine(HearthColors.ember, a, b, 2.dp.toPx())
                    drawCircle(HearthColors.ember, 3.dp.toPx(), if (start) b else a)
                }
            }
        }
        drag?.let { draft ->
            val start = draft.edge == CraftAudioFadeEdge.IN
            val ticks = context.ticksPerFrame * draft.frames
            val extent = width * (ticks.toDouble() / context.track.clipDuration).toFloat()
            Box(Modifier.align(if (start) Alignment.CenterStart else Alignment.CenterEnd)
                .width(extent).fillMaxHeight().background(HearthColors.ember.copy(alpha = .38f)))
            Text(state.text("${draft.frames} fr", "${draft.frames} إطار", "${draft.frames} 帧"),
                Modifier.align(Alignment.Center).background(HearthColors.surface1, HearthShapes.field)
                    .padding(horizontal = 4.dp),
                color = HearthColors.textPrimary, style = HearthType.caption, maxLines = 1)
        }
    }
}
