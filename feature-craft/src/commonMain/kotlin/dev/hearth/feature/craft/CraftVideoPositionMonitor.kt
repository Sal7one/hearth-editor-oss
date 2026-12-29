package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** The preview may be downsampled. Only the sequence dimensions define Motion units. */
internal data class CraftVideoPositionFrame(val bounds: Rect, val width: Int, val height: Int) {
    fun anchor(point: CraftVideoPosition) = Offset(
        bounds.left + (point.x * bounds.width / width).toFloat(),
        bounds.top + (point.y * bounds.height / height).toFloat(),
    )

    // Motion is a point. FilmCraft paragraph titles store the top-left of their box
    // and only accept integer coordinates, even on an odd-sized sequence.
    fun centeredAnchor(title: CraftVideoTitleDraft?): CraftVideoPosition {
        val x = (width - (title?.boxWidth ?: 0)) * .5
        val y = (height - (title?.boxHeight ?: 0)) * .5
        return if (title == null) CraftVideoPosition(x, y)
        else CraftVideoPosition(x.roundToInt().toDouble(), y.roundToInt().toDouble())
    }

    // Always measure from pointer down. A snapped coordinate never becomes the next delta's origin.
    fun drag(
        origin: CraftVideoPosition, delta: Offset, fine: Boolean, snapPx: Float,
        title: CraftVideoTitleDraft? = null,
    ): CraftVideoPosition? {
        if (bounds.isEmpty || width <= 0 || height <= 0) return null
        val center = centeredAnchor(title)
        fun axis(base: Double, motion: Float, extent: Float, pixels: Int, target: Double): Double {
            val next = base + motion.toDouble() * pixels / extent * (if (fine) .25 else 1.0)
            return if (!fine && motion != 0f && abs(next - target) * extent / pixels <= snapPx) target else next
        }
        val point = CraftVideoPosition(
            axis(origin.x, delta.x, bounds.width, width, center.x),
            axis(origin.y, delta.y, bounds.height, height, center.y),
        )
        if (!validPosition(point)) return null
        return if (title == null) point else titleAnchor(point, title)
    }
}

internal fun craftMovableTitle(state: CraftWorkspaceState): CraftVideoTitleDraft? {
    val context = state.videoTitleContext ?: return null
    val draft = state.videoTitleDraft ?: return null
    if (state.panel != CraftPanel.TEXT || state.photo || state.busy || state.playing || state.exportActive ||
        state.gainAuditionActive || !state.timelineSeekReady || state.draftCount != 1 || !state.previewReady ||
        state.previewBusy || context.sequenceId != state.activeVideoSequenceId || context.time != state.time ||
        context.width != state.width || context.height != state.height) return null
    return craftVideoTitlePlan(context, state.revision, draft)?.draft
}

internal fun CraftVideoPositionFrame.titleAnchor(point: CraftVideoPosition, title: CraftVideoTitleDraft) =
    CraftVideoPosition(
        point.x.roundToInt().coerceIn(0, width - (title.boxWidth ?: 0)).toDouble(),
        point.y.roundToInt().coerceIn(0, height - (title.boxHeight ?: 0)).toDouble(),
    )

