package dev.hearth.feature.craft

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.hearthTick
import kotlin.math.min
import kotlin.math.roundToInt

private const val GOLDEN_MINOR = 0.381966f
private const val GOLDEN_MAJOR = 0.618034f
private const val ACTION_SAFE_INSET = 0.05f
private const val TITLE_SAFE_INSET = 0.10f
private const val ZOOM_PRESET_EPSILON = 0.05f

internal enum class PhotoCanvasGuideMode {
    OFF,
    THIRDS,
    GOLDEN,
    GRID,
    CROSSHAIR,
    SAFE_MARGINS,
}

internal fun PhotoCanvasGuideMode.next(): PhotoCanvasGuideMode {
    val all = PhotoCanvasGuideMode.entries
    return all[(ordinal + 1) % all.size]
}

internal fun CraftWorkspaceState.guideModeLabel(mode: PhotoCanvasGuideMode): String =
    when (mode) {
        PhotoCanvasGuideMode.OFF -> text("Off", "إيقاف", "关闭")
        PhotoCanvasGuideMode.THIRDS -> text("Thirds", "الأثلاث", "三分线")
        PhotoCanvasGuideMode.GOLDEN -> text("Golden", "ذهبي", "黄金比例")
        PhotoCanvasGuideMode.GRID -> text("Grid 8×8", "شبكة 8×8", "8×8 网格")
        PhotoCanvasGuideMode.CROSSHAIR -> text("Center", "المركز", "中心十字")
        PhotoCanvasGuideMode.SAFE_MARGINS -> text("Safe area", "منطقة آمنة", "安全边距")
    }

internal val photoZoomPresets: List<Pair<String, Float>> = listOf(
    "Fit" to 1f,
    "150%" to 1.5f,
    "250%" to 2.5f,
    "400%" to 4f,
)

internal fun nextZoomPreset(currentScale: Float): Float =
    photoZoomPresets
        .firstOrNull { (_, target) -> target > currentScale + ZOOM_PRESET_EPSILON }
        ?.second
        ?: photoZoomPresets.first().second

internal fun photoZoomPresetLabel(scale: Float, state: CraftWorkspaceState): String =
    if (scale <= 1.02f) state.text("Fit", "ملاءمة", "适合")
    else "${(scale * 100f).roundToInt()}%"

/** Computes the exact ContentScale.Fit document rectangle inside a canvas viewport. */
internal fun photoFittedCanvasRect(
    viewportWidth: Float,
    viewportHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
): Rect? {
    if (viewportWidth <= 0f || viewportHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) return null
    val fitScale = min(viewportWidth / imageWidth, viewportHeight / imageHeight)
    val fitW = imageWidth * fitScale
    val fitH = imageHeight * fitScale
    val ox = (viewportWidth - fitW) / 2f
    val oy = (viewportHeight - fitH) / 2f
    return Rect(left = ox, top = oy, right = ox + fitW, bottom = oy + fitH)
}

/**
 * Draws non-destructive composition guides strictly inside the fitted photo rectangle.
 * Dual-pass dark shadow + translucent white/ember strokes stay legible on both bright and dark photos.
 */
