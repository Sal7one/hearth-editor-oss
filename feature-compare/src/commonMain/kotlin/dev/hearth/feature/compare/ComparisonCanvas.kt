package dev.hearth.feature.compare

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlin.math.abs

@Composable
fun ComparisonCanvas(
    session: ComparisonSession,
    imageA: ImageBitmap?,
    imageB: ImageBitmap?,
    language: AppLanguage,
    onChange: ((ComparisonSession) -> ComparisonSession) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onGestureChange: ((ComparisonSession) -> ComparisonSession) -> Unit = onChange,
    onGestureFinished: (Boolean) -> Unit = {},
) {
    val images = mapOf(CompareSlot.A to imageA, CompareSlot.B to imageB)
    when (session.layout) {
        CompareLayout.SIDE_BY_SIDE ->
            HearthMediaLtr {
                Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompareSlot.entries.forEach { slot ->
                        ComparisonPane(
                            session,
                            listOf(slot),
                            images,
                            language,
                            onGestureChange,
                            onGestureFinished,
                            Modifier.weight(1f).fillMaxHeight(),
                            enabled,
                        )
                    }
                }
            }
        CompareLayout.TOP_BOTTOM ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompareSlot.entries.forEach { slot ->
                    ComparisonPane(
                        session,
                        listOf(slot),
                        images,
                        language,
                        onGestureChange,
                        onGestureFinished,
                        Modifier.weight(1f).fillMaxWidth(),
                        enabled,
                    )
                }
            }
        CompareLayout.OVERLAY ->
            ComparisonPane(
                session,
                if (session.front == CompareSlot.B) listOf(CompareSlot.A, CompareSlot.B)
                else listOf(CompareSlot.B, CompareSlot.A),
                images,
                language,
                onGestureChange,
                onGestureFinished,
                modifier,
                enabled,
            )
    }
}