/** The frame is already composited. Move only the anchor until FilmCraft renders the draft. */
@Composable
internal fun CraftVideoPositionMonitor(
    state: CraftWorkspaceState,
    clipId: String?,
    viewport: IntSize,
    imageWidth: Int,
    imageHeight: Int,
    onAction: (CraftAction) -> Unit,
) {
    var fine by rememberSaveable(state.projectId, clipId) { mutableStateOf(false) }
    if (state.width <= 0 || state.height <= 0 || state.previewBusy ||
        (state.draftCount > 0 && !state.previewReady)) return
    val title = remember(state) { craftMovableTitle(state) }
    val origin = when {
        title != null -> CraftVideoPosition(title.x.toDouble(), title.y.toDouble())
        state.panel == CraftPanel.TIMELINE && clipId != null -> craftEditableVideoPosition(state, clipId)
        else -> null
    } ?: return
    val frame = remember(viewport, imageWidth, imageHeight, state.width, state.height) {
        photoFittedCanvasRect(viewport.width.toFloat(), viewport.height.toFloat(), imageWidth, imageHeight)
            ?.let { CraftVideoPositionFrame(it, state.width, state.height) }
    } ?: return
    val bounds = frame.bounds
    val clip = state.clips.singleOrNull { it.selected && it.id == clipId }
    val motion = remember(state, clip) { clip?.let { editableVideoMotion(state, it) } }
    val dispatch by rememberUpdatedState(onAction)
    var transform by remember { mutableStateOf<VideoMotionGesture?>(null) }
    var fingers by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    var live by remember { mutableStateOf<CraftVideoPosition?>(null) }
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.matchParentSize().hearthTag("craft.video.position.monitor")
                .pointerInput(
                    state.projectId, state.activeVideoSequenceId, state.revision, state.time,
                    state.videoParameterDrafts, clipId, title, origin, frame, fine, motion,
                ) {
                    val snapPx = 6.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (!bounds.contains(down.position)) return@awaitEachGesture
                        var dragging = false
                        try {
                            while (true) {
                                val contacts = awaitPointerEvent().changes
                                if (contacts.any { it.isConsumed }) break
                                if (contacts.size == 2 && clip != null && motion != null) {
                                    // Once pinching, never fall back to a drag when the first finger lifts.
                                    live = null
                                    val first = contacts.singleOrNull { it.id == down.id } ?: break
                                    val second = contacts.single { it.id != down.id }
                                    val start = second.position - first.position
                                    if (contacts.any { !it.pressed || !bounds.contains(it.position) } ||
                                        start.getDistance() < 16.dp.toPx()) break
                                    contacts.forEach { it.consume() }
                                    while (true) {
                                        val pair = awaitPointerEvent().changes
                                        if (pair.size != 2 || pair.any { it.isConsumed }) break
                                        val a = pair.singleOrNull { it.id == first.id } ?: break
                                        val b = pair.singleOrNull { it.id == second.id } ?: break
                                        val current = b.position - a.position
                                        if ((current - start).getDistance() > viewConfiguration.touchSlop || transform != null) {
                                            val next = motion.transform(start, current, fine) ?: break
                                            transform = next
                                            fingers = a.position to b.position
                                        }
                                        val released = a.changedToUp() || b.changedToUp()
                                        pair.forEach { it.consume() }
                                        if (released) {
                                            transform?.let { motion.changes(clip, it).forEach(dispatch) }
                                            break
                                        }
                                        if (!a.pressed || !b.pressed) break
                                    }
                                    break
                                }
                                val change = contacts.singleOrNull() ?: break
                                if (change.id != down.id || change.isConsumed) break
                                val delta = change.position - down.position
                                if (!dragging && delta.getDistance() > viewConfiguration.touchSlop) dragging = true
                                if (!dragging && change.pressed) continue
                                if (!dragging) break
                                val next = frame.drag(origin, delta, fine, snapPx, title) ?: break
                                if (change.changedToUp()) {
                                    if (next != origin && title != null) {
                                        dispatch(CraftAction.SetVideoTitle(title.copy(x = next.x.toInt(), y = next.y.toInt())))
                                    } else if (next != origin && clipId != null) {
                                        val key = CraftVideoParameterKey(clipId, CraftVideoProperty.POSITION)
                                        dispatch(CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Position(next)))
                                    }
                                    break
                                }
                                if (!change.pressed) break
                                change.consume()
                                live = next
                            }
                        } finally {
                            transform = null
                            fingers = null
                            live = null
                        }
                    }
                },
        ) {
            val point = live ?: origin
            val anchor = frame.anchor(point)
            if (live != null && title?.boxWidth != null && title.boxHeight != null) {
                val box = Size(
                    bounds.width * title.boxWidth / frame.width,
                    bounds.height * title.boxHeight / frame.height,
                )
                drawRect(Color.Black.copy(alpha = .6f), anchor, box, style = Stroke(3.dp.toPx()))
                drawRect(Color.White, anchor, box, style = Stroke(1.dp.toPx()))
            }
            if (live != null && !fine) {
                val center = frame.centeredAnchor(title)
                if (point.x == center.x)
                    drawLine(HearthColors.ember, bounds.topCenter, bounds.bottomCenter, 1.dp.toPx())
                if (point.y == center.y)
                    drawLine(HearthColors.ember, bounds.centerLeft, bounds.centerRight, 1.dp.toPx())
            }
            fingers?.let { (a, b) ->
                drawLine(Color.Black.copy(alpha = .65f), a, b, 4.dp.toPx())
                drawLine(HearthColors.ember, a, b, 2.dp.toPx())
                drawCircle(Color.White, 6.dp.toPx(), a)
                drawCircle(Color.White, 6.dp.toPx(), b)
            }
            if (bounds.contains(anchor)) {
                drawCircle(Color.Black.copy(alpha = .65f), 10.dp.toPx(), anchor)
                drawCircle(HearthColors.ember, 8.dp.toPx(), anchor, style = Stroke(2.dp.toPx()))
                drawCircle(Color.White, 2.dp.toPx(), anchor)
            }
        }
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (fine) state.text("¼× Fine", "¼× دقيق", "¼× 微调")
                else state.text("1× Drag", "1× سحب", "1× 拖动"),
                Modifier.clip(HearthShapes.pill)
                    .background(if (fine) HearthColors.ember else HearthColors.background.copy(alpha = .86f))
                    .clickable(role = Role.Button) { fine = !fine }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .hearthTag("craft.video.position.speed"),
                style = HearthType.clipLabel,
                color = if (fine) HearthColors.background else HearthColors.ember,
            )
            val label = live?.let { "X ${it.x.roundToInt()} · Y ${it.y.roundToInt()} px" }
                ?: transform?.let { value ->
                    listOfNotNull(value.scale?.let { "$it%" }, value.rotation?.let { "$it°" }).joinToString(" · ")
                }
                ?: when {
                    motion?.scale != null && motion.rotation != null -> state.text("Pinch · twist", "قرّب · دوّر", "捏合 · 旋转")
                    motion?.scale != null -> state.text("Pinch to scale", "قرّب لتغيير الحجم", "捏合缩放")
                    motion?.rotation != null -> state.text("Twist to rotate", "دوّر بإصبعين", "双指旋转")
                    else -> null
                }
            if (label != null) {
                Text(
                    label,
                    Modifier.padding(start = 6.dp).background(HearthColors.background.copy(alpha = .86f), HearthShapes.pill)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    style = HearthType.clipLabel,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}