internal fun DrawScope.drawPhotoCanvasGuides(
    mode: PhotoCanvasGuideMode,
    imageWidth: Int,
    imageHeight: Int,
) {
    if (mode == PhotoCanvasGuideMode.OFF) return
    val rect = photoFittedCanvasRect(size.width, size.height, imageWidth, imageHeight) ?: return
    val ox = rect.left
    val oy = rect.top
    val fitW = rect.width
    val fitH = rect.height
    if (fitW < 4f || fitH < 4f) return

    val baseStroke = 1.dp.toPx()
    val shadowPad = 1.25.dp.toPx()
    val primaryWhite = Color.White.copy(alpha = 0.68f)
    val accentEmber = HearthColors.ember.copy(alpha = 0.84f)
    val showDetailNodes = min(fitW, fitH) >= 72.dp.toPx()

    clipRect(left = ox, top = oy, right = ox + fitW, bottom = oy + fitH) {
        when (mode) {
            PhotoCanvasGuideMode.OFF -> Unit

            PhotoCanvasGuideMode.THIRDS -> {
                val x1 = ox + fitW / 3f
                val x2 = ox + fitW * 2f / 3f
                val y1 = oy + fitH / 3f
                val y2 = oy + fitH * 2f / 3f
                drawContrastedLine(Offset(x1, oy), Offset(x1, oy + fitH), primaryWhite, baseStroke, shadowPad)
                drawContrastedLine(Offset(x2, oy), Offset(x2, oy + fitH), primaryWhite, baseStroke, shadowPad)
                drawContrastedLine(Offset(ox, y1), Offset(ox + fitW, y1), primaryWhite, baseStroke, shadowPad)
                drawContrastedLine(Offset(ox, y2), Offset(ox + fitW, y2), primaryWhite, baseStroke, shadowPad)
                if (showDetailNodes) {
                    val nodeR = 3.dp.toPx()
                    val intersections = listOf(
                        Offset(x1, y1),
                        Offset(x2, y1),
                        Offset(x1, y2),
                        Offset(x2, y2),
                    )
                    intersections.forEach { pt ->
                        drawCircle(
                            Color.Black.copy(alpha = 0.45f),
                            radius = nodeR,
                            center = pt,
                            style = Stroke(baseStroke + shadowPad),
                        )
                        drawCircle(
                            accentEmber,
                            radius = nodeR,
                            center = pt,
                            style = Stroke(baseStroke),
                        )
                    }
                }
            }

            PhotoCanvasGuideMode.GOLDEN -> {
                val gx1 = ox + fitW * GOLDEN_MINOR
                val gx2 = ox + fitW * GOLDEN_MAJOR
                val gy1 = oy + fitH * GOLDEN_MINOR
                val gy2 = oy + fitH * GOLDEN_MAJOR
                val goldenLine = Color.White.copy(alpha = 0.62f)
                drawContrastedLine(Offset(gx1, oy), Offset(gx1, oy + fitH), goldenLine, baseStroke, shadowPad)
                drawContrastedLine(Offset(gx2, oy), Offset(gx2, oy + fitH), goldenLine, baseStroke, shadowPad)
                drawContrastedLine(Offset(ox, gy1), Offset(ox + fitW, gy1), goldenLine, baseStroke, shadowPad)
                drawContrastedLine(Offset(ox, gy2), Offset(ox + fitW, gy2), goldenLine, baseStroke, shadowPad)
                if (showDetailNodes) {
                    val dotR = 2.6.dp.toPx()
                    val intersections = listOf(
                        Offset(gx1, gy1),
                        Offset(gx2, gy1),
                        Offset(gx1, gy2),
                        Offset(gx2, gy2),
                    )
                    intersections.forEach { pt ->
                        drawCircle(Color.Black.copy(alpha = 0.55f), radius = dotR + 1.dp.toPx(), center = pt)
                        drawCircle(accentEmber, radius = dotR, center = pt)
                    }
                }
            }

            PhotoCanvasGuideMode.GRID -> {
                val divisions = 8
                val fineStroke = 0.8.dp.toPx()
                val centerStroke = 1.1.dp.toPx()
                for (i in 1 until divisions) {
                    val isCenter = i == divisions / 2
                    val frac = i.toFloat() / divisions
                    val lineStroke = if (isCenter) centerStroke else fineStroke
                    val color = if (isCenter) Color.White.copy(alpha = 0.58f) else Color.White.copy(alpha = 0.34f)
                    val shadowAlpha = if (isCenter) 0.42f else 0.26f
                    val x = ox + fitW * frac
                    val y = oy + fitH * frac
                    drawContrastedLine(Offset(x, oy), Offset(x, oy + fitH), color, lineStroke, shadowPad, shadowAlpha)
                    drawContrastedLine(Offset(ox, y), Offset(ox + fitW, y), color, lineStroke, shadowPad, shadowAlpha)
                }
            }

            PhotoCanvasGuideMode.CROSSHAIR -> {
                val cx = ox + fitW / 2f
                val cy = oy + fitH / 2f
                drawContrastedLine(Offset(ox, cy), Offset(ox + fitW, cy), primaryWhite, baseStroke, shadowPad)
                drawContrastedLine(Offset(cx, oy), Offset(cx, oy + fitH), primaryWhite, baseStroke, shadowPad)
                val r = 7.dp.toPx().coerceAtMost(min(fitW, fitH) * 0.14f)
                if (r >= 2.5.dp.toPx()) {
                    val diamond = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    drawPath(
                        diamond,
                        Color.Black.copy(alpha = 0.52f),
                        style = Stroke(baseStroke + shadowPad, join = StrokeJoin.Miter),
                    )
                    drawPath(
                        diamond,
                        accentEmber,
                        style = Stroke(1.3.dp.toPx(), join = StrokeJoin.Miter),
                    )
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = 2.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(Color.White.copy(alpha = 0.92f), radius = 1.15.dp.toPx(), center = Offset(cx, cy))
                }
            }

            PhotoCanvasGuideMode.SAFE_MARGINS -> {
                val actionDash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()), 0f)
                val titleDash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()), 0f)
                val actionTopLeft = Offset(ox + fitW * ACTION_SAFE_INSET, oy + fitH * ACTION_SAFE_INSET)
                val actionSize = Size(fitW * (1f - 2f * ACTION_SAFE_INSET), fitH * (1f - 2f * ACTION_SAFE_INSET))
                val titleTopLeft = Offset(ox + fitW * TITLE_SAFE_INSET, oy + fitH * TITLE_SAFE_INSET)
                val titleSize = Size(fitW * (1f - 2f * TITLE_SAFE_INSET), fitH * (1f - 2f * TITLE_SAFE_INSET))

                drawContrastedRect(actionTopLeft, actionSize, Color.White.copy(alpha = 0.72f), baseStroke, shadowPad, actionDash)
                drawContrastedRect(titleTopLeft, titleSize, accentEmber, baseStroke, shadowPad, titleDash)
            }
        }
    }
}