@Composable
private fun ComparisonPane(
    session: ComparisonSession,
    slots: List<CompareSlot>,
    images: Map<CompareSlot, ImageBitmap?>,
    language: AppLanguage,
    onChange: CompareChange,
    onGestureFinished: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    var extent by remember { mutableStateOf(IntSize(1, 1)) }
    val view =
        ComparisonViewport(
            extent.width.toDouble(),
            extent.height.toDouble(),
            session.imageA.width,
            session.imageA.height,
            session.zoom,
            session.panX,
            session.panY,
        )
    val rulerWidth = (42 * LocalDensity.current.fontScale.coerceAtMost(2f)).dp
    val rulerHeight = (28 * LocalDensity.current.fontScale.coerceAtMost(2f)).dp
    val guideMeasurer = rememberTextMeasurer()
    Column(modifier.background(HearthColors.surface1)) {
        Text(
            if (slots.size == 1)
                "${slots[0].name} · ${session.image(slots[0])?.let { "${it.width} × ${it.height}" } ?: language.compareText("Choose image", "اختر صورة", "选择图片")}"
            else
                language.compareText(
                    "Overlay · ${session.front.name} on top",
                    "تراكب · ${session.front.name} في الأعلى",
                    "叠加 · ${session.front.name} 在上",
                ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
            modifier = Modifier.padding(6.dp),
            maxLines = 1,
        )
        HearthMediaLtr {
            Row(Modifier.fillMaxWidth().height(rulerHeight)) {
                Box(
                    Modifier.width(rulerWidth).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        session.unit.symbol,
                        style = HearthType.caption,
                        color = HearthColors.photo,
                    )
                }
                CompareRuler(session, view, GuideAxis.VERTICAL, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.weight(1f)) {
                CompareRuler(
                    session,
                    view,
                    GuideAxis.HORIZONTAL,
                    Modifier.width(rulerWidth).fillMaxHeight(),
                )
                Canvas(
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .onSizeChanged { extent = it }
                        .hearthTag(
                            "compare.canvas.${slots.joinToString("") { it.name.lowercase() }}"
                        )
                        .semantics {
                            contentDescription =
                                language.compareText(
                                    "Comparison canvas. ${session.selected.name} selected. Two fingers pan and zoom. Guide positions can also be typed.",
                                    "لوحة المقارنة. ${session.selected.name} محددة. إصبعان للتحريك والتكبير. يمكن كتابة مواضع الخطوط.",
                                    "对比画布。已选择 ${session.selected.name}。双指平移缩放，也可输入参考线位置。",
                                )
                        }
                        .compareGestures(session, view, slots, enabled, onChange, onGestureFinished)
                ) {
                    clipRect {
                        drawRect(HearthColors.surface2)
                        val cell = 16.dp.toPx()
                        for (row in 0..(size.height / cell).toInt()) for (col in
                            0..(size.width / cell).toInt()) {
                            if ((row + col) % 2 == 0)
                                drawRect(
                                    HearthColors.surface3,
                                    Offset(col * cell, row * cell),
                                    Size(cell, cell),
                                )
                        }
                        slots.forEach { slot ->
                            val source = session.image(slot)
                            val bitmap = images[slot]
                            if (source != null && bitmap != null) {
                                val p = session.placement(slot)
                                val left = view.screenX(p.x).toFloat()
                                val top = view.screenY(p.y).toFloat()
                                withTransform({
                                    translate(left, top)
                                    scale(
                                        (view.scale * p.scale * source.width / bitmap.width)
                                            .toFloat(),
                                        (view.scale * p.scale * source.height / bitmap.height)
                                            .toFloat(),
                                        Offset.Zero,
                                    )
                                }) {
                                    drawImage(bitmap, alpha = p.opacity.toFloat())
                                }
                                if (slot == session.selected)
                                    drawRect(
                                        if (slot == CompareSlot.A) HearthColors.photo
                                        else HearthColors.video,
                                        Offset(left, top),
                                        Size(
                                            (source.width * p.scale * view.scale).toFloat(),
                                            (source.height * p.scale * view.scale).toFloat(),
                                        ),
                                        style = Stroke(1.5.dp.toPx()),
                                    )
                            }
                        }
                        val vertical = session.axis == GuideAxis.VERTICAL
                        listOf(session.line1, session.line2).forEachIndexed { index, world ->
                            val pos =
                                (if (vertical) view.screenX(world) else view.screenY(world))
                                    .toFloat()
                            val color = if (index == 0) HearthColors.photo else HearthColors.video
                            drawLine(
                                HearthColors.background,
                                if (vertical) Offset(pos, 0f) else Offset(0f, pos),
                                if (vertical) Offset(pos, size.height) else Offset(size.width, pos),
                                4.dp.toPx(),
                            )
                            drawLine(
                                color,
                                if (vertical) Offset(pos, 0f) else Offset(0f, pos),
                                if (vertical) Offset(pos, size.height) else Offset(size.width, pos),
                                1.5.dp.toPx(),
                            )
                            val center =
                                if (vertical) Offset(pos, 14.dp.toPx())
                                else Offset(14.dp.toPx(), pos)
                            drawCircle(color, 11.dp.toPx(), center)
                            val label =
                                guideMeasurer.measure(
                                    (index + 1).toString(),
                                    TextStyle(color = HearthColors.background, fontSize = 10.sp),
                                )
                            drawText(
                                label,
                                topLeft =
                                    Offset(
                                        center.x - label.size.width / 2f,
                                        center.y - label.size.height / 2f,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareRuler(
    session: ComparisonSession,
    view: ComparisonViewport,
    axis: GuideAxis,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val textStyle = TextStyle(color = HearthColors.textTertiary, fontSize = 9.sp)
    Canvas(modifier.background(HearthColors.surface1)) {
        val reference = session.copy(axis = axis)
        val horizontal = axis == GuideAxis.VERTICAL
        val start = reference.worldToUnit(if (horizontal) view.worldX(0.0) else view.worldY(0.0))
        val end =
            reference.worldToUnit(
                if (horizontal) view.worldX(view.width) else view.worldY(view.height)
            )
        if (start == null || end == null) {
            drawText(measurer, "—", Offset(4.dp.toPx(), 4.dp.toPx()), textStyle)
        } else {
            val ticks =
                rulerTicks(
                    start,
                    end,
                    if (horizontal) (size.width / 64.dp.toPx()).toInt().coerceIn(2, 12)
                    else (size.height / 50.dp.toPx()).toInt().coerceIn(2, 12),
                )
            for (tick in ticks) {
                val world = checkNotNull(reference.unitToWorld(tick))
                val pos = (if (horizontal) view.screenX(world) else view.screenY(world)).toFloat()
                drawLine(
                    HearthColors.line,
                    if (horizontal) Offset(pos, size.height) else Offset(size.width, pos),
                    if (horizontal) Offset(pos, size.height - 5.dp.toPx())
                    else Offset(size.width - 5.dp.toPx(), pos),
                    1.dp.toPx(),
                )
                val label = measurer.measure(compareNumber(tick), textStyle)
                val offset =
                    if (horizontal)
                        Offset(
                            (pos - label.size.width / 2f).coerceIn(
                                0f,
                                (size.width - label.size.width).coerceAtLeast(0f),
                            ),
                            2.dp.toPx(),
                        )
                    else
                        Offset(
                            2.dp.toPx(),
                            (pos - label.size.height / 2f).coerceIn(
                                0f,
                                (size.height - label.size.height).coerceAtLeast(0f),
                            ),
                        )
                drawText(label, topLeft = offset)
            }
        }
    }
}

/** Guide handles > selected image > two-pointer view. Recomposition cannot restart a drag. */
@Composable
private fun Modifier.compareGestures(
    session: ComparisonSession,
    view: ComparisonViewport,
    slots: List<CompareSlot>,
    enabled: Boolean,
    onChange: CompareChange,
    onGestureFinished: (Boolean) -> Unit,
): Modifier {
    val live by rememberUpdatedState(session)
    val callback by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onGestureFinished)
    val handle = with(LocalDensity.current) { 22.dp.toPx() }
    return pointerInput(slots, view.canvasWidth, view.canvasHeight, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val start = live
            fun viewport(s: ComparisonSession) =
                view.copy(
                    width = size.width.toDouble(),
                    height = size.height.toDouble(),
                    zoom = s.zoom,
                    panX = s.panX,
                    panY = s.panY,
                )
            val initialView = viewport(start)
            val vertical = start.axis == GuideAxis.VERTICAL
            val coordinate = if (vertical) down.position.x else down.position.y
            val d1 =
                abs(
                    coordinate -
                        (if (vertical) initialView.screenX(start.line1)
                        else initialView.screenY(start.line1))
                )
            val d2 =
                abs(
                    coordinate -
                        (if (vertical) initialView.screenX(start.line2)
                        else initialView.screenY(start.line2))
                )
            val guide = if (minOf(d1, d2) <= handle) if (d1 <= d2) 1 else 2 else 0
            val selectedImage = start.image(start.selected)
            val placement = start.placement(start.selected)
            val wx = initialView.worldX(down.position.x.toDouble())
            val wy = initialView.worldY(down.position.y.toDouble())
            val move =
                start.freeMove &&
                    start.selected in slots &&
                    selectedImage != null &&
                    wx >= placement.x &&
                    wy >= placement.y &&
                    wx <= placement.x + selectedImage.width * placement.scale &&
                    wy <= placement.y + selectedImage.height * placement.scale
            var owned = false
            var completed = false
            var multiTouch = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (event.changes.any { it.isConsumed }) break
                    if (pressed.isEmpty()) {
                        completed = true
                        break
                    }
                    if (pressed.size >= 2) {
                        owned = true
                        multiTouch = true
                        val old = event.calculateCentroid(useCurrent = false)
                        val now = event.calculateCentroid(useCurrent = true)
                        val factor = event.calculateZoom().toDouble()
                        if (
                            old != Offset.Unspecified &&
                                now != Offset.Unspecified &&
                                factor.isFinite()
                        ) {
                            callback { s ->
                                val v = viewport(s)
                                val zoom = (s.zoom * factor).coerceIn(1.0, 16.0)
                                val updated = v.copy(zoom = zoom)
                                s.copy(
                                    zoom = zoom,
                                    panX =
                                        ((now.x - (v.width - v.canvasWidth * updated.scale) / 2) /
                                                updated.scale - v.worldX(old.x.toDouble()))
                                            .coerceIn(-1e6, 1e6),
                                    panY =
                                        ((now.y - (v.height - v.canvasHeight * updated.scale) / 2) /
                                                updated.scale - v.worldY(old.y.toDouble()))
                                            .coerceIn(-1e6, 1e6),
                                )
                            }
                        }
                        event.changes.forEach { it.consume() }
                    } else if (!multiTouch && (guide != 0 || move)) {
                        val change = pressed[0]
                        if (
                            owned ||
                                (change.position - down.position).getDistance() >
                                    viewConfiguration.touchSlop
                        ) {
                            owned = true
                            val delta = change.position - change.previousPosition
                            callback { s ->
                                val v = viewport(s)
                                if (guide != 0) {
                                    val value =
                                        ((if (guide == 1) s.line1 else s.line2) +
                                                (if (vertical) delta.x else delta.y) / v.scale)
                                            .coerceIn(-1e6, 1e6)
                                    if (guide == 1) s.copy(line1 = value) else s.copy(line2 = value)
                                } else {
                                    val p = s.placement(start.selected)
                                    s.place(
                                        start.selected,
                                        p.copy(
                                            x = (p.x + delta.x / v.scale).coerceIn(-1e6, 1e6),
                                            y = (p.y + delta.y / v.scale).coerceIn(-1e6, 1e6),
                                        ),
                                    )
                                }
                            }
                            change.consume()
                        }
                    }
                }
            } finally {
                if (owned && !completed)
                    callback { s ->
                        s.place(start.selected, start.placement(start.selected))
                            .copy(
                                line1 = start.line1,
                                line2 = start.line2,
                                zoom = start.zoom,
                                panX = start.panX,
                                panY = start.panY,
                            )
                    }
                if (owned) finish(completed)
            }
        }
    }
}