private fun DrawScope.drawContrastedLine(
    start: Offset,
    end: Offset,
    color: Color,
    strokeWidth: Float,
    shadowPad: Float,
    shadowAlpha: Float = 0.42f,
) {
    drawLine(
        color = Color.Black.copy(alpha = shadowAlpha),
        start = start,
        end = end,
        strokeWidth = strokeWidth + shadowPad,
        cap = StrokeCap.Butt,
    )
    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = strokeWidth,
        cap = StrokeCap.Butt,
    )
}

private fun DrawScope.drawContrastedRect(
    topLeft: Offset,
    rectSize: Size,
    color: Color,
    strokeWidth: Float,
    shadowPad: Float,
    dashEffect: PathEffect,
) {
    drawRect(
        color = Color.Black.copy(alpha = 0.44f),
        topLeft = topLeft,
        size = rectSize,
        style = Stroke(width = strokeWidth + shadowPad, pathEffect = dashEffect),
    )
    drawRect(
        color = color,
        topLeft = topLeft,
        size = rectSize,
        style = Stroke(width = strokeWidth, pathEffect = dashEffect),
    )
}

/** Compact floating canvas pill to cycle composition guides non-destructively. */
@Composable
internal fun PhotoCanvasGuidePill(
    state: CraftWorkspaceState,
    mode: PhotoCanvasGuideMode,
    onCycleMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val active = mode != PhotoCanvasGuideMode.OFF
    val bgColor by animateColorAsState(
        if (active) HearthColors.ember.copy(alpha = 0.22f) else HearthColors.background.copy(alpha = 0.80f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "guide pill bg",
    )
    val borderColor by animateColorAsState(
        if (active) HearthColors.ember.copy(alpha = 0.85f) else HearthColors.line.copy(alpha = 0.65f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "guide pill border",
    )
    val inkColor by animateColorAsState(
        if (active) HearthColors.ember else HearthColors.textSecondary,
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "guide pill ink",
    )
    val label = if (active) {
        state.guideModeLabel(mode)
    } else {
        state.text("Guides", "الخطوط", "参考线")
    }
    Row(
        modifier
            .clip(HearthShapes.pill)
            .background(bgColor, HearthShapes.pill)
            .border(1.dp, borderColor, HearthShapes.pill)
            .clickable(role = Role.Button) {
                haptic.hearthTick()
                onCycleMode()
            }
            .padding(horizontal = 9.dp, vertical = 4.dp)
            .hearthTag("craft.canvas.guides"),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIcon(HearthIconName.Grid, null, Modifier.size(13.dp), inkColor)
        Text(
            label,
            style = HearthType.clipLabel,
            color = inkColor,
            maxLines = 1,
        )
    }
}

/**
 * Floating zoom preset pill: taps step cleanly through Fit -> 150% -> 250% -> 400% -> Fit,
 * with a direct inline reset button whenever the canvas is zoomed past 100%.
 */
@Composable
internal fun PhotoZoomPresetPill(
    state: CraftWorkspaceState,
    currentScale: Float,
    onSelectScale: (Float) -> Unit,
    onResetZoom: () -> Unit = { onSelectScale(1f) },
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val zoomed = currentScale > 1.02f
    val borderColor by animateColorAsState(
        if (zoomed) HearthColors.ember.copy(alpha = 0.85f) else HearthColors.line.copy(alpha = 0.65f),
        animationSpec = hearthMotionSpec(HearthMotion.quickMillis),
        label = "zoom pill border",
    )
    Row(
        modifier
            .clip(HearthShapes.pill)
            .background(HearthColors.background.copy(alpha = 0.82f), HearthShapes.pill)
            .border(1.dp, borderColor, HearthShapes.pill)
            .hearthTag("craft.canvas.zoom_preset"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            photoZoomPresetLabel(currentScale, state),
            Modifier
                .clickable(role = Role.Button) {
                    haptic.hearthTick()
                    onSelectScale(nextZoomPreset(currentScale))
                }
                .padding(start = 10.dp, end = if (zoomed) 6.dp else 10.dp, top = 4.dp, bottom = 4.dp),
            style = HearthType.clipLabel,
            color = if (zoomed) HearthColors.ember else HearthColors.textPrimary,
            maxLines = 1,
        )
        if (zoomed) {
            Text(
                "· ${state.text("Reset", "إعادة", "重置")}",
                Modifier
                    .clickable(role = Role.Button) {
                        haptic.hearthTick()
                        onResetZoom()
                    }
                    .padding(start = 2.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
                    .hearthTag("craft.zoom.reset"),
                style = HearthType.clipLabel,
                color = HearthColors.textSecondary,
                maxLines = 1,
            )
        }
    }
}
