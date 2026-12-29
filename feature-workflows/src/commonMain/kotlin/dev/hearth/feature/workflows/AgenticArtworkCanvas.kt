package dev.hearth.feature.workflows

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.LocalHearthReducedMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TWO_PI = (PI * 2.0).toFloat()

private class StaticFloatState(override val value: Float) : State<Float>

@Immutable
private class ArtworkTimeline(
    val primary: State<Float>,
    val drift: State<Float>,
    val shimmer: State<Float>,
)

private val StaticHeroTimeline =
    ArtworkTimeline(
        primary = StaticFloatState(0.42f),
        drift = StaticFloatState(0.42f),
        shimmer = StaticFloatState(0.48f),
    )

private class ArtworkScratch {
    val pathA = Path()
    val pathB = Path()
    val pathC = Path()
    val clipPath = Path()
    val measure = PathMeasure()
}

@Composable
private fun rememberArtworkTimeline(
    shouldAnimate: Boolean,
    primaryMillis: Int = 7200,
    driftMillis: Int = 11400,
    shimmerMillis: Int = 4600,
): ArtworkTimeline {
    if (!shouldAnimate) return StaticHeroTimeline
    val transition = rememberInfiniteTransition(label = "agentic artwork timeline")
    val primary =
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = primaryMillis, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "artwork primary",
        )
    val drift =
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = driftMillis, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "artwork drift",
        )
    val shimmer =
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = shimmerMillis, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "artwork shimmer",
        )
    return remember(primary, drift, shimmer) { ArtworkTimeline(primary, drift, shimmer) }
}

/**
 * Full-bleed dark studio atmosphere backdrop with slowly breathing aurora orbs
 * tinted by [mood] and a subtle perspective studio dot-grid overlay.
 */
@Composable
internal fun AgenticHeroAtmosphere(
    mood: AgenticMood,
    animate: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val shouldAnimate = animate && !LocalHearthReducedMotion.current
    val timeline =
        rememberArtworkTimeline(
            shouldAnimate = shouldAnimate,
            primaryMillis = 14800,
            driftMillis = 19600,
            shimmerMillis = 9200,
        )
    val scratch = remember { ArtworkScratch() }

    Canvas(modifier = modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val p = timeline.primary.value
        val d = timeline.drift.value
        val s = timeline.shimmer.value
        val w = size.width
        val h = size.height
        val diag = max(w, h)

        // Base deep kiln-obsidian gradient
        drawRect(
            brush =
                Brush.verticalGradient(
                    0.0f to Color(0xFF15110F),
                    0.45f to HearthColors.background,
                    1.0f to Color(0xFF0A0807),
                )
        )

        // Orb 1: Primary upper-left breathing aurora
        val orb1Center =
            Offset(
                x = w * (0.24f + 0.13f * sin(p * TWO_PI)),
                y = h * (0.16f + 0.08f * cos(p * TWO_PI)),
            )
        val orb1Radius = (diag * (0.64f + 0.07f * sin(d * TWO_PI))).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to mood.accent.copy(alpha = 0.24f),
                    0.38f to mood.glow.copy(alpha = 0.11f),
                    0.74f to mood.accent.copy(alpha = 0.03f),
                    1.0f to Color.Transparent,
                    center = orb1Center,
                    radius = orb1Radius,
                ),
            radius = orb1Radius,
            center = orb1Center,
        )

        // Orb 2: Secondary mid-right counter-drifting aurora
        val orb2Center =
            Offset(
                x = w * (0.82f - 0.12f * cos(d * TWO_PI)),
                y = h * (0.34f + 0.11f * sin(p * TWO_PI + 1.25f)),
            )
        val orb2Radius = (diag * (0.56f + 0.06f * cos(p * TWO_PI))).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to mood.secondary.copy(alpha = 0.20f),
                    0.44f to mood.accent.copy(alpha = 0.07f),
                    1.0f to Color.Transparent,
                    center = orb2Center,
                    radius = orb2Radius,
                ),
            radius = orb2Radius,
            center = orb2Center,
        )

        // Orb 3: Deep lower ambient rim glow
        val orb3Center =
            Offset(
                x = w * (0.46f + 0.16f * sin(d * TWO_PI + 2.3f)),
                y = h * (0.86f - 0.06f * cos(d * TWO_PI)),
            )
        val orb3Radius = (diag * (0.52f + 0.05f * sin(s * TWO_PI))).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to mood.glow.copy(alpha = 0.16f),
                    0.48f to mood.secondary.copy(alpha = 0.05f),
                    1.0f to Color.Transparent,
                    center = orb3Center,
                    radius = orb3Radius,
                ),
            radius = orb3Radius,
            center = orb3Center,
        )

        // Subtle luminous horizon curve
        val horizonPath = scratch.pathA
        horizonPath.reset()
        val arcY = h * 0.22f
        horizonPath.moveTo(-w * 0.05f, arcY + h * 0.08f)
        horizonPath.quadraticTo(w * 0.50f, arcY - h * 0.06f, w * 1.05f, arcY + h * 0.09f)
        drawPath(
            path = horizonPath,
            brush =
                Brush.horizontalGradient(
                    0.0f to Color.Transparent,
                    0.28f to mood.accent.copy(alpha = 0.11f),
                    0.50f to Color.White.copy(alpha = 0.08f),
                    0.75f to mood.secondary.copy(alpha = 0.10f),
                    1.0f to Color.Transparent,
                ),
            style = Stroke(width = 1.2f * density),
        )

        // Perspective studio dot-grid overlay
        val cols = 15
        val rows = 10
        val horizonY = h * 0.10f
        val bottomY = h * 0.98f
        val vanishX = w * 0.50f
        for (row in 0 until rows) {
            val rowLinear = row.toFloat() / (rows - 1).toFloat()
            val depth = rowLinear.pow(1.55f)
            val y = lerpF(horizonY, bottomY, depth)
            val spread = lerpF(0.46f, 1.22f, depth)
            val vFade = sin(rowLinear * PI.toFloat()).pow(0.75f)
            val dotRadius = lerpF(0.65f, 1.35f, depth) * density

            for (col in 0 until cols) {
                val colNorm = (col.toFloat() / (cols - 1).toFloat()) * 2f - 1f
                val x = vanishX + colNorm * (w * 0.52f) * spread
                if (x < -4f || x > w + 4f) continue
                val hFade = (1f - abs(colNorm).pow(1.6f)).coerceIn(0f, 1f)
                val distOrb =
                    sqrt((x - orb1Center.x).pow(2) + (y - orb1Center.y).pow(2)) /
                        (diag * 0.65f).coerceAtLeast(1f)
                val orbBoost = (1f - distOrb.coerceIn(0f, 1f)).pow(2f)
                val dotAlpha = (0.045f + 0.09f * vFade * hFade + 0.08f * orbBoost * vFade).coerceIn(0f, 0.22f)
                val dotColor = mixColor(Color.White, mood.accent, orbBoost * 0.55f)
                drawCircle(
                    color = dotColor.copy(alpha = dotAlpha),
                    radius = dotRadius,
                    center = Offset(x, y),
                )
            }
        }

        // Gentle studio vignette to frame foreground content cleanly
        val vigRadius = (diag * 0.85f).coerceAtLeast(1f)
        drawRect(
            brush =
                Brush.radialGradient(
                    0.52f to Color.Transparent,
                    1.0f to Color(0xFF070504).copy(alpha = 0.42f),
                    center = Offset(w * 0.50f, h * 0.44f),
                    radius = vigRadius,
                )
        )
    }
}

/**
 * Tailored live animated vector stage artwork for each [AgenticArtworkStyle].
 * Respects [LocalHearthReducedMotion] and [animate]; renders a curated static hero
 * frame when motion is disabled without allocating infinite transitions.
 */
@Composable
internal fun AgenticArtworkCanvas(
    style: AgenticArtworkStyle,
    accent: Color,
    secondaryAccent: Color,
    animate: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val shouldAnimate = animate && !LocalHearthReducedMotion.current
    val timeline = rememberArtworkTimeline(shouldAnimate = shouldAnimate)
    val scratch = remember { ArtworkScratch() }

    Canvas(modifier = modifier) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val p = timeline.primary.value
        val d = timeline.drift.value
        val s = timeline.shimmer.value

        when (style) {
            AgenticArtworkStyle.SVG_TRACE ->
                drawSvgTraceStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.LAYER_EXPLODE ->
                drawLayerExplodeStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.STICKER_CUTOUT ->
                drawStickerCutoutStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.ARABIC_FOIL ->
                drawArabicFoilStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.PORTRAIT_BOKEH ->
                drawPortraitBokehStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.SPLIT_WIPE ->
                drawSplitWipeStage(accent, secondaryAccent, p, d, scratch)
            AgenticArtworkStyle.SOCIAL_FRAMES ->
                drawSocialFramesStage(accent, secondaryAccent, p, s)
            AgenticArtworkStyle.VIDEO_TIMELINE ->
                drawVideoTimelineStage(accent, secondaryAccent, p, s, scratch)
            AgenticArtworkStyle.VIDEO_OVERLAY ->
                drawVideoOverlayStage(accent, secondaryAccent, p, d, s, scratch)
            AgenticArtworkStyle.CUSTOM_PIPELINE ->
                drawCustomPipelineStage(accent, secondaryAccent, p, d, s, scratch)
        }
    }
}

// ---------------------------------------------------------------------------
// Shared Studio Stage Primitives
// ---------------------------------------------------------------------------

private fun DrawScope.drawStageBackdrop(
    accent: Color,
    secondaryAccent: Color,
    drift: Float,
    glowStrength: Float = 0.22f,
) {
    val w = size.width
    val h = size.height
    val maxDim = max(w, h)

    drawRect(
        brush =
            Brush.linearGradient(
                0.0f to Color(0xFF181412),
                0.55f to Color(0xFF100D0C),
                1.0f to Color(0xFF0A0808),
                start = Offset(0f, 0f),
                end = Offset(w, h),
            )
    )

    val g1 = Offset(w * (0.28f + 0.08f * sin(drift * TWO_PI)), h * (0.26f + 0.06f * cos(drift * TWO_PI)))
    val r1 = (maxDim * 0.68f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to accent.copy(alpha = glowStrength),
                0.52f to accent.copy(alpha = glowStrength * 0.28f),
                1.0f to Color.Transparent,
                center = g1,
                radius = r1,
            ),
        radius = r1,
        center = g1,
    )

    val g2 = Offset(w * (0.76f - 0.07f * cos(drift * TWO_PI)), h * (0.76f - 0.06f * sin(drift * TWO_PI)))
    val r2 = (maxDim * 0.58f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to secondaryAccent.copy(alpha = glowStrength * 0.85f),
                0.55f to secondaryAccent.copy(alpha = glowStrength * 0.18f),
                1.0f to Color.Transparent,
                center = g2,
                radius = r2,
            ),
        radius = r2,
        center = g2,
    )

    // Delicate top rim highlight
    drawLine(
        brush =
            Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.35f to Color.White.copy(alpha = 0.09f),
                0.70f to accent.copy(alpha = 0.12f),
                1.0f to Color.Transparent,
            ),
        start = Offset(0f, 0.5f * density),
        end = Offset(w, 0.5f * density),
        strokeWidth = 1f * density,
    )
}

private fun DrawScope.drawDraftingGrid(
    step: Float,
    minorAlpha: Float = 0.04f,
    majorAlpha: Float = 0.085f,
    majorEvery: Int = 4,
) {
    if (step <= 2f) return
    val w = size.width
    val h = size.height
    val strokeW = 0.65f * density
    var col = 0
    var x = step * 0.5f
    while (x < w) {
        val alpha = if (col % majorEvery == 0) majorAlpha else minorAlpha
        drawLine(Color.White.copy(alpha = alpha), Offset(x, 0f), Offset(x, h), strokeW)
        x += step
        col++
    }
    var row = 0
    var y = step * 0.5f
    while (y < h) {
        val alpha = if (row % majorEvery == 0) majorAlpha else minorAlpha
        drawLine(Color.White.copy(alpha = alpha), Offset(0f, y), Offset(w, y), strokeW)
        y += step
        row++
    }
}

private fun DrawScope.drawSparkleStar(
    center: Offset,
    radius: Float,
    color: Color,
    alpha: Float,
    scratchPath: Path,
) {
    if (radius <= 0.5f || alpha <= 0.01f) return
    val inner = radius * 0.22f
    scratchPath.reset()
    scratchPath.moveTo(center.x, center.y - radius)
    scratchPath.quadraticTo(center.x + inner * 0.4f, center.y - inner * 0.4f, center.x + radius, center.y)
    scratchPath.quadraticTo(center.x + inner * 0.4f, center.y + inner * 0.4f, center.x, center.y + radius)
    scratchPath.quadraticTo(center.x - inner * 0.4f, center.y + inner * 0.4f, center.x - radius, center.y)
    scratchPath.quadraticTo(center.x - inner * 0.4f, center.y - inner * 0.4f, center.x, center.y - radius)
    scratchPath.close()

    val glowR = (radius * 1.9f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to color.copy(alpha = alpha * 0.42f),
                1.0f to Color.Transparent,
                center = center,
                radius = glowR,
            ),
        radius = glowR,
        center = center,
    )
    drawPath(scratchPath, color = color.copy(alpha = alpha))
}

// ---------------------------------------------------------------------------
// 1. SVG_TRACE — Drafting Grid, Animated Vector Crest, Handles, Pen Nib & Gold Shimmer
// ---------------------------------------------------------------------------

private fun DrawScope.drawSvgTraceStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cx = w * 0.50f
    val cy = h * 0.51f
    val s = unit * 0.36f

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.21f)
    drawDraftingGrid(step = (unit * 0.085f).coerceAtLeast(10f))

    // Subtle corner registration marks
    val regPad = unit * 0.085f
    val regLen = unit * 0.045f
    val regColor = Color.White.copy(alpha = 0.16f)
    val regStroke = 0.9f * density
    for ((rx, ry) in listOf(
        regPad to regPad,
        (w - regPad) to regPad,
        regPad to (h - regPad),
        (w - regPad) to (h - regPad),
    )) {
        drawLine(regColor, Offset(rx - regLen * 0.5f, ry), Offset(rx + regLen * 0.5f, ry), regStroke)
        drawLine(regColor, Offset(rx, ry - regLen * 0.5f), Offset(rx, ry + regLen * 0.5f), regStroke)
    }

    // Iconic stylized winged swift / kiln crest defined in normalized (-1..1) space
    fun pt(nx: Float, ny: Float) = Offset(cx + nx * s, cy + ny * s)

    val a0 = pt(-0.88f, 0.42f)
    val c0b = pt(-0.70f, -0.34f)
    val c1a = pt(-0.22f, -0.84f)
    val a1 = pt(0.28f, -0.78f)
    val c1b = pt(0.84f, -0.70f)
    val c2a = pt(0.96f, -0.14f)
    val a2 = pt(0.54f, 0.18f)
    val c2b = pt(0.24f, 0.40f)
    val c3a = pt(0.24f, 0.72f)
    val a3 = pt(-0.18f, 0.76f)
    val c3b = pt(-0.56f, 0.80f)
    val c4a = pt(-0.74f, 0.54f)
    val a4 = pt(-0.46f, 0.22f)
    val c4b = pt(-0.18f, -0.08f)
    val c5a = pt(0.20f, -0.34f)
    val a5 = pt(0.58f, -0.36f)

    val fullCrest = scratch.pathA
    fullCrest.reset()
    fullCrest.moveTo(a0.x, a0.y)
    fullCrest.cubicTo(c0b.x, c0b.y, c1a.x, c1a.y, a1.x, a1.y)
    fullCrest.cubicTo(c1b.x, c1b.y, c2a.x, c2a.y, a2.x, a2.y)
    fullCrest.cubicTo(c2b.x, c2b.y, c3a.x, c3a.y, a3.x, a3.y)
    fullCrest.cubicTo(c3b.x, c3b.y, c4a.x, c4a.y, a4.x, a4.y)
    fullCrest.cubicTo(c4b.x, c4b.y, c5a.x, c5a.y, a5.x, a5.y)

    // Secondary inner flame-plume curve
    val innerPlume = scratch.pathC
    innerPlume.reset()
    val pStart = pt(-0.40f, -0.16f)
    val pEnd = pt(0.18f, -0.48f)
    innerPlume.moveTo(pStart.x, pStart.y)
    innerPlume.cubicTo(
        cx - 0.16f * s,
        cy - 0.44f * s,
        cx + 0.02f * s,
        cy - 0.52f * s,
        pEnd.x,
        pEnd.y,
    )

    // Ghost blueprint dashed path
    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(4f * density, 4f * density))
    drawPath(
        path = fullCrest,
        color = Color.White.copy(alpha = 0.13f),
        style = Stroke(width = 1.1f * density, cap = StrokeCap.Round, pathEffect = dashEffect),
    )
    drawPath(
        path = innerPlume,
        color = Color.White.copy(alpha = 0.10f),
        style = Stroke(width = 1.0f * density, cap = StrokeCap.Round, pathEffect = dashEffect),
    )

    // Progressive stroke reveal curve:
    // 0.00..0.60 smooth reveal 0.14 -> 1.00 (at static 0.42f -> ~0.82f, ideal hero pose)
    // 0.60..0.88 hold 1.00 with shimmering gold sweep
    // 0.88..1.00 silky fade-out & reset
    val traceFraction =
        if (primary < 0.60f) {
            lerpF(0.14f, 1.0f, smoothStep(0f, 0.60f, primary))
        } else {
            1.0f
        }
    val cycleAlpha =
        when {
            primary < 0.06f -> smoothStep(0f, 0.06f, primary)
            primary > 0.90f -> 1f - smoothStep(0.90f, 1.0f, primary)
            else -> 1f
        }

    // Diagonal metallic gold sheen ribbon gliding gently across the drafting stage
    val sheenProgress = lerpF(-0.35f, 1.35f, shimmer)
    val sheenCenterX = w * sheenProgress
    val sheenSpan = w * 0.24f
    val sheenPath = scratch.pathB
    sheenPath.reset()
    sheenPath.moveTo(sheenCenterX - sheenSpan * 0.6f, 0f)
    sheenPath.lineTo(sheenCenterX + sheenSpan * 0.4f, 0f)
    sheenPath.lineTo(sheenCenterX - sheenSpan * 0.2f, h)
    sheenPath.lineTo(sheenCenterX - sheenSpan * 1.2f, h)
    sheenPath.close()
    drawPath(
        path = sheenPath,
        brush =
            Brush.linearGradient(
                0.0f to Color.Transparent,
                0.45f to Color(0xFFF5C451).copy(alpha = 0.055f),
                0.55f to Color(0xFFFFF4C8).copy(alpha = 0.085f),
                1.0f to Color.Transparent,
                start = Offset(sheenCenterX - sheenSpan, 0f),
                end = Offset(sheenCenterX + sheenSpan * 0.5f, h),
            ),
    )

    // Extract progressive segment via PathMeasure
    val measure = scratch.measure
    measure.setPath(fullCrest, forceClosed = false)
    val totalLength = measure.length
    val revealedPath = scratch.pathB
    revealedPath.reset()
    val stopDist = (totalLength * traceFraction).coerceIn(0f, totalLength)
    if (totalLength > 1f && stopDist > 0.5f) {
        measure.getSegment(0f, stopDist, revealedPath, startWithMoveTo = true)
    }

    // Diagonal metallic gold shimmer sweep brush moving cleanly across the crest
    val sweepShift = lerpF(-0.65f, 1.65f, shimmer)
    val shimmerStart = Offset(cx + (sweepShift - 0.55f) * s * 2.2f, cy - s * 1.1f)
    val shimmerEnd = Offset(cx + (sweepShift + 0.55f) * s * 2.2f, cy + s * 1.1f)
    val goldStrokeBrush =
        Brush.linearGradient(
            0.00f to accent.copy(alpha = 0.95f * cycleAlpha),
            0.34f to secondaryAccent.copy(alpha = 0.96f * cycleAlpha),
            0.48f to Color(0xFFFFF4C8).copy(alpha = cycleAlpha),
            0.62f to Color(0xFFF5C451).copy(alpha = 0.98f * cycleAlpha),
            1.00f to accent.copy(alpha = 0.92f * cycleAlpha),
            start = shimmerStart,
            end = shimmerEnd,
        )

    // Soft outer glow under traced path
    drawPath(
        path = revealedPath,
        color = accent.copy(alpha = 0.24f * cycleAlpha),
        style = Stroke(width = 9.0f * density, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = revealedPath,
        color = secondaryAccent.copy(alpha = 0.34f * cycleAlpha),
        style = Stroke(width = 4.6f * density, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // Razor-sharp metallic shimmer vector stroke
    drawPath(
        path = revealedPath,
        brush = goldStrokeBrush,
        style = Stroke(width = 2.6f * density, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // Reveal inner accent plume once trace passes 45%
    val plumeAlpha = smoothStep(0.42f, 0.68f, traceFraction) * cycleAlpha
    if (plumeAlpha > 0.01f) {
        drawPath(
            path = innerPlume,
            color = secondaryAccent.copy(alpha = 0.22f * plumeAlpha),
            style = Stroke(width = 6.0f * density, cap = StrokeCap.Round),
        )
        drawPath(
            path = innerPlume,
            brush = goldStrokeBrush,
            style = Stroke(width = 1.9f * density, cap = StrokeCap.Round),
        )
    }

    // Bezier control handles & crisp vector anchor squares popping into place
    val handleStroke = 1.0f * density
    val anchorHalf = 3.1f * density
    val knobR = 2.3f * density

    fun drawBezierHandle(anchor: Offset, ctrl: Offset, threshold: Float) {
        val pop = smoothStep(threshold - 0.08f, threshold + 0.06f, traceFraction) * cycleAlpha
        if (pop <= 0.01f) return
        val tip = Offset(lerpF(anchor.x, ctrl.x, pop), lerpF(anchor.y, ctrl.y, pop))
        drawLine(
            color = secondaryAccent.copy(alpha = 0.58f * pop),
            start = anchor,
            end = tip,
            strokeWidth = handleStroke,
        )
        drawCircle(
            color = Color(0xFF13100E),
            radius = knobR * pop,
            center = tip,
        )
        drawCircle(
            color = Color(0xFFFFF1B8).copy(alpha = 0.95f * pop),
            radius = knobR * pop,
            center = tip,
            style = Stroke(width = 1.2f * density),
        )
    }

    fun drawAnchorSquare(anchor: Offset, threshold: Float) {
        val pop = smoothStep(threshold - 0.06f, threshold + 0.04f, traceFraction) * cycleAlpha
        if (pop <= 0.01f) return
        val half = anchorHalf * pop
        val topLeft = Offset(anchor.x - half, anchor.y - half)
        val sqSize = Size(half * 2f, half * 2f)
        drawRect(color = Color(0xFF120F0D), topLeft = topLeft, size = sqSize)
        drawRect(
            color = Color.White.copy(alpha = 0.94f * pop),
            topLeft = topLeft,
            size = sqSize,
            style = Stroke(width = 1.3f * density),
        )
    }

    drawBezierHandle(a1, c1a, 0.22f)
    drawBezierHandle(a1, c1b, 0.26f)
    drawBezierHandle(a2, c2a, 0.44f)
    drawBezierHandle(a2, c2b, 0.48f)
    drawBezierHandle(a4, c4a, 0.78f)
    drawBezierHandle(a4, c4b, 0.82f)

    drawAnchorSquare(a0, 0.05f)
    drawAnchorSquare(a1, 0.22f)
    drawAnchorSquare(a2, 0.44f)
    drawAnchorSquare(a3, 0.64f)
    drawAnchorSquare(a4, 0.78f)
    drawAnchorSquare(a5, 0.95f)

    // Moving pen-nib ember beacon along active tip
    if (totalLength > 1f) {
        val tipPos = measure.getPosition(stopDist)
        val tangent = measure.getTangent(stopDist)
        if (tipPos.isSpecified) {
            val pulse = 0.85f + 0.15f * sin(shimmer * TWO_PI * 2f)
            val beaconR = (unit * 0.11f * pulse).coerceAtLeast(1f)
            drawCircle(
                brush =
                    Brush.radialGradient(
                        0.0f to Color(0xFFFFF5D1).copy(alpha = 0.82f * cycleAlpha),
                        0.32f to accent.copy(alpha = 0.48f * cycleAlpha),
                        1.0f to Color.Transparent,
                        center = tipPos,
                        radius = beaconR,
                    ),
                radius = beaconR,
                center = tipPos,
            )

            // Oriented crisp vector pen-nib diamond
            val angleDeg =
                if (tangent.isSpecified && (tangent.x != 0f || tangent.y != 0f)) {
                    (atan2(tangent.y.toDouble(), tangent.x.toDouble()) * 180.0 / PI).toFloat()
                } else {
                    0f
                }
            rotate(degrees = angleDeg, pivot = tipPos) {
                val nib = scratch.pathC
                val nibLen = 7.5f * density
                val nibHalfW = 3.6f * density
                nib.reset()
                nib.moveTo(tipPos.x + nibLen, tipPos.y)
                nib.lineTo(tipPos.x - nibLen * 0.45f, tipPos.y - nibHalfW)
                nib.lineTo(tipPos.x - nibLen * 0.15f, tipPos.y)
                nib.lineTo(tipPos.x - nibLen * 0.45f, tipPos.y + nibHalfW)
                nib.close()
                drawPath(nib, color = Color(0xFFFFF8E1).copy(alpha = cycleAlpha))
                drawPath(
                    nib,
                    color = accent.copy(alpha = cycleAlpha),
                    style = Stroke(width = 1.1f * density, join = StrokeJoin.Round),
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = cycleAlpha),
                radius = 2.2f * density,
                center = tipPos,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 2. STICKER_CUTOUT — Studio Checkerboard + Die-Cut White Outline Starburst
// ---------------------------------------------------------------------------

private fun DrawScope.drawStickerCutoutStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.18f)

    // Rounded transparency stage frame
    val padX = (w * 0.08f).coerceAtLeast(10f * density)
    val padY = (h * 0.10f).coerceAtLeast(10f * density)
    val frameRect = Rect(padX, padY, (w - padX).coerceAtLeast(padX + 2f), (h - padY).coerceAtLeast(padY + 2f))
    val cornerR = (unit * 0.10f).coerceAtLeast(8f * density)

    val framePath = scratch.clipPath
    framePath.reset()
    framePath.addRoundRect(RoundRect(frameRect, CornerRadius(cornerR, cornerR)))

    // Crisp studio-dark checkerboard (#242428 / #2E2E34) clipped inside rounded frame
    clipPath(framePath) {
        drawRect(color = Color(0xFF242428), topLeft = frameRect.topLeft, size = frameRect.size)
        val tile = (unit * 0.085f).coerceAtLeast(8f * density)
        val tileColor = Color(0xFF2E2E34)
        var row = 0
        var y = frameRect.top
        while (y < frameRect.bottom) {
            var x = frameRect.left + if (row % 2 == 0) 0f else tile
            while (x < frameRect.right) {
                drawRect(color = tileColor, topLeft = Offset(x, y), size = Size(tile, tile))
                x += tile * 2f
            }
            y += tile
            row++
        }
        // Subtle inner radial vignette over checkerboard
        val checkR = (max(frameRect.width, frameRect.height) * 0.72f).coerceAtLeast(1f)
        drawRect(
            brush =
                Brush.radialGradient(
                    0.35f to Color.Transparent,
                    1.0f to Color(0xFF101014).copy(alpha = 0.42f),
                    center = frameRect.center,
                    radius = checkR,
                ),
            topLeft = frameRect.topLeft,
            size = frameRect.size,
        )
    }

    // Crisp glass border around checkerboard frame
    drawPath(
        path = framePath,
        brush =
            Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.20f),
                0.5f to accent.copy(alpha = 0.22f),
                1.0f to Color.White.copy(alpha = 0.08f),
                start = frameRect.topLeft,
                end = frameRect.bottomRight,
            ),
        style = Stroke(width = 1.1f * density),
    )

    // Floating starburst sticker geometry
    val floatOffset = sin(primary * TWO_PI) * unit * 0.024f
    val tiltDeg = sin(drift * TWO_PI) * 3.2f
    val pulse = 0.5f + 0.5f * sin(primary * TWO_PI * 2f)
    val stickerCenter = Offset(frameRect.center.x, frameRect.center.y + floatOffset)
    val outerR = unit * 0.27f
    val innerR = unit * 0.175f

    fun buildRoundedStarburst(target: Path, center: Offset, rOut: Float, rIn: Float, points: Int) {
        target.reset()
        val totalVerts = points * 2
        val verts = Array(totalVerts) { i ->
            val angle = -PI.toFloat() / 2f + (i.toFloat() / totalVerts) * TWO_PI
            val r = if (i % 2 == 0) rOut else rIn
            Offset(center.x + cos(angle) * r, center.y + sin(angle) * r)
        }
        // Smooth rounded quadratic chain through midpoints for authentic designer die-cut silhouette
        val firstMid = Offset((verts[totalVerts - 1].x + verts[0].x) * 0.5f, (verts[totalVerts - 1].y + verts[0].y) * 0.5f)
        target.moveTo(firstMid.x, firstMid.y)
        for (i in 0 until totalVerts) {
            val curr = verts[i]
            val next = verts[(i + 1) % totalVerts]
            val mid = Offset((curr.x + next.x) * 0.5f, (curr.y + next.y) * 0.5f)
            target.quadraticTo(curr.x, curr.y, mid.x, mid.y)
        }
        target.close()
    }

    // Soft multi-layer floating drop shadow on the checkerboard
    val shadowCenter = Offset(stickerCenter.x, frameRect.center.y + unit * 0.055f - floatOffset * 0.35f)
    rotate(degrees = tiltDeg, pivot = shadowCenter) {
        val shadowPath = scratch.pathB
        buildRoundedStarburst(shadowPath, shadowCenter, outerR * 1.03f, innerR * 1.03f, 8)
        drawPath(shadowPath, color = Color.Black.copy(alpha = 0.22f), style = Stroke(width = unit * 0.13f, join = StrokeJoin.Round))
        drawPath(shadowPath, color = Color.Black.copy(alpha = 0.26f))
    }

    // Layered glowing starburst with pulsing bold white die-cut outline
    rotate(degrees = tiltDeg, pivot = stickerCenter) {
        val burstPath = scratch.pathA
        buildRoundedStarburst(burstPath, stickerCenter, outerR, innerR, 8)

        // Subtle animated cutout dashed selection ring just outside die-cut
        val cutOutline = scratch.pathB
        buildRoundedStarburst(cutOutline, stickerCenter, outerR * 1.17f, innerR * 1.19f, 8)
        drawPath(
            path = cutOutline,
            color = accent.copy(alpha = 0.36f + 0.18f * pulse),
            style =
                Stroke(
                    width = 1.05f * density,
                    pathEffect =
                        PathEffect.dashPathEffect(
                            floatArrayOf(4.5f * density, 4.5f * density),
                            phase = shimmer * 36f * density,
                        ),
                ),
        )

        // Luminous aura behind die-cut
        val haloW = unit * (0.125f + 0.018f * pulse)
        drawPath(
            path = burstPath,
            color = accent.copy(alpha = 0.24f + 0.10f * pulse),
            style = Stroke(width = haloW, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )

        // Bold pulsing pure-white die-cut sticker outline
        val dieCutW = unit * (0.082f + 0.012f * pulse)
        drawPath(
            path = burstPath,
            color = Color(0xFFFAFBFF),
            style = Stroke(width = dieCutW, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )

        // Vibrant gradient emblem body
        drawPath(
            path = burstPath,
            brush =
                Brush.linearGradient(
                    0.0f to accent,
                    0.55f to mixColor(accent, secondaryAccent, 0.55f),
                    1.0f to secondaryAccent,
                    start = Offset(stickerCenter.x - outerR, stickerCenter.y - outerR),
                    end = Offset(stickerCenter.x + outerR, stickerCenter.y + outerR),
                ),
        )

        // Glossy top-left sheen highlight inside sticker
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to Color.White.copy(alpha = 0.34f),
                    0.65f to Color.White.copy(alpha = 0.06f),
                    1.0f to Color.Transparent,
                    center = Offset(stickerCenter.x - outerR * 0.28f, stickerCenter.y - outerR * 0.30f),
                    radius = (outerR * 0.78f).coerceAtLeast(1f),
                ),
            radius = outerR * 0.66f,
            center = Offset(stickerCenter.x - outerR * 0.14f, stickerCenter.y - outerR * 0.16f),
        )

        // Inner dark contrast jewel ring & crisp 4-point emblem core
        val coreR = unit * 0.115f
        drawCircle(color = Color(0xFF14151C).copy(alpha = 0.30f), radius = coreR, center = stickerCenter)
        drawCircle(
            color = Color.White.copy(alpha = 0.65f),
            radius = coreR,
            center = stickerCenter,
            style = Stroke(width = 1.25f * density),
        )
        drawSparkleStar(
            center = stickerCenter,
            radius = unit * 0.088f,
            color = Color(0xFFFFFDF8),
            alpha = 0.96f,
            scratchPath = scratch.pathC,
        )
    }

    // Small twinkling corner badge sparkles around the sticker
    val s1 = 0.55f + 0.45f * sin(shimmer * TWO_PI)
    val s2 = 0.55f + 0.45f * sin(shimmer * TWO_PI + 2.1f)
    val s3 = 0.55f + 0.45f * sin(shimmer * TWO_PI + 4.2f)
    drawSparkleStar(
        center = Offset(frameRect.right - unit * 0.18f, frameRect.top + unit * 0.17f),
        radius = unit * 0.056f * (0.75f + 0.25f * s1),
        color = Color(0xFFFFF4C8),
        alpha = 0.55f + 0.45f * s1,
        scratchPath = scratch.pathC,
    )
    drawSparkleStar(
        center = Offset(frameRect.left + unit * 0.18f, frameRect.bottom - unit * 0.18f),
        radius = unit * 0.044f * (0.75f + 0.25f * s2),
        color = accent,
        alpha = 0.50f + 0.45f * s2,
        scratchPath = scratch.pathC,
    )
    drawSparkleStar(
        center = Offset(frameRect.left + unit * 0.22f, frameRect.top + unit * 0.21f),
        radius = unit * 0.032f * (0.75f + 0.25f * s3),
        color = secondaryAccent,
        alpha = 0.45f + 0.45f * s3,
        scratchPath = scratch.pathC,
    )
}

// ---------------------------------------------------------------------------
// 3. ARABIC_FOIL — Islamic 8-Point Star Lattice + Metallic Gold Calligraphy Ribbons
// ---------------------------------------------------------------------------

private fun DrawScope.drawArabicFoilStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cx = w * 0.50f
    val cy = h * 0.50f

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.19f)

    // Delicate double-line editorial poster frame
    val inset = unit * 0.07f
    val goldHair = Color(0xFFF5C451)
    drawRect(
        color = goldHair.copy(alpha = 0.18f),
        topLeft = Offset(inset, inset),
        size = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f)),
        style = Stroke(width = 0.85f * density),
    )
    val inset2 = inset + 3.5f * density
    if (w > inset2 * 2f + 4f && h > inset2 * 2f + 4f) {
        drawRect(
            color = goldHair.copy(alpha = 0.08f),
            topLeft = Offset(inset2, inset2),
            size = Size(w - inset2 * 2f, h - inset2 * 2f),
            style = Stroke(width = 0.6f * density),
        )
    }

    // Subtle Islamic 8-point geometric star lattice watermark (Rub el Hizb + octagonal rosette)
    val latticeR = unit * 0.42f
    val latticeRot = sin(drift * TWO_PI) * 3.5f
    rotate(degrees = latticeRot, pivot = Offset(cx, cy)) {
        val starStroke = Stroke(width = 0.9f * density, join = StrokeJoin.Miter)
        val starColor = goldHair.copy(alpha = 0.13f)
        val innerColor = goldHair.copy(alpha = 0.08f)

        // Concentric framing circles
        drawCircle(color = innerColor, radius = latticeR, center = Offset(cx, cy), style = starStroke)
        drawCircle(color = innerColor, radius = latticeR * 0.68f, center = Offset(cx, cy), style = starStroke)

        // Two interlocking rotated squares forming classic 8-point Khatam star
        val sqHalf = latticeR * 0.66f
        val sqPath = scratch.pathA
        for (angle in listOf(0f, 45f)) {
            rotate(degrees = angle, pivot = Offset(cx, cy)) {
                sqPath.reset()
                sqPath.addRect(Rect(cx - sqHalf, cy - sqHalf, cx + sqHalf, cy + sqHalf))
                drawPath(sqPath, color = starColor, style = starStroke)
            }
        }

        // Radiating 8-fold geometric petals
        val rosette = scratch.pathB
        rosette.reset()
        for (i in 0 until 8) {
            val a0 = (i * 45f) * PI.toFloat() / 180f
            val a1 = ((i + 3) * 45f) * PI.toFloat() / 180f
            rosette.moveTo(cx + cos(a0) * latticeR, cy + sin(a0) * latticeR)
            rosette.lineTo(cx + cos(a1) * latticeR, cy + sin(a1) * latticeR)
        }
        drawPath(rosette, color = goldHair.copy(alpha = 0.075f), style = Stroke(width = 0.7f * density))
    }

    // Metallic gold foil reflection glint sweeping diagonally across calligraphy strokes
    val glintPos = lerpF(-0.55f, 1.55f, shimmer)
    val spanX = w * 0.68f
    val spanY = h * 0.82f
    val foilStart = Offset(w * glintPos - spanX * 0.5f, h * 0.05f)
    val foilEnd = Offset(w * glintPos + spanX * 0.5f, h * 0.05f + spanY)

    val foilBrush =
        Brush.linearGradient(
            0.00f to Color(0xFF9C5E26),
            0.22f to Color(0xFFB87333),
            0.40f to Color(0xFFF5C451),
            0.50f to Color(0xFFFFF5CC),
            0.58f to Color(0xFFFFF1B8),
            0.70f to Color(0xFFF5C451),
            0.88f to Color(0xFFB87333),
            1.00f to Color(0xFF8C5320),
            start = foilStart,
            end = foilEnd,
        )

    val scale = unit * 0.36f
    fun pt(nx: Float, ny: Float) = Offset(cx + nx * scale, cy + ny * scale)

    // Primary sweeping calligraphic ribbon (paired upper & lower cubic contours for authentic qalam thickness)
    val mainRibbon = scratch.pathA
    mainRibbon.reset()
    val r0 = pt(0.95f, -0.26f)
    mainRibbon.moveTo(r0.x, r0.y)
    // Upper edge moving right-to-left (RTL Thuluth sweep)
    mainRibbon.cubicTo(
        pt(0.60f, 0.24f).x, pt(0.60f, 0.24f).y,
        pt(0.10f, 0.42f).x, pt(0.10f, 0.42f).y,
        pt(-0.34f, 0.24f).x, pt(-0.34f, 0.24f).y,
    )
    mainRibbon.cubicTo(
        pt(-0.74f, 0.08f).x, pt(-0.74f, 0.08f).y,
        pt(-0.96f, -0.18f).x, pt(-0.96f, -0.18f).y,
        pt(-0.78f, -0.44f).x, pt(-0.78f, -0.44f).y,
    )
    // Tapered return lower edge for lush calligraphic ribbon width
    mainRibbon.cubicTo(
        pt(-0.84f, -0.14f).x, pt(-0.84f, -0.14f).y,
        pt(-0.62f, 0.24f).x, pt(-0.62f, 0.24f).y,
        pt(-0.30f, 0.39f).x, pt(-0.30f, 0.39f).y,
    )
    mainRibbon.cubicTo(
        pt(0.18f, 0.58f).x, pt(0.18f, 0.58f).y,
        pt(0.68f, 0.36f).x, pt(0.68f, 0.36f).y,
        pt(1.02f, -0.18f).x, pt(1.02f, -0.18f).y,
    )
    mainRibbon.close()

    // Ascending Alif & elegant intertwined arch flourish
    val alifRibbon = scratch.pathB
    alifRibbon.reset()
    alifRibbon.moveTo(pt(0.32f, -0.68f).x, pt(0.32f, -0.68f).y)
    alifRibbon.cubicTo(
        pt(0.16f, -0.32f).x, pt(0.16f, -0.32f).y,
        pt(0.08f, 0.04f).x, pt(0.08f, 0.04f).y,
        pt(0.18f, 0.28f).x, pt(0.18f, 0.28f).y,
    )
    alifRibbon.lineTo(pt(0.27f, 0.22f).x, pt(0.27f, 0.22f).y)
    alifRibbon.cubicTo(
        pt(0.20f, 0.00f).x, pt(0.20f, 0.00f).y,
        pt(0.27f, -0.34f).x, pt(0.27f, -0.34f).y,
        pt(0.41f, -0.60f).x, pt(0.41f, -0.60f).y,
    )
    alifRibbon.close()

    // Flowing upper crown arch curve
    val crownCurve = scratch.pathC
    crownCurve.reset()
    crownCurve.moveTo(pt(-0.46f, -0.16f).x, pt(-0.46f, -0.16f).y)
    crownCurve.cubicTo(
        pt(-0.22f, -0.58f).x, pt(-0.22f, -0.58f).y,
        pt(0.38f, -0.52f).x, pt(0.38f, -0.52f).y,
        pt(0.66f, -0.18f).x, pt(0.66f, -0.18f).y,
    )

    // Warm glow halo behind the gold calligraphy
    val auraR = (unit * 0.44f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to Color(0xFFF5C451).copy(alpha = 0.16f + 0.04f * sin(primary * TWO_PI)),
                0.65f to Color(0xFFB87333).copy(alpha = 0.05f),
                1.0f to Color.Transparent,
                center = Offset(cx, cy),
                radius = auraR,
            ),
        radius = auraR,
        center = Offset(cx, cy),
    )

    // Embossed drop shadow + metallic gold foil fill + crisp rim highlight
    drawPath(mainRibbon, color = Color.Black.copy(alpha = 0.55f), style = Stroke(width = 3.5f * density, join = StrokeJoin.Round))
    drawPath(mainRibbon, brush = foilBrush)
    drawPath(
        mainRibbon,
        color = Color(0xFFFFF5CC).copy(alpha = 0.32f),
        style = Stroke(width = 0.85f * density, join = StrokeJoin.Round),
    )

    drawPath(alifRibbon, color = Color.Black.copy(alpha = 0.48f), style = Stroke(width = 3.0f * density, join = StrokeJoin.Round))
    drawPath(alifRibbon, brush = foilBrush)
    drawPath(
        alifRibbon,
        color = Color(0xFFFFF5CC).copy(alpha = 0.30f),
        style = Stroke(width = 0.8f * density, join = StrokeJoin.Round),
    )

    drawPath(
        crownCurve,
        brush = foilBrush,
        style = Stroke(width = 3.2f * density, cap = StrokeCap.Round),
    )

    // Classic calligraphic nuqta (rotated diamond dots)
    val nuqtaSize = unit * 0.036f
    for (dotPos in listOf(pt(-0.18f, -0.12f), pt(-0.04f, -0.18f), pt(-0.14f, 0.58f))) {
        rotate(degrees = 45f, pivot = dotPos) {
            drawRect(
                brush = foilBrush,
                topLeft = Offset(dotPos.x - nuqtaSize, dotPos.y - nuqtaSize),
                size = Size(nuqtaSize * 2f, nuqtaSize * 2f),
            )
        }
    }

    // Specular glint flares that peak as the foil wave crosses their x-coordinates
    val peakX = w * glintPos
    for (flarePt in listOf(pt(-0.22f, 0.28f), pt(0.34f, -0.44f))) {
        val proximity = (1f - abs(flarePt.x - peakX) / (w * 0.28f)).coerceIn(0f, 1f)
        val flareAlpha = (0.18f + 0.82f * proximity.pow(2f)).coerceIn(0f, 1f)
        drawSparkleStar(
            center = flarePt,
            radius = unit * (0.028f + 0.045f * proximity),
            color = Color(0xFFFFF7D4),
            alpha = flareAlpha,
            scratchPath = scratch.pathC,
        )
    }
}

// ---------------------------------------------------------------------------
// 4. PORTRAIT_BOKEH — Parallax Optical Bokeh + Rim-Lit Silhouette + Aperture Rings
// ---------------------------------------------------------------------------

private fun DrawScope.drawPortraitBokehStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cx = w * 0.50f
    val cy = h * 0.52f

    // Warm dark studio backdrop
    drawRect(
        brush =
            Brush.linearGradient(
                0.0f to Color(0xFF1A1118),
                0.55f to Color(0xFF110C10),
                1.0f to Color(0xFF0A080A),
                start = Offset(0f, 0f),
                end = Offset(w, h),
            )
    )

    // Backlight studio glow behind focal silhouette
    val backR = (unit * 0.62f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to secondaryAccent.copy(alpha = 0.28f),
                0.48f to accent.copy(alpha = 0.14f),
                1.0f to Color.Transparent,
                center = Offset(cx + unit * 0.08f, cy - unit * 0.08f),
                radius = backR,
            ),
        radius = backR,
        center = Offset(cx + unit * 0.08f, cy - unit * 0.08f),
    )

    // Layered parallax bokeh orbs (cxFrac, cyFrac, rFrac, depth, colorMix, phaseOffset)
    val warmGold = Color(0xFFFFD584)
    val bokehSpecs =
        arrayOf(
            floatArrayOf(0.16f, 0.26f, 0.17f, 0.35f, 0.25f, 0.0f),
            floatArrayOf(0.84f, 0.24f, 0.19f, 0.30f, 0.85f, 1.4f),
            floatArrayOf(0.24f, 0.74f, 0.15f, 0.40f, 0.60f, 2.6f),
            floatArrayOf(0.80f, 0.72f, 0.16f, 0.45f, 0.15f, 3.8f),
            floatArrayOf(0.11f, 0.52f, 0.11f, 0.65f, 0.90f, 0.9f),
            floatArrayOf(0.89f, 0.48f, 0.12f, 0.70f, 0.40f, 2.1f),
            floatArrayOf(0.32f, 0.20f, 0.095f, 0.75f, 1.00f, 4.7f),
            floatArrayOf(0.70f, 0.19f, 0.085f, 0.80f, 0.10f, 5.2f),
            floatArrayOf(0.20f, 0.42f, 0.072f, 0.95f, 0.75f, 1.7f),
            floatArrayOf(0.76f, 0.38f, 0.068f, 1.00f, 0.95f, 3.3f),
            floatArrayOf(0.34f, 0.82f, 0.065f, 0.90f, 0.35f, 0.5f),
            floatArrayOf(0.68f, 0.82f, 0.075f, 0.85f, 0.70f, 4.1f),
        )

    for (spec in bokehSpecs) {
        val bx = spec[0]
        val by = spec[1]
        val br = spec[2]
        val depth = spec[3]
        val tintMix = spec[4]
        val phaseOff = spec[5]

        val dx = sin(drift * TWO_PI + phaseOff) * unit * 0.045f * depth
        val dy = cos(primary * TWO_PI + phaseOff * 0.8f) * unit * 0.036f * depth
        val center = Offset(w * bx + dx, h * by + dy)
        val radius = (unit * br * (0.94f + 0.06f * sin(shimmer * TWO_PI + phaseOff))).coerceAtLeast(1f)
        val orbColor =
            when {
                tintMix < 0.45f -> mixColor(accent, secondaryAccent, tintMix / 0.45f)
                else -> mixColor(secondaryAccent, warmGold, (tintMix - 0.45f) / 0.55f)
            }
        val baseAlpha = lerpF(0.14f, 0.28f, depth)

        // Authentic cinema-lens bokeh: soft translucent center + bright optical edge ring
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.00f to orbColor.copy(alpha = baseAlpha * 0.58f),
                    0.66f to orbColor.copy(alpha = baseAlpha * 0.72f),
                    0.82f to orbColor.copy(alpha = baseAlpha * 1.15f),
                    0.94f to orbColor.copy(alpha = baseAlpha * 0.35f),
                    1.00f to Color.Transparent,
                    center = center,
                    radius = radius,
                ),
            radius = radius,
            center = center,
        )
    }

    // Optical aperture ring framing & portrait focal zone
    val lensR = unit * 0.36f
    val lensCenter = Offset(cx, cy)

    // Subtle dark focal vignette inside aperture ring so silhouette reads razor-sharp
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to Color(0xFF1A1219).copy(alpha = 0.62f),
                0.85f to Color(0xFF100B0F).copy(alpha = 0.42f),
                1.0f to Color.Transparent,
                center = lensCenter,
                radius = (lensR * 1.04f).coerceAtLeast(1f),
            ),
        radius = lensR * 1.04f,
        center = lensCenter,
    )

    // Crisp portrait silhouette clipped cleanly inside optical lens circle
    val lensClip = scratch.clipPath
    lensClip.reset()
    lensClip.addOval(Rect(cx - lensR, cy - lensR, cx + lensR, cy + lensR))

    clipPath(lensClip) {
        val sil = scratch.pathA
        sil.reset()
        val headCy = cy - lensR * 0.20f
        val headRx = lensR * 0.27f
        val headRy = lensR * 0.33f
        // Sculpted shoulders & neck silhouette
        val shTop = cy + lensR * 0.26f
        sil.moveTo(cx - lensR * 0.76f, cy + lensR * 1.06f)
        sil.cubicTo(
            cx - lensR * 0.68f, shTop + lensR * 0.14f,
            cx - lensR * 0.36f, shTop,
            cx - lensR * 0.15f, shTop - lensR * 0.04f,
        )
        sil.lineTo(cx - lensR * 0.12f, headCy + headRy * 0.72f)
        sil.lineTo(cx + lensR * 0.12f, headCy + headRy * 0.72f)
        sil.lineTo(cx + lensR * 0.15f, shTop - lensR * 0.04f)
        sil.cubicTo(
            cx + lensR * 0.36f, shTop,
            cx + lensR * 0.68f, shTop + lensR * 0.14f,
            cx + lensR * 0.76f, cy + lensR * 1.06f,
        )
        sil.close()

        val silBrush =
            Brush.linearGradient(
                0.0f to Color(0xFF1D161E),
                0.6f to Color(0xFF120E14),
                1.0f to Color(0xFF0A080C),
                start = Offset(cx - lensR, cy - lensR),
                end = Offset(cx + lensR, cy + lensR),
            )
        drawPath(sil, brush = silBrush)
        drawOval(
            brush = silBrush,
            topLeft = Offset(cx - headRx, headCy - headRy),
            size = Size(headRx * 2f, headRy * 2f),
        )

        // Warm rim-light contour hugging the right edge of head & shoulder
        val rimPulse = 0.75f + 0.25f * sin(shimmer * TWO_PI)
        val rimBrush =
            Brush.linearGradient(
                0.0f to warmGold.copy(alpha = 0.92f * rimPulse),
                0.45f to secondaryAccent.copy(alpha = 0.85f * rimPulse),
                0.85f to accent.copy(alpha = 0.45f * rimPulse),
                1.0f to Color.Transparent,
                start = Offset(cx + headRx * 1.1f, headCy - headRy),
                end = Offset(cx - headRx * 0.4f, cy + lensR * 0.8f),
            )
        drawArc(
            brush = rimBrush,
            startAngle = -72f,
            sweepAngle = 148f,
            useCenter = false,
            topLeft = Offset(cx - headRx, headCy - headRy),
            size = Size(headRx * 2f, headRy * 2f),
            style = Stroke(width = 2.2f * density, cap = StrokeCap.Round),
        )
        // Right shoulder rim arc
        val rimShoulder = scratch.pathB
        rimShoulder.reset()
        rimShoulder.moveTo(cx + lensR * 0.15f, shTop - lensR * 0.04f)
        rimShoulder.cubicTo(
            cx + lensR * 0.36f, shTop,
            cx + lensR * 0.66f, shTop + lensR * 0.14f,
            cx + lensR * 0.74f, cy + lensR * 0.94f,
        )
        drawPath(
            path = rimShoulder,
            brush = rimBrush,
            style = Stroke(width = 2.0f * density, cap = StrokeCap.Round),
        )
    }

    // Thin precision optical aperture rings & rotating focus arcs
    drawCircle(
        color = Color.White.copy(alpha = 0.24f),
        radius = lensR,
        center = lensCenter,
        style = Stroke(width = 1.15f * density),
    )
    val outerRingR = lensR * 1.16f
    drawCircle(
        color = Color.White.copy(alpha = 0.09f),
        radius = outerRingR,
        center = lensCenter,
        style = Stroke(width = 0.85f * density),
    )

    // Slowly orbiting cinema-lens aperture arc segments
    val arcRot = primary * 360f
    val arcBox = Size(outerRingR * 2f, outerRingR * 2f)
    val arcTopLeft = Offset(cx - outerRingR, cy - outerRingR)
    drawArc(
        color = secondaryAccent.copy(alpha = 0.68f),
        startAngle = arcRot - 42f,
        sweepAngle = 68f,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcBox,
        style = Stroke(width = 1.6f * density, cap = StrokeCap.Round),
    )
    drawArc(
        color = accent.copy(alpha = 0.56f),
        startAngle = arcRot + 138f,
        sweepAngle = 56f,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcBox,
        style = Stroke(width = 1.6f * density, cap = StrokeCap.Round),
    )

    // Graduated f-stop perimeter ticks around outer aperture ring
    val tickCount = 24
    val tickInner = outerRingR + 3f * density
    for (i in 0 until tickCount) {
        val ang = (i.toFloat() / tickCount) * TWO_PI
        val major = i % 6 == 0
        val tickLen = if (major) 5.5f * density else 2.8f * density
        val tAlpha = if (major) 0.34f else 0.14f
        val ca = cos(ang)
        val sa = sin(ang)
        drawLine(
            color = Color.White.copy(alpha = tAlpha),
            start = Offset(cx + ca * tickInner, cy + sa * tickInner),
            end = Offset(cx + ca * (tickInner + tickLen), cy + sa * (tickInner + tickLen)),
            strokeWidth = (if (major) 1.1f else 0.8f) * density,
            cap = StrokeCap.Round,
        )
    }
}

// ---------------------------------------------------------------------------
// 5. SPLIT_WIPE — Monochrome vs. Vivid Graded Mountain/Sun + Glowing < | > Handle
// ---------------------------------------------------------------------------

private fun DrawScope.drawSplitWipeStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    // Smooth oscillating split divider across 0.22f..0.78f (at static 0.42f -> ~0.55f hero balance)
    val wipeFrac = (0.50f + 0.28f * sin((primary - 0.39f) * TWO_PI)).coerceIn(0.22f, 0.78f)
    val dividerX = w * wipeFrac

    // Left half: muted cool monochrome RAW
    clipRect(left = 0f, top = 0f, right = dividerX, bottom = h) {
        drawSplitScene(graded = false, accent = accent, secondaryAccent = secondaryAccent, drift = drift, scratch = scratch)
    }

    // Right half: vivid glowing cinema graded composition
    clipRect(left = dividerX, top = 0f, right = w, bottom = h) {
        drawSplitScene(graded = true, accent = accent, secondaryAccent = secondaryAccent, drift = drift, scratch = scratch)
    }

    // Vertical glowing split-screen wipe divider aura
    val glowHalfW = 14f * density
    drawRect(
        brush =
            Brush.horizontalGradient(
                0.00f to Color.Transparent,
                0.36f to accent.copy(alpha = 0.22f),
                0.50f to Color.White.copy(alpha = 0.55f),
                0.64f to secondaryAccent.copy(alpha = 0.22f),
                1.00f to Color.Transparent,
                startX = dividerX - glowHalfW,
                endX = dividerX + glowHalfW,
            ),
        topLeft = Offset(dividerX - glowHalfW, 0f),
        size = Size(glowHalfW * 2f, h),
    )

    // Crisp hairline divider stem
    drawLine(
        color = Color.White.copy(alpha = 0.94f),
        start = Offset(dividerX, 0f),
        end = Offset(dividerX, h),
        strokeWidth = 1.6f * density,
    )

    // Centered circular < | > wipe handle
    val handleCenter = Offset(dividerX, h * 0.50f)
    val handleR = (unit * 0.115f).coerceIn(13f * density, 21f * density)

    // Handle outer bloom & dark drop halo
    val bloomR = (handleR * 1.9f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to accent.copy(alpha = 0.44f),
                0.6f to secondaryAccent.copy(alpha = 0.16f),
                1.0f to Color.Transparent,
                center = handleCenter,
                radius = bloomR,
            ),
        radius = bloomR,
        center = handleCenter,
    )
    drawCircle(color = Color(0xFF131118).copy(alpha = 0.92f), radius = handleR, center = handleCenter)
    drawCircle(
        brush =
            Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.96f),
                1.0f to secondaryAccent.copy(alpha = 0.90f),
                start = Offset(handleCenter.x - handleR, handleCenter.y - handleR),
                end = Offset(handleCenter.x + handleR, handleCenter.y + handleR),
            ),
        radius = handleR,
        center = handleCenter,
        style = Stroke(width = 1.5f * density),
    )

    // Crisp < | > vector chevrons & center separator
    val glyphStroke = Stroke(width = 1.55f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val chevW = handleR * 0.22f
    val chevH = handleR * 0.26f
    val chevOff = handleR * 0.38f

    // Left chevron <
    val chev = scratch.pathC
    chev.reset()
    chev.moveTo(handleCenter.x - chevOff + chevW * 0.5f, handleCenter.y - chevH)
    chev.lineTo(handleCenter.x - chevOff - chevW * 0.6f, handleCenter.y)
    chev.lineTo(handleCenter.x - chevOff + chevW * 0.5f, handleCenter.y + chevH)
    drawPath(chev, color = Color.White, style = glyphStroke)

    // Center bar |
    drawLine(
        color = Color.White.copy(alpha = 0.72f),
        start = Offset(handleCenter.x, handleCenter.y - chevH * 1.05f),
        end = Offset(handleCenter.x, handleCenter.y + chevH * 1.05f),
        strokeWidth = 1.25f * density,
        cap = StrokeCap.Round,
    )

    // Right chevron >
    chev.reset()
    chev.moveTo(handleCenter.x + chevOff - chevW * 0.5f, handleCenter.y - chevH)
    chev.lineTo(handleCenter.x + chevOff + chevW * 0.6f, handleCenter.y)
    chev.lineTo(handleCenter.x + chevOff - chevW * 0.5f, handleCenter.y + chevH)
    drawPath(chev, color = Color.White, style = glyphStroke)
}

private fun DrawScope.drawSplitScene(
    graded: Boolean,
    accent: Color,
    secondaryAccent: Color,
    drift: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val horizonY = h * 0.76f
    val sunCenter = Offset(w * 0.55f, h * 0.37f)
    val sunR = unit * 0.19f

    // Sky gradient
    val skyBrush =
        if (graded) {
            Brush.verticalGradient(
                0.00f to Color(0xFF17112B),
                0.48f to mixColor(Color(0xFF1E1338), accent, 0.36f),
                0.78f to mixColor(accent, secondaryAccent, 0.45f).copy(alpha = 0.72f),
                1.00f to Color(0xFF0C0A15),
            )
        } else {
            Brush.verticalGradient(
                0.00f to Color(0xFF23272E),
                0.55f to Color(0xFF343942),
                0.80f to Color(0xFF434852),
                1.00f to Color(0xFF191C21),
            )
        }
    drawRect(brush = skyBrush)

    // Sun halo + architectural celestial orb
    val haloR = (sunR * (2.6f + 0.15f * sin(drift * TWO_PI))).coerceAtLeast(1f)
    if (graded) {
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.00f to Color(0xFFFFF4D2).copy(alpha = 0.55f),
                    0.35f to accent.copy(alpha = 0.36f),
                    0.70f to secondaryAccent.copy(alpha = 0.14f),
                    1.00f to Color.Transparent,
                    center = sunCenter,
                    radius = haloR,
                ),
            radius = haloR,
            center = sunCenter,
        )
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to Color(0xFFFFF3C9),
                    0.5f to secondaryAccent,
                    1.0f to accent,
                    start = Offset(sunCenter.x, sunCenter.y - sunR),
                    end = Offset(sunCenter.x, sunCenter.y + sunR),
                ),
            radius = sunR,
            center = sunCenter,
        )
    } else {
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to Color(0xFF7B828F).copy(alpha = 0.22f),
                    1.0f to Color.Transparent,
                    center = sunCenter,
                    radius = haloR,
                ),
            radius = haloR,
            center = sunCenter,
        )
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to Color(0xFF7F8691),
                    1.0f to Color(0xFF565C66),
                    start = Offset(sunCenter.x, sunCenter.y - sunR),
                    end = Offset(sunCenter.x, sunCenter.y + sunR),
                ),
            radius = sunR,
            center = sunCenter,
        )
    }

    // Thin architectural solar orbit ring
    drawCircle(
        color = if (graded) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
        radius = sunR * 1.48f,
        center = sunCenter,
        style = Stroke(width = 0.9f * density),
    )

    // Far mountain silhouette range
    val farRange = scratch.pathA
    farRange.reset()
    farRange.moveTo(0f, horizonY)
    farRange.lineTo(w * 0.14f, h * 0.52f)
    farRange.lineTo(w * 0.30f, h * 0.62f)
    farRange.lineTo(w * 0.48f, h * 0.44f)
    farRange.lineTo(w * 0.66f, h * 0.58f)
    farRange.lineTo(w * 0.84f, h * 0.46f)
    farRange.lineTo(w, h * 0.58f)
    farRange.lineTo(w, horizonY)
    farRange.close()
    drawPath(
        path = farRange,
        brush =
            if (graded) {
                Brush.verticalGradient(
                    0.0f to mixColor(Color(0xFF2A1B47), accent, 0.32f),
                    1.0f to Color(0xFF140E24),
                    startY = h * 0.44f,
                    endY = horizonY,
                )
            } else {
                Brush.verticalGradient(
                    0.0f to Color(0xFF3E434C),
                    1.0f to Color(0xFF282C33),
                    startY = h * 0.44f,
                    endY = horizonY,
                )
            },
    )

    // Hero geometric faceted twin peaks (shadow facet + lit facet)
    val leftPeak = Offset(w * 0.32f, h * 0.36f)
    val rightPeak = Offset(w * 0.72f, h * 0.40f)

    // Left hero peak — dark face
    val mLeft = scratch.pathB
    mLeft.reset()
    mLeft.moveTo(w * 0.04f, horizonY)
    mLeft.lineTo(leftPeak.x, leftPeak.y)
    mLeft.lineTo(w * 0.36f, horizonY)
    mLeft.close()
    drawPath(
        path = mLeft,
        color = if (graded) Color(0xFF120C21) else Color(0xFF23272E),
    )

    // Left hero peak — sun-lit ridge facet
    mLeft.reset()
    mLeft.moveTo(leftPeak.x, leftPeak.y)
    mLeft.lineTo(w * 0.56f, horizonY)
    mLeft.lineTo(w * 0.36f, horizonY)
    mLeft.close()
    drawPath(
        path = mLeft,
        brush =
            if (graded) {
                Brush.linearGradient(
                    0.0f to mixColor(accent, Color.White, 0.25f),
                    0.6f to secondaryAccent.copy(alpha = 0.85f),
                    1.0f to Color(0xFF1C1333),
                    start = leftPeak,
                    end = Offset(w * 0.50f, horizonY),
                )
            } else {
                Brush.linearGradient(
                    0.0f to Color(0xFF565C66),
                    1.0f to Color(0xFF2D3138),
                    start = leftPeak,
                    end = Offset(w * 0.50f, horizonY),
                )
            },
    )

    // Right hero peak — lit inner slope facing sun
    val mRight = scratch.pathB
    mRight.reset()
    mRight.moveTo(w * 0.48f, horizonY)
    mRight.lineTo(rightPeak.x, rightPeak.y)
    mRight.lineTo(w * 0.70f, horizonY)
    mRight.close()
    drawPath(
        path = mRight,
        brush =
            if (graded) {
                Brush.linearGradient(
                    0.0f to mixColor(secondaryAccent, Color(0xFFFFF0C8), 0.30f),
                    0.65f to accent.copy(alpha = 0.80f),
                    1.0f to Color(0xFF1A112E),
                    start = rightPeak,
                    end = Offset(w * 0.58f, horizonY),
                )
            } else {
                Brush.linearGradient(
                    0.0f to Color(0xFF585E68),
                    1.0f to Color(0xFF2E323A),
                    start = rightPeak,
                    end = Offset(w * 0.58f, horizonY),
                )
            },
    )

    // Right hero peak — shaded outer facet
    mRight.reset()
    mRight.moveTo(rightPeak.x, rightPeak.y)
    mRight.lineTo(w * 0.98f, horizonY)
    mRight.lineTo(w * 0.70f, horizonY)
    mRight.close()
    drawPath(
        path = mRight,
        color = if (graded) Color(0xFF0E091A) else Color(0xFF1E2228),
    )

    // Horizon reflection plane
    drawRect(
        brush =
            if (graded) {
                Brush.verticalGradient(
                    0.0f to mixColor(Color(0xFF160E28), accent, 0.25f),
                    1.0f to Color(0xFF08060F),
                    startY = horizonY,
                    endY = h,
                )
            } else {
                Brush.verticalGradient(
                    0.0f to Color(0xFF20242B),
                    1.0f to Color(0xFF14171C),
                    startY = horizonY,
                    endY = h,
                )
            },
        topLeft = Offset(0f, horizonY),
        size = Size(w, (h - horizonY).coerceAtLeast(1f)),
    )

    // Glowing horizon rim & stylized reflection lines
    drawLine(
        brush =
            if (graded) {
                Brush.horizontalGradient(
                    0.0f to accent.copy(alpha = 0.25f),
                    0.55f to Color(0xFFFFF1C4).copy(alpha = 0.85f),
                    1.0f to secondaryAccent.copy(alpha = 0.25f),
                )
            } else {
                Brush.horizontalGradient(
                    0.0f to Color.White.copy(alpha = 0.08f),
                    0.55f to Color.White.copy(alpha = 0.24f),
                    1.0f to Color.White.copy(alpha = 0.08f),
                )
            },
        start = Offset(0f, horizonY),
        end = Offset(w, horizonY),
        strokeWidth = 1.2f * density,
    )

    for (i in 1..4) {
        val frac = i / 5f
        val ry = horizonY + (h - horizonY) * frac
        val halfSpan = sunR * (1.25f - frac * 0.75f)
        drawLine(
            color = if (graded) secondaryAccent.copy(alpha = 0.45f * (1f - frac * 0.6f)) else Color.White.copy(alpha = 0.12f * (1f - frac * 0.5f)),
            start = Offset(sunCenter.x - halfSpan, ry),
            end = Offset(sunCenter.x + halfSpan, ry),
            strokeWidth = (1.6f - frac * 0.6f) * density,
            cap = StrokeCap.Round,
        )
    }
}

// ---------------------------------------------------------------------------
// 6. SOCIAL_FRAMES — Morphing 9:16 / 1:1 / 3:1 Aspect Frames + L-Brackets + Reticle
// ---------------------------------------------------------------------------

private fun DrawScope.drawSocialFramesStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    shimmer: Float,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cx = w * 0.50f
    val cy = h * 0.50f

    drawStageBackdrop(accent, secondaryAccent, primary, glowStrength = 0.20f)
    drawDraftingGrid(step = (unit * 0.095f).coerceAtLeast(11f), minorAlpha = 0.03f, majorAlpha = 0.065f)

    // Exact target sizes for 3:1 Header, 9:16 Story/Reel, and 1:1 Post
    val headerW = w * 0.78f
    val headerH = min(headerW / 3f, h * 0.42f)

    val storyH = h * 0.78f
    val storyW = min(storyH * (9f / 16f), w * 0.54f)

    val squareSide = min(w * 0.56f, h * 0.70f)

    fun centeredRect(rw: Float, rh: Float) =
        Rect(cx - rw * 0.5f, cy - rh * 0.5f, cx + rw * 0.5f, cy + rh * 0.5f)

    val rectHeader = centeredRect(headerW, headerH)
    val rectStory = centeredRect(storyW, storyH)
    val rectSquare = centeredRect(squareSide, squareSide)

    // Subtle dashed nested ghost references for all three aspect ratios
    val ghostDash = PathEffect.dashPathEffect(floatArrayOf(3.5f * density, 3.5f * density))
    val ghostStroke = Stroke(width = 0.85f * density, pathEffect = ghostDash)
    for (ghost in listOf(rectHeader, rectStory, rectSquare)) {
        drawRect(
            color = Color.White.copy(alpha = 0.12f),
            topLeft = ghost.topLeft,
            size = ghost.size,
            style = ghostStroke,
        )
    }

    // Morph cycle with clean dwell plateaus so 0.42f static hero displays crisp 9:16 Story/Reel!
    // 0.00..0.15 hold 3:1 -> 0.15..0.32 morph 3:1 to 9:16 -> 0.32..0.50 hold 9:16
    // -> 0.50..0.67 morph 9:16 to 1:1 -> 0.67..0.83 hold 1:1 -> 0.83..1.00 morph 1:1 to 3:1
    val activeW: Float
    val activeH: Float
    when {
        primary < 0.15f -> {
            activeW = headerW
            activeH = headerH
        }
        primary < 0.32f -> {
            val t = smoothStep(0.15f, 0.32f, primary)
            activeW = lerpF(headerW, storyW, t)
            activeH = lerpF(headerH, storyH, t)
        }
        primary < 0.50f -> {
            activeW = storyW
            activeH = storyH
        }
        primary < 0.67f -> {
            val t = smoothStep(0.50f, 0.67f, primary)
            activeW = lerpF(storyW, squareSide, t)
            activeH = lerpF(storyH, squareSide, t)
        }
        primary < 0.83f -> {
            activeW = squareSide
            activeH = squareSide
        }
        else -> {
            val t = smoothStep(0.83f, 1.00f, primary)
            activeW = lerpF(squareSide, headerW, t)
            activeH = lerpF(squareSide, headerH, t)
        }
    }

    val active = centeredRect(activeW, activeH)

    // Translucent studio fill inside active frame
    drawRect(
        brush =
            Brush.linearGradient(
                0.0f to accent.copy(alpha = 0.16f),
                0.55f to secondaryAccent.copy(alpha = 0.10f),
                1.0f to accent.copy(alpha = 0.06f),
                start = active.topLeft,
                end = active.bottomRight,
            ),
        topLeft = active.topLeft,
        size = active.size,
    )

    // Rule-of-thirds interior hairlines
    val gridColor = Color.White.copy(alpha = 0.14f)
    val gridStroke = 0.75f * density
    for (k in 1..2) {
        val vx = active.left + active.width * (k / 3f)
        val hy = active.top + active.height * (k / 3f)
        drawLine(gridColor, Offset(vx, active.top), Offset(vx, active.bottom), gridStroke)
        drawLine(gridColor, Offset(active.left, hy), Offset(active.right, hy), gridStroke)
    }

    // Safe-zone inset margin guide
    val safePadX = active.width * 0.09f
    val safePadY = active.height * 0.09f
    if (active.width > safePadX * 2f + 4f && active.height > safePadY * 2f + 4f) {
        drawRect(
            color = secondaryAccent.copy(alpha = 0.30f),
            topLeft = Offset(active.left + safePadX, active.top + safePadY),
            size = Size(active.width - safePadX * 2f, active.height - safePadY * 2f),
            style = Stroke(width = 0.8f * density, pathEffect = ghostDash),
        )
    }

    // Active frame perimeter border
    drawRect(
        brush =
            Brush.linearGradient(
                0.0f to accent.copy(alpha = 0.78f),
                1.0f to secondaryAccent.copy(alpha = 0.78f),
                start = active.topLeft,
                end = active.bottomRight,
            ),
        topLeft = active.topLeft,
        size = active.size,
        style = Stroke(width = 1.2f * density),
    )

    // Glowing L-corner crop brackets
    val bracketLen = (min(active.width, active.height) * 0.22f).coerceIn(10f * density, 22f * density)
    val glowStroke = 5.5f * density
    val crispStroke = 2.2f * density

    fun drawCornerBracket(corner: Offset, dx: Float, dy: Float) {
        val hEnd = Offset(corner.x + dx * bracketLen, corner.y)
        val vEnd = Offset(corner.x, corner.y + dy * bracketLen)
        // Glow pass
        drawLine(accent.copy(alpha = 0.36f), corner, hEnd, glowStroke, StrokeCap.Round)
        drawLine(accent.copy(alpha = 0.36f), corner, vEnd, glowStroke, StrokeCap.Round)
        // Crisp bright pass
        drawLine(Color(0xFFF9FCFF), corner, hEnd, crispStroke, StrokeCap.Round)
        drawLine(Color(0xFFF9FCFF), corner, vEnd, crispStroke, StrokeCap.Round)
    }

    drawCornerBracket(active.topLeft, 1f, 1f)
    drawCornerBracket(active.topRight, -1f, 1f)
    drawCornerBracket(active.bottomLeft, 1f, -1f)
    drawCornerBracket(active.bottomRight, -1f, -1f)

    // Subtle pulsing center reticle
    val pulse = 0.5f + 0.5f * sin(shimmer * TWO_PI)
    val reticleR = unit * (0.052f + 0.014f * pulse)
    val crossSpan = unit * 0.088f
    val crossGap = unit * 0.028f

    drawCircle(
        color = secondaryAccent.copy(alpha = 0.26f + 0.26f * pulse),
        radius = reticleR * 1.45f,
        center = Offset(cx, cy),
        style = Stroke(width = 0.85f * density),
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.78f),
        radius = reticleR,
        center = Offset(cx, cy),
        style = Stroke(width = 1.15f * density),
    )
    val retColor = Color.White.copy(alpha = 0.68f)
    val retW = 1.0f * density
    drawLine(retColor, Offset(cx - crossSpan, cy), Offset(cx - crossGap, cy), retW, StrokeCap.Round)
    drawLine(retColor, Offset(cx + crossGap, cy), Offset(cx + crossSpan, cy), retW, StrokeCap.Round)
    drawLine(retColor, Offset(cx, cy - crossSpan), Offset(cx, cy - crossGap), retW, StrokeCap.Round)
    drawLine(retColor, Offset(cx, cy + crossGap), Offset(cx, cy + crossSpan), retW, StrokeCap.Round)
    drawCircle(color = accent, radius = 2.2f * density, center = Offset(cx, cy))
}

// ---------------------------------------------------------------------------
// 7. VIDEO_TIMELINE — FilmCraft V2 / V1 / A1 Multi-Track + Animated Playhead
// ---------------------------------------------------------------------------

private fun DrawScope.drawVideoTimelineStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    drawStageBackdrop(accent, secondaryAccent, primary, glowStrength = 0.18f)

    val outerPadX = w * 0.06f
    val rulerTop = h * 0.11f
    val rulerBottom = h * 0.23f
    val headerLeft = outerPadX
    val headerWidth = (w * 0.085f).coerceAtLeast(18f * density)
    val laneLeft = headerLeft + headerWidth + 7f * density
    val laneRight = w - outerPadX
    val laneW = (laneRight - laneLeft).coerceAtLeast(24f)

    // Timecode ruler bar & ticks
    drawLine(
        color = Color.White.copy(alpha = 0.12f),
        start = Offset(laneLeft, rulerBottom),
        end = Offset(laneRight, rulerBottom),
        strokeWidth = 0.9f * density,
    )
    val tickCount = 30
    for (i in 0..tickCount) {
        val tx = laneLeft + (i.toFloat() / tickCount) * laneW
        val isMajor = i % 5 == 0
        val tickH = if (isMajor) (rulerBottom - rulerTop) * 0.62f else (rulerBottom - rulerTop) * 0.28f
        drawLine(
            color = Color.White.copy(alpha = if (isMajor) 0.34f else 0.14f),
            start = Offset(tx, rulerBottom - tickH),
            end = Offset(tx, rulerBottom),
            strokeWidth = (if (isMajor) 1.1f else 0.75f) * density,
        )
        if (isMajor && i < tickCount) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(tx + 3f * density, rulerTop + 1f * density),
                size = Size(10f * density, 2.2f * density),
                cornerRadius = CornerRadius(1.2f * density),
            )
        }
    }

    // Track geometry: V2 (Overlay), V1 (Main Graded Video), A1 (Audio Waveform)
    val contentTop = rulerBottom + h * 0.055f
    val contentBottom = h * 0.90f
    val totalTracksH = (contentBottom - contentTop).coerceAtLeast(36f)
    val gapY = totalTracksH * 0.09f
    val usableH = totalTracksH - gapY * 2f

    val v2Top = contentTop
    val v2H = usableH * 0.26f
    val v1Top = v2Top + v2H + gapY
    val v1H = usableH * 0.42f
    val a1Top = v1Top + v1H + gapY
    val a1H = usableH * 0.32f

    // Smooth playhead scrub position (static 0.42f -> ~0.52 right over center hero clips)
    val playFrac = 0.50f + 0.40f * sin((primary - 0.41f) * TWO_PI)
    val playheadX = laneLeft + laneW * playFrac.coerceIn(0.06f, 0.94f)

    // Track header pills on left rail
    fun drawTrackHeader(top: Float, height: Float, tint: Color, glyphKind: Int) {
        val radius = CornerRadius(5f * density)
        drawRoundRect(
            color = Color(0xFF1A1615),
            topLeft = Offset(headerLeft, top),
            size = Size(headerWidth, height),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.08f),
            topLeft = Offset(headerLeft, top),
            size = Size(headerWidth, height),
            cornerRadius = radius,
            style = Stroke(width = 0.8f * density),
        )
        // Left color status bar
        drawRoundRect(
            color = tint.copy(alpha = 0.90f),
            topLeft = Offset(headerLeft + 2.5f * density, top + height * 0.20f),
            size = Size(2.5f * density, height * 0.60f),
            cornerRadius = CornerRadius(2f * density),
        )
        // Minimal icon dot/lines
        val gx = headerLeft + headerWidth * 0.60f
        val gy = top + height * 0.50f
        val gR = min(headerWidth, height) * 0.19f
        when (glyphKind) {
            0 -> {
                // V2 diamond overlay mark
                val dPath = scratch.pathC
                dPath.reset()
                dPath.moveTo(gx, gy - gR)
                dPath.lineTo(gx + gR, gy)
                dPath.lineTo(gx, gy + gR)
                dPath.lineTo(gx - gR, gy)
                dPath.close()
                drawPath(dPath, color = tint.copy(alpha = 0.85f))
            }
            1 -> {
                // V1 video frame mark
                drawRoundRect(
                    color = tint.copy(alpha = 0.88f),
                    topLeft = Offset(gx - gR * 1.15f, gy - gR * 0.8f),
                    size = Size(gR * 2.3f, gR * 1.6f),
                    cornerRadius = CornerRadius(2f * density),
                    style = Stroke(width = 1.2f * density),
                )
            }
            else -> {
                // A1 waveform mini-bars
                for (b in -1..1) {
                    val bh = if (b == 0) gR * 1.25f else gR * 0.65f
                    drawLine(
                        color = tint.copy(alpha = 0.88f),
                        start = Offset(gx + b * gR * 0.72f, gy - bh),
                        end = Offset(gx + b * gR * 0.72f, gy + bh),
                        strokeWidth = 1.3f * density,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }

    drawTrackHeader(v2Top, v2H, secondaryAccent, 0)
    drawTrackHeader(v1Top, v1H, accent, 1)
    drawTrackHeader(a1Top, a1H, HearthColors.audio, 2)

    // Recessed lane backgrounds
    val laneCorner = CornerRadius(6f * density)
    for ((top, height) in listOf(v2Top to v2H, v1Top to v1H, a1Top to a1H)) {
        drawRoundRect(
            color = Color(0xFF141110).copy(alpha = 0.85f),
            topLeft = Offset(laneLeft, top),
            size = Size(laneW, height),
            cornerRadius = laneCorner,
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.055f),
            topLeft = Offset(laneLeft, top),
            size = Size(laneW, height),
            cornerRadius = laneCorner,
            style = Stroke(width = 0.75f * density),
        )
    }

    // Track V2: Overlay glass clip blocks
    fun drawGlassClip(
        startFrac: Float,
        endFrac: Float,
        top: Float,
        height: Float,
        c1: Color,
        c2: Color,
        drawFilmDetails: Boolean,
    ) {
        val x0 = laneLeft + laneW * startFrac
        val cw = (laneW * (endFrac - startFrac)).coerceAtLeast(8f)
        val active = playheadX in x0..(x0 + cw)
        val r = CornerRadius(6f * density)

        drawRoundRect(
            brush =
                Brush.linearGradient(
                    0.0f to c1.copy(alpha = if (active) 0.34f else 0.22f),
                    1.0f to c2.copy(alpha = if (active) 0.22f else 0.13f),
                    start = Offset(x0, top),
                    end = Offset(x0 + cw, top + height),
                ),
            topLeft = Offset(x0, top),
            size = Size(cw, height),
            cornerRadius = r,
        )

        // Subtle color-grade curve & film frame ticks inside V1 clips
        if (drawFilmDetails && cw > 18f) {
            val frames = (cw / (unit * 0.14f)).toInt().coerceIn(2, 6)
            for (f in 1 until frames) {
                val fx = x0 + cw * (f.toFloat() / frames)
                drawLine(
                    color = Color.White.copy(alpha = 0.07f),
                    start = Offset(fx, top + 3f * density),
                    end = Offset(fx, top + height - 3f * density),
                    strokeWidth = 0.7f * density,
                )
            }
            // Grading curve wave inside clip
            val wave = scratch.pathA
            wave.reset()
            val midY = top + height * 0.56f
            val amp = height * 0.22f
            wave.moveTo(x0 + 4f * density, midY)
            wave.cubicTo(
                x0 + cw * 0.33f, midY - amp,
                x0 + cw * 0.66f, midY + amp,
                x0 + cw - 4f * density, midY - amp * 0.35f,
            )
            drawPath(
                path = wave,
                color = c1.copy(alpha = if (active) 0.68f else 0.38f),
                style = Stroke(width = 1.3f * density, cap = StrokeCap.Round),
            )
        } else {
            // Keyframe diamond inside V2 overlay clip
            val kx = x0 + cw * 0.5f
            val ky = top + height * 0.5f
            val kr = (height * 0.22f).coerceIn(2.5f * density, 5f * density)
            val kd = scratch.pathC
            kd.reset()
            kd.moveTo(kx, ky - kr)
            kd.lineTo(kx + kr, ky)
            kd.lineTo(kx, ky + kr)
            kd.lineTo(kx - kr, ky)
            kd.close()
            drawPath(kd, color = Color.White.copy(alpha = if (active) 0.85f else 0.45f))
        }

        // Top specular bevel highlight
        drawLine(
            color = c1.copy(alpha = if (active) 0.85f else 0.45f),
            start = Offset(x0 + 5f * density, top + 0.8f * density),
            end = Offset(x0 + cw - 5f * density, top + 0.8f * density),
            strokeWidth = 1.2f * density,
            cap = StrokeCap.Round,
        )

        // Crisp rounded outline
        drawRoundRect(
            color = c1.copy(alpha = if (active) 0.88f else 0.44f),
            topLeft = Offset(x0, top),
            size = Size(cw, height),
            cornerRadius = r,
            style = Stroke(width = (if (active) 1.35f else 0.95f) * density),
        )
    }

    drawGlassClip(0.16f, 0.48f, v2Top, v2H, secondaryAccent, accent, drawFilmDetails = false)
    drawGlassClip(0.58f, 0.88f, v2Top, v2H, Color(0xFFF5C451), secondaryAccent, drawFilmDetails = false)

    // Track V1: Graded video clips
    drawGlassClip(0.01f, 0.33f, v1Top, v1H, accent, secondaryAccent, drawFilmDetails = true)
    drawGlassClip(0.35f, 0.72f, v1Top, v1H, secondaryAccent, accent, drawFilmDetails = true)
    drawGlassClip(0.74f, 0.99f, v1Top, v1H, HearthColors.video, secondaryAccent, drawFilmDetails = true)

    // Track A1: Animated audio waveform clip
    val audioLeft = laneLeft + laneW * 0.03f
    val audioW = laneW * 0.94f
    val audioColor = HearthColors.audio
    drawRoundRect(
        color = audioColor.copy(alpha = 0.12f),
        topLeft = Offset(audioLeft, a1Top),
        size = Size(audioW, a1H),
        cornerRadius = laneCorner,
    )
    drawRoundRect(
        color = audioColor.copy(alpha = 0.38f),
        topLeft = Offset(audioLeft, a1Top),
        size = Size(audioW, a1H),
        cornerRadius = laneCorner,
        style = Stroke(width = 0.95f * density),
    )

    val barCount = (audioW / (4.4f * density)).toInt().coerceIn(22, 54)
    val barStep = audioW / barCount
    val audioMidY = a1Top + a1H * 0.50f
    val maxBarHalf = a1H * 0.38f
    for (i in 0 until barCount) {
        val frac = (i + 0.5f) / barCount
        val bx = audioLeft + (i + 0.5f) * barStep
        // Musical multi-harmonic envelope + gentle live level ripple near playhead
        val env =
            0.26f +
                0.38f * abs(sin(frac * 13.5f + 0.6f)) +
                0.24f * abs(sin(frac * 29.0f + 1.9f))
        val distToPlay = abs(bx - playheadX) / (laneW * 0.16f).coerceAtLeast(1f)
        val liveBoost = (1f - distToPlay.coerceIn(0f, 1f)) * (0.20f + 0.14f * sin(shimmer * TWO_PI * 3f + i))
        val barHalf = (maxBarHalf * (env + liveBoost)).coerceIn(2f * density, maxBarHalf)
        val played = bx <= playheadX
        drawLine(
            color = audioColor.copy(alpha = if (played) 0.92f else 0.44f),
            start = Offset(bx, audioMidY - barHalf),
            end = Offset(bx, audioMidY + barHalf),
            strokeWidth = (barStep * 0.46f).coerceIn(1.3f * density, 2.6f * density),
            cap = StrokeCap.Round,
        )
    }

    // Glowing vertical ember playhead
    val headGlowW = 14f * density
    drawRect(
        brush =
            Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.5f to accent.copy(alpha = 0.32f),
                1.0f to Color.Transparent,
                startX = playheadX - headGlowW,
                endX = playheadX + headGlowW,
            ),
        topLeft = Offset(playheadX - headGlowW, rulerTop),
        size = Size(headGlowW * 2f, contentBottom - rulerTop),
    )

    // Playhead stem
    drawLine(
        color = Color(0xFFFF9054),
        start = Offset(playheadX, rulerTop + 5f * density),
        end = Offset(playheadX, contentBottom + 3f * density),
        strokeWidth = 1.9f * density,
        cap = StrokeCap.Round,
    )

    // Sculpted FilmCraft playhead cap in ruler
    val capW = 11f * density
    val capH = (rulerBottom - rulerTop).coerceIn(9f * density, 15f * density)
    val capPath = scratch.pathB
    capPath.reset()
    capPath.moveTo(playheadX - capW * 0.5f, rulerTop)
    capPath.lineTo(playheadX + capW * 0.5f, rulerTop)
    capPath.lineTo(playheadX + capW * 0.5f, rulerTop + capH * 0.62f)
    capPath.lineTo(playheadX, rulerTop + capH * 1.05f)
    capPath.lineTo(playheadX - capW * 0.5f, rulerTop + capH * 0.62f)
    capPath.close()
    drawPath(capPath, color = accent)
    drawLine(
        color = Color(0xFFFFF3D6).copy(alpha = 0.85f),
        start = Offset(playheadX - capW * 0.25f, rulerTop + 2.5f * density),
        end = Offset(playheadX + capW * 0.25f, rulerTop + 2.5f * density),
        strokeWidth = 1.1f * density,
        cap = StrokeCap.Round,
    )
}

// ---------------------------------------------------------------------------
// 8. VIDEO_OVERLAY — 16:9 Cinema Monitor + Lower-Third Title + SVG Badge on V2
// ---------------------------------------------------------------------------

private fun DrawScope.drawVideoOverlayStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.19f)

    // Fit crisp 16:9 cinema monitor leaving room underneath for a sleek V2 overlay track strip
    val v2StripH = (h * 0.115f).coerceIn(12f * density, 22f * density)
    val availH = (h * 0.80f - v2StripH).coerceAtLeast(32f)
    val availW = w * 0.86f
    val monW: Float
    val monH: Float
    if (availW / availH > 16f / 9f) {
        monH = availH
        monW = monH * (16f / 9f)
    } else {
        monW = availW
        monH = monW * (9f / 16f)
    }
    val monLeft = (w - monW) * 0.5f
    val monTop = ((h - (monH + v2StripH + 8f * density)) * 0.5f).coerceAtLeast(6f * density)
    val monRect = Rect(monLeft, monTop, monLeft + monW, monTop + monH)
    val monCorner = CornerRadius(8f * density)

    // Monitor clip path
    val monPath = scratch.clipPath
    monPath.reset()
    monPath.addRoundRect(RoundRect(monRect, monCorner))

    // Monitor interior: cinema lighting, letterbox bars, scanlines, lower-third & SVG badge
    clipPath(monPath) {
        drawRect(
            brush =
                Brush.linearGradient(
                    0.0f to Color(0xFF161A24),
                    0.5f to Color(0xFF0E1017),
                    1.0f to Color(0xFF0A0B10),
                    start = monRect.topLeft,
                    end = monRect.bottomRight,
                ),
            topLeft = monRect.topLeft,
            size = monRect.size,
        )

        // Atmospheric cinema spotlight sweep inside viewport
        val spotCenter = Offset(monRect.left + monW * (0.64f + 0.08f * sin(drift * TWO_PI)), monRect.top + monH * 0.42f)
        val spotR = (monW * 0.52f).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to accent.copy(alpha = 0.24f),
                    0.5f to secondaryAccent.copy(alpha = 0.10f),
                    1.0f to Color.Transparent,
                    center = spotCenter,
                    radius = spotR,
                ),
            radius = spotR,
            center = spotCenter,
        )

        // Subtle cinema monitor scanlines
        val scanStep = 3.8f * density
        var sy = monRect.top + scanStep
        while (sy < monRect.bottom) {
            drawLine(
                color = Color.White.copy(alpha = 0.028f),
                start = Offset(monRect.left, sy),
                end = Offset(monRect.right, sy),
                strokeWidth = 0.7f * density,
            )
            sy += scanStep
        }

        // Top & bottom subtle cinema letterbox framing bars
        val barH = monH * 0.115f
        drawRect(color = Color.Black.copy(alpha = 0.54f), topLeft = monRect.topLeft, size = Size(monW, barH))
        drawRect(
            color = Color.Black.copy(alpha = 0.54f),
            topLeft = Offset(monRect.left, monRect.bottom - barH),
            size = Size(monW, barH),
        )

        // Subtle viewfinder corner ticks & pulsing live dot
        val vfPadX = monW * 0.045f
        val vfPadY = barH + monH * 0.055f
        val recAlpha = 0.55f + 0.45f * sin(shimmer * TWO_PI * 2f)
        drawCircle(
            color = accent.copy(alpha = recAlpha),
            radius = 2.6f * density,
            center = Offset(monRect.left + vfPadX + 3f * density, monRect.top + vfPadY),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.34f),
            topLeft = Offset(monRect.left + vfPadX + 9f * density, monRect.top + vfPadY - 1.3f * density),
            size = Size(16f * density, 2.6f * density),
            cornerRadius = CornerRadius(1.3f * density),
        )

        // Slide-in timing for lower-third title bar (fully settled at static 0.42f!)
        val slideProgress =
            when {
                primary < 0.22f -> smoothStep(0.02f, 0.22f, primary)
                primary < 0.86f -> 1f
                else -> 1f - smoothStep(0.86f, 0.98f, primary) * 0.35f
            }

        // Glowing Lower-Third Title Bar
        val ltW = monW * 0.48f
        val ltH = monH * 0.21f
        val ltLeft = monRect.left + monW * 0.055f - (1f - slideProgress) * monW * 0.18f
        val ltTop = monRect.bottom - barH - ltH - monH * 0.075f
        val ltAlpha = (0.25f + 0.75f * slideProgress).coerceIn(0f, 1f)

        // Soft ambient glow behind lower-third accent edge
        val ltGlowR = (ltH * 1.5f).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to accent.copy(alpha = 0.36f * ltAlpha),
                    1.0f to Color.Transparent,
                    center = Offset(ltLeft + 3f * density, ltTop + ltH * 0.5f),
                    radius = ltGlowR,
                ),
            radius = ltGlowR,
            center = Offset(ltLeft + 3f * density, ltTop + ltH * 0.5f),
        )

        // Frosted glass lower-third card
        drawRoundRect(
            color = Color(0xFF10131C).copy(alpha = 0.82f * ltAlpha),
            topLeft = Offset(ltLeft, ltTop),
            size = Size(ltW, ltH),
            cornerRadius = CornerRadius(5f * density),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.16f * ltAlpha),
            topLeft = Offset(ltLeft, ltTop),
            size = Size(ltW, ltH),
            cornerRadius = CornerRadius(5f * density),
            style = Stroke(width = 0.85f * density),
        )
        // Left vertical glowing accent bar
        drawRoundRect(
            brush =
                Brush.verticalGradient(
                    0.0f to secondaryAccent.copy(alpha = ltAlpha),
                    1.0f to accent.copy(alpha = ltAlpha),
                    startY = ltTop,
                    endY = ltTop + ltH,
                ),
            topLeft = Offset(ltLeft, ltTop + 2f * density),
            size = Size(3.2f * density, (ltH - 4f * density).coerceAtLeast(2f)),
            cornerRadius = CornerRadius(2f * density),
        )
        // Crisp broadcast headline + subtitle typography bars
        val textX = ltLeft + 9f * density
        drawRoundRect(
            color = Color(0xFFF7EFE7).copy(alpha = 0.90f * ltAlpha),
            topLeft = Offset(textX, ltTop + ltH * 0.24f),
            size = Size((ltW - 20f * density).coerceAtLeast(6f), (ltH * 0.21f).coerceAtLeast(2f)),
            cornerRadius = CornerRadius(2f * density),
        )
        drawRoundRect(
            color = secondaryAccent.copy(alpha = 0.78f * ltAlpha),
            topLeft = Offset(textX, ltTop + ltH * 0.58f),
            size = Size(((ltW - 20f * density) * 0.62f).coerceAtLeast(4f), (ltH * 0.15f).coerceAtLeast(1.8f)),
            cornerRadius = CornerRadius(2f * density),
        )

        // Translucent SVG Vector Badge landing smoothly into upper-right focal quadrant
        val landProgress =
            when {
                primary < 0.26f -> smoothStep(0.06f, 0.26f, primary)
                primary < 0.88f -> 1f
                else -> 1f - smoothStep(0.88f, 0.99f, primary) * 0.25f
            }
        val badgeCenter =
            Offset(
                x = monRect.right - monW * 0.22f,
                y = monRect.top + monH * 0.44f - (1f - landProgress) * monH * 0.14f,
            )
        val badgeR = (monH * 0.185f).coerceAtLeast(10f * density)

        // Animated concentric glowing ring pulsing around landed SVG badge
        val ringWave = (shimmer + 0.15f) % 1f
        val expandR = badgeR * lerpF(1.02f, 1.72f, ringWave)
        val expandAlpha = (1f - ringWave).pow(1.4f) * 0.65f * landProgress
        drawCircle(
            color = accent.copy(alpha = expandAlpha),
            radius = expandR,
            center = badgeCenter,
            style = Stroke(width = 1.4f * density),
        )

        val badgeGlowR = (badgeR * 1.9f).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to accent.copy(alpha = 0.38f * landProgress),
                    0.55f to secondaryAccent.copy(alpha = 0.14f * landProgress),
                    1.0f to Color.Transparent,
                    center = badgeCenter,
                    radius = badgeGlowR,
                ),
            radius = badgeGlowR,
            center = badgeCenter,
        )

        // Translucent frosted glass SVG vector badge disc
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to accent.copy(alpha = 0.26f * landProgress),
                    1.0f to Color(0xFF0E141B).copy(alpha = 0.76f * landProgress),
                    start = Offset(badgeCenter.x - badgeR, badgeCenter.y - badgeR),
                    end = Offset(badgeCenter.x + badgeR, badgeCenter.y + badgeR),
                ),
            radius = badgeR,
            center = badgeCenter,
        )
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to Color(0xFFFFF5D1).copy(alpha = 0.90f * landProgress),
                    0.5f to accent.copy(alpha = 0.88f * landProgress),
                    1.0f to secondaryAccent.copy(alpha = 0.88f * landProgress),
                    start = Offset(badgeCenter.x - badgeR, badgeCenter.y - badgeR),
                    end = Offset(badgeCenter.x + badgeR, badgeCenter.y + badgeR),
                ),
            radius = badgeR,
            center = badgeCenter,
            style = Stroke(width = 1.4f * density),
        )

        // Crisp SVG vector diamond-star emblem + 4 corner vector node handles
        drawSparkleStar(
            center = badgeCenter,
            radius = badgeR * 0.56f,
            color = Color(0xFFFFFDF7),
            alpha = 0.96f * landProgress,
            scratchPath = scratch.pathC,
        )
        val nodeBox = badgeR * 0.68f
        val nodeHalf = 1.7f * density
        for ((nx, ny) in listOf(
            (badgeCenter.x - nodeBox) to (badgeCenter.y - nodeBox),
            (badgeCenter.x + nodeBox) to (badgeCenter.y - nodeBox),
            (badgeCenter.x - nodeBox) to (badgeCenter.y + nodeBox),
            (badgeCenter.x + nodeBox) to (badgeCenter.y + nodeBox),
        )) {
            drawRect(
                color = secondaryAccent.copy(alpha = 0.82f * landProgress),
                topLeft = Offset(nx - nodeHalf, ny - nodeHalf),
                size = Size(nodeHalf * 2f, nodeHalf * 2f),
            )
        }
    }

    // Crisp cinema monitor metallic outer bezel
    drawPath(
        path = monPath,
        brush =
            Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.24f),
                0.5f to accent.copy(alpha = 0.26f),
                1.0f to Color.White.copy(alpha = 0.10f),
                start = monRect.topLeft,
                end = monRect.bottomRight,
            ),
        style = Stroke(width = 1.2f * density),
    )

    // Sleek V2 overlay track strip directly beneath the 16:9 monitor
    val stripTop = monRect.bottom + 7f * density
    val stripCorner = CornerRadius(5f * density)

    // Subtle luminous drop-guide beam connecting the SVG badge in monitor down to V2 clip
    val guideX = monRect.right - monW * 0.22f
    val guideTopY = monRect.top + monH * 0.62f
    drawLine(
        brush =
            Brush.verticalGradient(
                0.0f to accent.copy(alpha = 0.0f),
                0.5f to accent.copy(alpha = 0.42f),
                1.0f to secondaryAccent.copy(alpha = 0.72f),
                startY = guideTopY,
                endY = stripTop + 2f * density,
            ),
        start = Offset(guideX, guideTopY),
        end = Offset(guideX, stripTop + 2f * density),
        strokeWidth = 1.1f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density, 3f * density)),
    )
    drawRoundRect(
        color = Color(0xFF141214),
        topLeft = Offset(monRect.left, stripTop),
        size = Size(monW, v2StripH),
        cornerRadius = stripCorner,
    )
    drawRoundRect(
        color = Color.White.copy(alpha = 0.08f),
        topLeft = Offset(monRect.left, stripTop),
        size = Size(monW, v2StripH),
        cornerRadius = stripCorner,
        style = Stroke(width = 0.8f * density),
    )

    // V2 left indicator pip
    drawRoundRect(
        color = accent.copy(alpha = 0.90f),
        topLeft = Offset(monRect.left + 4f * density, stripTop + v2StripH * 0.22f),
        size = Size(3f * density, v2StripH * 0.56f),
        cornerRadius = CornerRadius(2f * density),
    )

    // Glowing landed V2 SVG overlay clip block synced with monitor badge
    val clipLeft = monRect.left + monW * 0.44f
    val clipW = monW * 0.44f
    val clipPadY = 2.5f * density
    val clipH = (v2StripH - clipPadY * 2f).coerceAtLeast(4f)
    val v2Glow = 0.65f + 0.35f * sin(shimmer * TWO_PI)
    drawRoundRect(
        brush =
            Brush.horizontalGradient(
                0.0f to accent.copy(alpha = 0.28f + 0.12f * v2Glow),
                1.0f to secondaryAccent.copy(alpha = 0.24f + 0.10f * v2Glow),
                startX = clipLeft,
                endX = clipLeft + clipW,
            ),
        topLeft = Offset(clipLeft, stripTop + clipPadY),
        size = Size(clipW, clipH),
        cornerRadius = CornerRadius(4f * density),
    )
    drawRoundRect(
        color = accent.copy(alpha = 0.70f + 0.25f * v2Glow),
        topLeft = Offset(clipLeft, stripTop + clipPadY),
        size = Size(clipW, clipH),
        cornerRadius = CornerRadius(4f * density),
        style = Stroke(width = 1.05f * density),
    )

    // Mini scrubbed playhead needle crossing the V2 strip
    val miniPlayX = monRect.left + monW * (0.50f + 0.34f * sin((primary - 0.38f) * TWO_PI))
    drawLine(
        color = Color(0xFFFFF3D1).copy(alpha = 0.90f),
        start = Offset(miniPlayX, stripTop - 2f * density),
        end = Offset(miniPlayX, stripTop + v2StripH + 2f * density),
        strokeWidth = 1.5f * density,
        cap = StrokeCap.Round,
    )
    val nodeGlowR = (unit * 0.03f).coerceAtLeast(1f)
    drawCircle(color = accent.copy(alpha = 0.45f), radius = nodeGlowR, center = Offset(miniPlayX, stripTop))
}

// ---------------------------------------------------------------------------
// 9. CUSTOM_PIPELINE — 4-Node Bezier Agent Flow Graph + Luminous Energy Packets
// ---------------------------------------------------------------------------

private fun DrawScope.drawCustomPipelineStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.21f)

    // Futuristic blueprint micro dot-matrix
    val step = (unit * 0.11f).coerceAtLeast(12f * density)
    var gy = step * 0.6f
    while (gy < h) {
        var gx = step * 0.6f
        while (gx < w) {
            drawCircle(color = Color.White.copy(alpha = 0.055f), radius = 0.9f * density, center = Offset(gx, gy))
            gx += step
        }
        gy += step
    }

    // 4-Node diamond agent flow topology: Input -> Agent A / Agent B -> Output
    val nInput = Offset(w * 0.16f, h * 0.50f)
    val nAgentA = Offset(w * 0.50f, h * 0.27f)
    val nAgentB = Offset(w * 0.50f, h * 0.73f)
    val nOutput = Offset(w * 0.84f, h * 0.50f)
    val nodeR = (unit * 0.12f).coerceIn(13f * density, 24f * density)

    // Faint vertical sync dashed link between parallel agents A & B
    drawLine(
        color = Color.White.copy(alpha = 0.12f),
        start = Offset(nAgentA.x, nAgentA.y + nodeR * 1.15f),
        end = Offset(nAgentB.x, nAgentB.y - nodeR * 1.15f),
        strokeWidth = 1.0f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density, 4f * density)),
    )

    // Helper for smooth horizontal-tangent S-curve Bezier edges + travelling comet energy packets
    fun drawFlowEdge(
        from: Offset,
        to: Offset,
        packetPhase: Float,
        c1: Color,
        c2: Color,
    ) {
        val p0 = Offset(from.x + nodeR, from.y)
        val p3 = Offset(to.x - nodeR, to.y)
        val midX = (p0.x + p3.x) * 0.5f
        val ctrl1 = Offset(lerpF(p0.x, midX, 0.96f), p0.y)
        val ctrl2 = Offset(lerpF(p3.x, midX, 0.96f), p3.y)

        val edge = scratch.pathA
        edge.reset()
        edge.moveTo(p0.x, p0.y)
        edge.cubicTo(ctrl1.x, ctrl1.y, ctrl2.x, ctrl2.y, p3.x, p3.y)

        // Soft pipe aura
        drawPath(
            path = edge,
            brush = Brush.linearGradient(0f to c1.copy(alpha = 0.18f), 1f to c2.copy(alpha = 0.18f), start = p0, end = p3),
            style = Stroke(width = 6.0f * density, cap = StrokeCap.Round),
        )
        // Crisp conduit wire
        drawPath(
            path = edge,
            brush = Brush.linearGradient(0f to c1.copy(alpha = 0.62f), 1f to c2.copy(alpha = 0.62f), start = p0, end = p3),
            style = Stroke(width = 1.55f * density, cap = StrokeCap.Round),
        )

        // Luminous energy packet travelling smoothly along Bezier curve with comet tail
        val t = packetPhase % 1f
        val head = evalCubicBezier(p0, ctrl1, ctrl2, p3, t)
        val packetColor = mixColor(c1, c2, t)

        // Trailing comet tail dots
        for (stepIdx in 6 downTo 1) {
            val tt = (t - stepIdx * 0.026f).coerceIn(0f, 1f)
            val tailPt = evalCubicBezier(p0, ctrl1, ctrl2, p3, tt)
            val tailFrac = 1f - stepIdx / 7f
            drawCircle(
                color = packetColor.copy(alpha = 0.45f * tailFrac),
                radius = (2.8f * tailFrac + 0.6f) * density,
                center = tailPt,
            )
        }

        // Radiant packet bloom & hot white core
        val packetGlowR = (10f * density).coerceAtLeast(1f)
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to Color(0xFFFFFDF5).copy(alpha = 0.95f),
                    0.35f to packetColor.copy(alpha = 0.65f),
                    1.0f to Color.Transparent,
                    center = head,
                    radius = packetGlowR,
                ),
            radius = packetGlowR,
            center = head,
        )
        drawCircle(color = Color.White, radius = 2.4f * density, center = head)
    }

    // Staggered phase offsets create continuous Input -> Agents -> Output flow wave
    val pEdge1 = (primary * 2f) % 1f
    val pEdge2 = (primary * 2f + 0.22f) % 1f
    val pEdge3 = (primary * 2f + 0.52f) % 1f
    val pEdge4 = (primary * 2f + 0.74f) % 1f

    drawFlowEdge(nInput, nAgentA, pEdge1, accent, secondaryAccent)
    drawFlowEdge(nInput, nAgentB, pEdge2, accent, HearthColors.video)
    drawFlowEdge(nAgentA, nOutput, pEdge3, secondaryAccent, Color(0xFFFFF1B8))
    drawFlowEdge(nAgentB, nOutput, pEdge4, HearthColors.video, secondaryAccent)

    // Draw the 4 glowing studio agent nodes
    fun drawAgentNode(
        center: Offset,
        tint: Color,
        pulseBias: Float,
        iconType: Int,
        hasLeftPort: Boolean,
        hasRightPort: Boolean,
    ) {
        val pulse = 0.5f + 0.5f * sin(shimmer * TWO_PI + pulseBias)
        val haloR = (nodeR * (2.05f + 0.22f * pulse)).coerceAtLeast(1f)

        // Outer ambient halo
        drawCircle(
            brush =
                Brush.radialGradient(
                    0.0f to tint.copy(alpha = 0.34f + 0.10f * pulse),
                    0.55f to tint.copy(alpha = 0.10f),
                    1.0f to Color.Transparent,
                    center = center,
                    radius = haloR,
                ),
            radius = haloR,
            center = center,
        )

        // Outer fine orbital ring
        drawCircle(
            color = tint.copy(alpha = 0.26f + 0.18f * pulse),
            radius = nodeR * 1.26f,
            center = center,
            style =
                Stroke(
                    width = 0.9f * density,
                    pathEffect =
                        if (iconType == 1 || iconType == 2) {
                            PathEffect.dashPathEffect(floatArrayOf(4f * density, 3.5f * density), phase = drift * 28f * density)
                        } else {
                            null
                        },
                ),
        )

        // Obsidian glass node body
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to Color(0xFF211C22),
                    1.0f to Color(0xFF100D12),
                    start = Offset(center.x - nodeR, center.y - nodeR),
                    end = Offset(center.x + nodeR, center.y + nodeR),
                ),
            radius = nodeR,
            center = center,
        )

        // Glowing border ring
        drawCircle(
            brush =
                Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.85f),
                    0.45f to tint.copy(alpha = 0.95f),
                    1.0f to tint.copy(alpha = 0.50f),
                    start = Offset(center.x - nodeR, center.y - nodeR),
                    end = Offset(center.x + nodeR, center.y + nodeR),
                ),
            radius = nodeR,
            center = center,
            style = Stroke(width = 1.6f * density),
        )

        // Connection port sockets
        val portR = 2.4f * density
        if (hasLeftPort) {
            drawCircle(color = tint, radius = portR, center = Offset(center.x - nodeR, center.y))
        }
        if (hasRightPort) {
            drawCircle(color = Color(0xFFFFF8E7), radius = portR, center = Offset(center.x + nodeR, center.y))
        }

        // Crisp pure-vector micro icon inside each node
        val icR = nodeR * 0.44f
        val icStroke = Stroke(width = 1.45f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (iconType) {
            0 -> {
                // Input: crisp arrow-right media glyph
                drawLine(Color.White, Offset(center.x - icR * 0.85f, center.y), Offset(center.x + icR * 0.75f, center.y), 1.5f * density, StrokeCap.Round)
                val arrow = scratch.pathC
                arrow.reset()
                arrow.moveTo(center.x + icR * 0.15f, center.y - icR * 0.65f)
                arrow.lineTo(center.x + icR * 0.85f, center.y)
                arrow.lineTo(center.x + icR * 0.15f, center.y + icR * 0.65f)
                drawPath(arrow, color = Color.White, style = icStroke)
            }
            1 -> {
                // Agent A: luminous 4-point AI spark
                drawSparkleStar(center = center, radius = icR * 1.15f, color = Color(0xFFFFFDF7), alpha = 0.96f, scratchPath = scratch.pathC)
            }
            2 -> {
                // Agent B: dual overlapping vector lens circles
                drawCircle(color = Color.White.copy(alpha = 0.90f), radius = icR * 0.62f, center = Offset(center.x - icR * 0.30f, center.y), style = icStroke)
                drawCircle(color = tint.copy(alpha = 0.95f), radius = icR * 0.62f, center = Offset(center.x + icR * 0.30f, center.y), style = icStroke)
            }
            else -> {
                // Output: crisp diamond burst / check mark
                val outPath = scratch.pathC
                outPath.reset()
                outPath.moveTo(center.x - icR * 0.72f, center.y + icR * 0.05f)
                outPath.lineTo(center.x - icR * 0.18f, center.y + icR * 0.60f)
                outPath.lineTo(center.x + icR * 0.82f, center.y - icR * 0.56f)
                drawPath(outPath, color = Color(0xFFFFF8E1), style = icStroke)
            }
        }
    }

    drawAgentNode(nInput, accent, 0.0f, iconType = 0, hasLeftPort = false, hasRightPort = true)
    drawAgentNode(nAgentA, secondaryAccent, 1.5f, iconType = 1, hasLeftPort = true, hasRightPort = true)
    drawAgentNode(nAgentB, HearthColors.video, 3.1f, iconType = 2, hasLeftPort = true, hasRightPort = true)
    drawAgentNode(nOutput, Color(0xFFF5C451), 4.6f, iconType = 3, hasLeftPort = true, hasRightPort = false)
}

// ---------------------------------------------------------------------------
// 10. LAYER_EXPLODE — Isometric 4-Layer Breathing Stack + Alpha Dots + Laser Alignment Rays
// ---------------------------------------------------------------------------

private fun DrawScope.drawLayerExplodeStage(
    accent: Color,
    secondaryAccent: Color,
    primary: Float,
    drift: Float,
    shimmer: Float,
    scratch: ArtworkScratch,
) {
    val w = size.width
    val h = size.height
    val unit = min(w, h)
    val cx = w * 0.50f

    drawStageBackdrop(accent, secondaryAccent, drift, glowStrength = 0.22f)
    drawDraftingGrid(step = (unit * 0.105f).coerceAtLeast(10f), minorAlpha = 0.025f, majorAlpha = 0.055f)

    // Smooth vertical breathing explosion curve:
    // At static reduced-motion hero pose (primary = 0.42f), breatheRaw ≈ 0.938 -> near peak exploded view!
    val breatheRaw = 0.5f - 0.5f * cos(primary * TWO_PI)
    val explode = lerpF(0.32f, 1.0f, smoothStep(0f, 1f, breatheRaw))
    val floatY = sin(drift * TWO_PI) * unit * 0.014f
    val stackCenterY = h * 0.525f + floatY

    // Responsive isometric artboard geometry (4:3 editorial canvas proportion)
    val isoH = min(w * 0.34f * 0.42f, h * 0.180f).coerceAtLeast(4f)
    val isoW = min(isoH / 0.42f, w * 0.34f).coerceAtLeast(8f)
    val ax = isoW * 0.58f
    val ay = isoH * 0.56f
    val bx = isoW * 0.42f
    val by = isoH * 0.44f

    val maxGap = (h * 0.142f).coerceAtLeast(3.5f)
    val gap = maxGap * explode

    fun layerY(layerIndex: Int): Float = stackCenterY + (layerIndex - 1.5f) * gap

    fun isoPt(u: Float, v: Float, yCenter: Float): Offset =
        Offset(cx + u * ax - v * bx, yCenter + u * ay + v * by)

    fun lerpPt(a: Offset, b: Offset, t: Float): Offset =
        Offset(lerpF(a.x, b.x, t), lerpF(a.y, b.y, t))

    fun buildRoundedIsoQuad(
        target: Path,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        yCenter: Float,
        cornerFrac: Float = 0.14f,
    ) {
        val p0 = isoPt(u0, v0, yCenter)
        val p1 = isoPt(u1, v0, yCenter)
        val p2 = isoPt(u1, v1, yCenter)
        val p3 = isoPt(u0, v1, yCenter)
        val c = cornerFrac.coerceIn(0.02f, 0.42f)
        val s0 = lerpPt(p0, p3, c)
        val e0 = lerpPt(p0, p1, c)
        val s1 = lerpPt(p1, p0, c)
        val e1 = lerpPt(p1, p2, c)
        val s2 = lerpPt(p2, p1, c)
        val e2 = lerpPt(p2, p3, c)
        val s3 = lerpPt(p3, p2, c)
        val e3 = lerpPt(p3, p0, c)

        target.reset()
        target.moveTo(s0.x, s0.y)
        target.quadraticTo(p0.x, p0.y, e0.x, e0.y)
        target.lineTo(s1.x, s1.y)
        target.quadraticTo(p1.x, p1.y, e1.x, e1.y)
        target.lineTo(s2.x, s2.y)
        target.quadraticTo(p2.x, p2.y, e2.x, e2.y)
        target.lineTo(s3.x, s3.y)
        target.quadraticTo(p3.x, p3.y, e3.x, e3.y)
        target.close()
    }

    // Subtle ground ambient shadow & laser stage halo beneath Layer 4
    val baseY = layerY(3) + isoH * 0.42f
    val floorGlowR = (isoW * 1.18f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to accent.copy(alpha = 0.18f),
                0.55f to secondaryAccent.copy(alpha = 0.06f),
                1.0f to Color.Transparent,
                center = Offset(cx, baseY),
                radius = floorGlowR,
            ),
        radius = floorGlowR,
        center = Offset(cx, baseY),
    )

    val topY = layerY(0)
    val botY = layerY(3)
    val rayPad = (isoH * 0.36f).coerceAtLeast(4f)
    val laserDash = PathEffect.dashPathEffect(floatArrayOf(3.5f * density, 3.5f * density), phase = -shimmer * 28f * density)

    fun drawLaserRay(u: Float, v: Float, rayTint: Color, alphaScale: Float, phaseShift: Float) {
        val topPt = isoPt(u, v, topY)
        val botPt = isoPt(u, v, botY)
        val start = Offset(topPt.x, topPt.y - rayPad)
        val end = Offset(botPt.x, botPt.y + rayPad * 0.7f)
        val beamBrush =
            Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.16f to rayTint.copy(alpha = 0.62f * alphaScale),
                0.52f to Color.White.copy(alpha = 0.72f * alphaScale),
                0.86f to secondaryAccent.copy(alpha = 0.56f * alphaScale),
                1.00f to Color.Transparent,
                startY = start.y,
                endY = end.y,
            )
        // Soft luminous laser aura
        drawLine(
            brush = beamBrush,
            start = start,
            end = end,
            strokeWidth = 3.0f * density,
            cap = StrokeCap.Round,
            alpha = 0.42f,
        )
        // Precision dashed alignment core
        drawLine(
            brush = beamBrush,
            start = start,
            end = end,
            strokeWidth = 0.95f * density,
            cap = StrokeCap.Round,
            pathEffect = laserDash,
        )
        // Ascending alignment photon pulse riding along the laser rail
        val pulseT = (1f - ((shimmer + phaseShift) % 1f))
        val pulseY = lerpF(topPt.y, botPt.y, pulseT)
        val pulseAlpha = sin(pulseT * PI.toFloat()).pow(0.75f) * 0.85f * alphaScale
        if (pulseAlpha > 0.05f) {
            drawCircle(
                color = rayTint.copy(alpha = pulseAlpha * 0.45f),
                radius = 3.8f * density,
                center = Offset(topPt.x, pulseY),
            )
            drawCircle(
                color = Color(0xFFFFFDF8).copy(alpha = pulseAlpha),
                radius = 1.45f * density,
                center = Offset(topPt.x, pulseY),
            )
        }
    }

    // Back & side vertical laser alignment rays drawn behind the translucent stack
    drawLaserRay(-0.92f, -0.92f, accent, alphaScale = 0.68f, phaseShift = 0.00f)
    drawLaserRay(-0.92f, 0.92f, secondaryAccent, alphaScale = 0.78f, phaseShift = 0.28f)
    drawLaserRay(0.92f, -0.92f, secondaryAccent, alphaScale = 0.78f, phaseShift = 0.56f)

    // Helper for glowing alpha transparency checker dots projected onto any layer plane
    val compactThumb = isoW < 34f * density
    val dotCols = if (compactThumb) 4 else 7
    val dotRows = if (compactThumb) 3 else 5
    val alphaDotR = (isoW * 0.0155f).coerceIn(0.65f * density, 1.50f * density)

    fun drawAlphaCheckerDots(yCenter: Float, layerPhase: Float, tint: Color, baseAlpha: Float) {
        for (row in 0 until dotRows) {
            val v = lerpF(-0.78f, 0.78f, row.toFloat() / (dotRows - 1).coerceAtLeast(1).toFloat())
            for (col in 0 until dotCols) {
                if ((row + col) % 2 != 0) continue
                val u = lerpF(-0.80f, 0.80f, col.toFloat() / (dotCols - 1).coerceAtLeast(1).toFloat())
                val pt = isoPt(u, v, yCenter)
                val edgeWeight = max(abs(u), abs(v)).coerceIn(0f, 1f)
                val twinkle = 0.62f + 0.38f * sin(shimmer * TWO_PI + (u + v) * 2.1f + layerPhase)
                val alpha = (baseAlpha * (0.55f + 0.65f * edgeWeight) * twinkle).coerceIn(0f, 0.85f)
                val dotColor = mixColor(Color.White, tint, edgeWeight * 0.65f)
                drawCircle(
                    color = dotColor.copy(alpha = alpha),
                    radius = alphaDotR,
                    center = pt,
                )
            }
        }
    }

    val warmGold = Color(0xFFFFD584)
    val rimThick = (1.65f * density).coerceAtMost(isoH * 0.14f)

    // Draw 4 translucent design layers bottom-to-top (3 -> 2 -> 1 -> 0) for accurate 3D occlusion
    for (idx in 3 downTo 0) {
        val y = layerY(idx)
        val layerTint =
            when (idx) {
                0 -> accent
                1 -> mixColor(accent, secondaryAccent, 0.45f)
                2 -> secondaryAccent
                else -> mixColor(secondaryAccent, Color(0xFF4E8CFF), 0.55f)
            }

        // Subtle cast shadow floating just underneath each layer
        val shadowOffset = (gap * 0.26f).coerceIn(1.5f * density, 7f * density)
        buildRoundedIsoQuad(scratch.pathB, -0.98f, -0.98f, 0.98f, 0.98f, y + shadowOffset, cornerFrac = 0.15f)
        drawPath(scratch.pathB, color = Color.Black.copy(alpha = if (idx == 3) 0.34f else 0.24f))

        // 3D acrylic bottom bevel thickness rim
        buildRoundedIsoQuad(scratch.pathB, -1f, -1f, 1f, 1f, y + rimThick, cornerFrac = 0.14f)
        drawPath(
            path = scratch.pathB,
            color = layerTint.copy(alpha = 0.24f),
            style = Stroke(width = 1.25f * density, join = StrokeJoin.Round),
        )

        // Primary layer card boundary
        val cardPath = scratch.clipPath
        buildRoundedIsoQuad(cardPath, -1f, -1f, 1f, 1f, y, cornerFrac = 0.14f)

        val pTop = isoPt(-1f, -1f, y)
        val pBot = isoPt(1f, 1f, y)

        // Translucent frosted glass plate fill
        val plateAlphaTop = if (idx == 3) 0.86f else 0.56f
        val plateAlphaBot = if (idx == 3) 0.90f else 0.42f
        drawPath(
            path = cardPath,
            brush =
                Brush.linearGradient(
                    0.00f to mixColor(Color(0xFF1A1624), layerTint, 0.22f).copy(alpha = plateAlphaTop),
                    0.55f to Color(0xFF13111B).copy(alpha = (plateAlphaTop + plateAlphaBot) * 0.5f),
                    1.00f to Color(0xFF0B0A11).copy(alpha = plateAlphaBot),
                    start = pTop,
                    end = pBot,
                ),
        )

        clipPath(cardPath) {
            when (idx) {
                3 -> {
                    // Layer 4 (Bottom): Reconstructed Landscape + Perspective Coordinate Grid Backdrop
                    // Soft twilight sky wash across back half of isometric canvas
                    buildRoundedIsoQuad(scratch.pathA, -1.0f, -1.0f, 1.0f, 0.25f, y, cornerFrac = 0.04f)
                    drawPath(
                        path = scratch.pathA,
                        brush =
                            Brush.linearGradient(
                                0.0f to accent.copy(alpha = 0.24f),
                                0.65f to secondaryAccent.copy(alpha = 0.20f),
                                1.0f to Color.Transparent,
                                start = isoPt(-0.8f, -1.0f, y),
                                end = isoPt(0.4f, 0.3f, y),
                            ),
                    )

                    // Subtle isometric reconstruction grid lines
                    val gridSteps = if (compactThumb) 3 else 5
                    val gridStroke = 0.65f * density
                    for (g in 1 until gridSteps) {
                        val t = lerpF(-0.92f, 0.92f, g.toFloat() / gridSteps.toFloat())
                        drawLine(
                            color = secondaryAccent.copy(alpha = 0.18f),
                            start = isoPt(t, -0.96f, y),
                            end = isoPt(t, 0.96f, y),
                            strokeWidth = gridStroke,
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.10f),
                            start = isoPt(-0.96f, t, y),
                            end = isoPt(0.96f, t, y),
                            strokeWidth = gridStroke,
                        )
                    }

                    // Rising sun glow on reconstructed horizon
                    val sunPt = isoPt(0.44f, -0.46f, y)
                    val sunR = (isoW * 0.16f).coerceAtLeast(2.5f)
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                0.0f to warmGold.copy(alpha = 0.85f),
                                0.45f to accent.copy(alpha = 0.36f),
                                1.0f to Color.Transparent,
                                center = sunPt,
                                radius = sunR * 2.1f,
                            ),
                        radius = sunR * 2.1f,
                        center = sunPt,
                    )
                    drawCircle(color = Color(0xFFFFF4CC).copy(alpha = 0.90f), radius = sunR * 0.48f, center = sunPt)

                    // Reconstructed isometric mountain silhouette ridges
                    val mtn = scratch.pathA
                    mtn.reset()
                    val m0 = isoPt(-1.02f, 0.38f, y)
                    val m1 = isoPt(-0.56f, -0.26f, y)
                    val m2 = isoPt(-0.18f, 0.08f, y)
                    val m3 = isoPt(0.24f, -0.34f, y)
                    val m4 = isoPt(0.68f, 0.04f, y)
                    val m5 = isoPt(1.02f, -0.10f, y)
                    val m6 = isoPt(1.02f, 1.04f, y)
                    val m7 = isoPt(-1.02f, 1.04f, y)
                    mtn.moveTo(m0.x, m0.y)
                    mtn.lineTo(m1.x, m1.y)
                    mtn.lineTo(m2.x, m2.y)
                    mtn.lineTo(m3.x, m3.y)
                    mtn.lineTo(m4.x, m4.y)
                    mtn.lineTo(m5.x, m5.y)
                    mtn.lineTo(m6.x, m6.y)
                    mtn.lineTo(m7.x, m7.y)
                    mtn.close()
                    drawPath(
                        path = mtn,
                        brush =
                            Brush.linearGradient(
                                0.0f to mixColor(Color(0xFF1F2740), secondaryAccent, 0.34f).copy(alpha = 0.88f),
                                1.0f to Color(0xFF0E1322).copy(alpha = 0.94f),
                                start = isoPt(0f, -0.35f, y),
                                end = isoPt(0f, 1.0f, y),
                            ),
                    )
                    // Luminous ridge crest hairline
                    val crest = scratch.pathB
                    crest.reset()
                    crest.moveTo(m0.x, m0.y)
                    crest.lineTo(m1.x, m1.y)
                    crest.lineTo(m2.x, m2.y)
                    crest.lineTo(m3.x, m3.y)
                    crest.lineTo(m4.x, m4.y)
                    crest.lineTo(m5.x, m5.y)
                    drawPath(
                        path = crest,
                        brush =
                            Brush.linearGradient(
                                0.0f to secondaryAccent.copy(alpha = 0.72f),
                                0.55f to warmGold.copy(alpha = 0.78f),
                                1.0f to accent.copy(alpha = 0.65f),
                                start = m0,
                                end = m5,
                            ),
                        style = Stroke(width = 1.15f * density, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawAlphaCheckerDots(y, layerPhase = 0.0f, tint = secondaryAccent, baseAlpha = 0.20f)
                }

                2 -> {
                    // Layer 3 (Mid-Lower): Soft Optical Bokeh Accent + Luminous Light Ribbon
                    drawAlphaCheckerDots(y, layerPhase = 1.6f, tint = secondaryAccent, baseAlpha = 0.34f)

                    // Gentle diagonal ambient glow ribbon
                    val ribbon = scratch.pathA
                    ribbon.reset()
                    val r0 = isoPt(-0.95f, -0.15f, y)
                    val r1 = isoPt(0.95f, -0.70f, y)
                    val r2 = isoPt(0.95f, -0.20f, y)
                    val r3 = isoPt(-0.95f, 0.35f, y)
                    ribbon.moveTo(r0.x, r0.y)
                    ribbon.lineTo(r1.x, r1.y)
                    ribbon.lineTo(r2.x, r2.y)
                    ribbon.lineTo(r3.x, r3.y)
                    ribbon.close()
                    drawPath(
                        path = ribbon,
                        brush =
                            Brush.linearGradient(
                                0.0f to Color.Transparent,
                                0.5f to secondaryAccent.copy(alpha = 0.16f),
                                1.0f to Color.Transparent,
                                start = r0,
                                end = r2,
                            ),
                    )

                    // 5 parallax optical bokeh orbs projected across Layer 3
                    val orbSpecs =
                        arrayOf(
                            floatArrayOf(-0.48f, -0.26f, 0.22f, 0.0f, 0.0f),
                            floatArrayOf(0.38f, -0.34f, 0.25f, 0.5f, 1.5f),
                            floatArrayOf(0.08f, 0.12f, 0.20f, 1.0f, 2.8f),
                            floatArrayOf(-0.34f, 0.44f, 0.17f, 0.35f, 4.1f),
                            floatArrayOf(0.56f, 0.32f, 0.18f, 0.85f, 5.2f),
                        )
                    for (spec in orbSpecs) {
                        val du = sin(drift * TWO_PI + spec[4]) * 0.08f
                        val dv = cos(primary * TWO_PI + spec[4]) * 0.08f
                        val center = isoPt(spec[0] + du, spec[1] + dv, y)
                        val orbR = (isoW * spec[2]).coerceAtLeast(2.5f)
                        val orbColor =
                            when {
                                spec[3] < 0.45f -> accent
                                spec[3] < 0.80f -> secondaryAccent
                                else -> warmGold
                            }
                        drawCircle(
                            brush =
                                Brush.radialGradient(
                                    0.00f to orbColor.copy(alpha = 0.34f),
                                    0.62f to orbColor.copy(alpha = 0.24f),
                                    0.82f to orbColor.copy(alpha = 0.55f),
                                    1.00f to Color.Transparent,
                                    center = center,
                                    radius = orbR,
                                ),
                            radius = orbR,
                            center = center,
                        )
                    }
                    if (!compactThumb) {
                        val sp1 = isoPt(-0.18f, -0.42f, y)
                        val sp2 = isoPt(0.46f, 0.06f, y)
                        drawSparkleStar(sp1, isoW * 0.055f, warmGold, 0.78f, scratch.pathC)
                        drawSparkleStar(sp2, isoW * 0.045f, Color.White, 0.72f, scratch.pathC)
                    }
                }

                1 -> {
                    // Layer 2 (Mid-Upper): Projected Editorial Typography Bars
                    drawAlphaCheckerDots(y, layerPhase = 3.1f, tint = accent, baseAlpha = 0.36f)

                    // Left vertical accent rule
                    buildRoundedIsoQuad(scratch.pathA, -0.74f, -0.52f, -0.66f, 0.56f, y, cornerFrac = 0.30f)
                    drawPath(
                        path = scratch.pathA,
                        brush =
                            Brush.linearGradient(
                                0.0f to secondaryAccent.copy(alpha = 0.95f),
                                1.0f to accent.copy(alpha = 0.95f),
                                start = isoPt(-0.70f, -0.52f, y),
                                end = isoPt(-0.70f, 0.56f, y),
                            ),
                    )

                    // Kicker pill tag bar
                    buildRoundedIsoQuad(scratch.pathA, -0.54f, -0.52f, -0.02f, -0.34f, y, cornerFrac = 0.36f)
                    drawPath(scratch.pathA, color = secondaryAccent.copy(alpha = 0.78f))

                    // Primary display headline bar with live metallic sheen
                    buildRoundedIsoQuad(scratch.pathA, -0.54f, -0.18f, 0.70f, 0.08f, y, cornerFrac = 0.28f)
                    val headlineShimmer = lerpF(-0.6f, 1.6f, shimmer)
                    drawPath(
                        path = scratch.pathA,
                        brush =
                            Brush.linearGradient(
                                0.00f to Color(0xFFF3ECF8).copy(alpha = 0.92f),
                                0.45f to Color.White,
                                0.65f to Color(0xFFFFF4D2).copy(alpha = 0.95f),
                                1.00f to Color(0xFFD8D0E4).copy(alpha = 0.88f),
                                start = isoPt(headlineShimmer - 0.6f, -0.2f, y),
                                end = isoPt(headlineShimmer + 0.6f, 0.2f, y),
                            ),
                    )

                    // Secondary body line bar
                    buildRoundedIsoQuad(scratch.pathA, -0.54f, 0.22f, 0.46f, 0.37f, y, cornerFrac = 0.32f)
                    drawPath(scratch.pathA, color = Color.White.copy(alpha = 0.56f))

                    // Short meta/caption bar
                    buildRoundedIsoQuad(scratch.pathA, -0.54f, 0.47f, 0.14f, 0.58f, y, cornerFrac = 0.34f)
                    drawPath(scratch.pathA, color = accent.copy(alpha = 0.74f))
                }

                else -> {
                    // Layer 1 (Top): Luminous Alpha Sheet + Vector Selection Bounds + Floating Vector Icon
                    drawAlphaCheckerDots(y, layerPhase = 4.7f, tint = accent, baseAlpha = 0.46f)

                    // Diagonal glass shimmer reflection across top transparent layer
                    val sheenU = lerpF(-1.4f, 1.4f, shimmer)
                    val shPath = scratch.pathA
                    shPath.reset()
                    val sh0 = isoPt(sheenU - 0.32f, -1.05f, y)
                    val sh1 = isoPt(sheenU + 0.18f, -1.05f, y)
                    val sh2 = isoPt(sheenU - 0.12f, 1.05f, y)
                    val sh3 = isoPt(sheenU - 0.62f, 1.05f, y)
                    shPath.moveTo(sh0.x, sh0.y)
                    shPath.lineTo(sh1.x, sh1.y)
                    shPath.lineTo(sh2.x, sh2.y)
                    shPath.lineTo(sh3.x, sh3.y)
                    shPath.close()
                    drawPath(
                        path = shPath,
                        brush =
                            Brush.linearGradient(
                                0.0f to Color.Transparent,
                                0.5f to Color.White.copy(alpha = 0.15f),
                                1.0f to Color.Transparent,
                                start = sh0,
                                end = sh1,
                            ),
                    )

                    // Dashed vector bounding box on Layer 1 surface
                    buildRoundedIsoQuad(scratch.pathB, -0.46f, -0.46f, 0.46f, 0.46f, y, cornerFrac = 0.08f)
                    drawPath(
                        path = scratch.pathB,
                        color = Color.White.copy(alpha = 0.42f),
                        style =
                            Stroke(
                                width = 0.95f * density,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density, 3f * density)),
                            ),
                    )

                    // 4 crisp vector corner anchor squares on Layer 1
                    val handleHalf = (1.85f * density).coerceAtMost(isoW * 0.055f)
                    for (hu in floatArrayOf(-0.46f, 0.46f)) {
                        for (hv in floatArrayOf(-0.46f, 0.46f)) {
                            val hp = isoPt(hu, hv, y)
                            drawRect(
                                color = Color(0xFF120F18),
                                topLeft = Offset(hp.x - handleHalf, hp.y - handleHalf),
                                size = Size(handleHalf * 2f, handleHalf * 2f),
                            )
                            drawRect(
                                color = Color.White.copy(alpha = 0.92f),
                                topLeft = Offset(hp.x - handleHalf, hp.y - handleHalf),
                                size = Size(handleHalf * 2f, handleHalf * 2f),
                                style = Stroke(width = 0.95f * density),
                            )
                        }
                    }

                    // Soft cast shadow directly beneath the hovering vector emblem
                    val iconShadowR = (isoW * 0.22f).coerceAtLeast(3f)
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                0.0f to Color.Black.copy(alpha = 0.44f),
                                1.0f to Color.Transparent,
                                center = Offset(cx, y),
                                radius = iconShadowR,
                            ),
                        radius = iconShadowR,
                        center = Offset(cx, y),
                    )
                }
            }
        }

        // Crisp glowing glass edge stroke around each isometric layer
        val borderAlpha = if (idx == 0) 0.88f else lerpF(0.62f, 0.46f, idx / 3f)
        drawPath(
            path = cardPath,
            brush =
                Brush.linearGradient(
                    0.00f to Color.White.copy(alpha = borderAlpha),
                    0.42f to layerTint.copy(alpha = borderAlpha),
                    0.82f to secondaryAccent.copy(alpha = borderAlpha * 0.72f),
                    1.00f to Color.White.copy(alpha = borderAlpha * 0.45f),
                    start = pTop,
                    end = pBot,
                ),
            style = Stroke(width = (if (idx == 0) 1.45f else 1.10f) * density, join = StrokeJoin.Round),
        )

        // Glowing corner laser alignment intersection pips on each layer
        val pipR = (1.55f * density).coerceAtMost(isoW * 0.045f)
        for (cu in floatArrayOf(-0.92f, 0.92f)) {
            for (cv in floatArrayOf(-0.92f, 0.92f)) {
                val cp = isoPt(cu, cv, y)
                drawCircle(color = layerTint.copy(alpha = 0.50f), radius = pipR * 1.9f, center = cp)
                drawCircle(color = Color.White.copy(alpha = 0.90f), radius = pipR * 0.72f, center = cp)
            }
        }
    }

    // Floating Vector Icon Emblem hovering cleanly above Layer 1 (top)
    val iconHover = isoH * (0.28f + 0.14f * explode) + sin(shimmer * TWO_PI) * unit * 0.014f
    val iconCenter = Offset(cx, topY - iconHover)
    val badgeR = (isoW * 0.22f).coerceIn(3.5f * density, 18f * density)

    // Ambient halo behind floating vector crest
    val haloR = (badgeR * 2.15f).coerceAtLeast(1f)
    drawCircle(
        brush =
            Brush.radialGradient(
                0.0f to accent.copy(alpha = 0.48f),
                0.48f to secondaryAccent.copy(alpha = 0.20f),
                1.0f to Color.Transparent,
                center = iconCenter,
                radius = haloR,
            ),
        radius = haloR,
        center = iconCenter,
    )

    // Faceted vector diamond emblem floating in 3D space
    val gem = scratch.pathA
    gem.reset()
    gem.moveTo(iconCenter.x, iconCenter.y - badgeR)
    gem.lineTo(iconCenter.x + badgeR * 0.92f, iconCenter.y)
    gem.lineTo(iconCenter.x, iconCenter.y + badgeR)
    gem.lineTo(iconCenter.x - badgeR * 0.92f, iconCenter.y)
    gem.close()

    drawPath(
        path = gem,
        brush =
            Brush.linearGradient(
                0.0f to Color(0xFFFFF6DC),
                0.35f to accent,
                1.0f to secondaryAccent,
                start = Offset(iconCenter.x - badgeR, iconCenter.y - badgeR),
                end = Offset(iconCenter.x + badgeR, iconCenter.y + badgeR),
            ),
    )
    drawPath(
        path = gem,
        color = Color.White.copy(alpha = 0.92f),
        style = Stroke(width = 1.25f * density, join = StrokeJoin.Round),
    )
    drawSparkleStar(
        center = iconCenter,
        radius = badgeR * 0.56f,
        color = Color(0xFFFFFDF8),
        alpha = 0.98f,
        scratchPath = scratch.pathC,
    )

    // Front vertical laser alignment ray drawn with subtle depth translucency over the stack
    drawLaserRay(0.92f, 0.92f, accent, alphaScale = 0.52f, phaseShift = 0.80f)

    // Minimalist architectural layer depth ticks along the right margin on larger banners
    if (w > 135f * density) {
        val railX = (cx + isoW + 14f * density).coerceAtMost(w - 18f * density)
        val tickW = 8f * density
        if (railX + tickW < w - 6f * density) {
            // Faint vertical scale bar connecting layer 0..3 ticks
            drawLine(
                color = Color.White.copy(alpha = 0.14f),
                start = Offset(railX + tickW, topY),
                end = Offset(railX + tickW, botY),
                strokeWidth = 0.85f * density,
            )
            for (idx in 0..3) {
                val ty = layerY(idx)
                val pipColor =
                    when (idx) {
                        0 -> accent
                        1 -> mixColor(accent, secondaryAccent, 0.5f)
                        2 -> secondaryAccent
                        else -> Color(0xFF4E8CFF)
                    }
                val pulse = 0.65f + 0.35f * sin(shimmer * TWO_PI + idx * 1.1f)
                drawLine(
                    color = pipColor.copy(alpha = 0.58f * pulse),
                    start = Offset(railX, ty),
                    end = Offset(railX + tickW, ty),
                    strokeWidth = 1.1f * density,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = pipColor.copy(alpha = 0.95f),
                    radius = 2.1f * density,
                    center = Offset(railX + tickW, ty),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Pure Math Utilities (Allocation-Free)
// ---------------------------------------------------------------------------

private fun lerpF(start: Float, end: Float, t: Float): Float = start + (end - start) * t

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun mixColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = lerpF(a.red, b.red, f),
        green = lerpF(a.green, b.green, f),
        blue = lerpF(a.blue, b.blue, f),
        alpha = lerpF(a.alpha, b.alpha, f),
    )
}

private fun evalCubicBezier(p0: Offset, c1: Offset, c2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val uu = u * u
    val tt = t * t
    val uuu = uu * u
    val ttt = tt * t
    val x = uuu * p0.x + 3f * uu * t * c1.x + 3f * u * tt * c2.x + ttt * p3.x
    val y = uuu * p0.y + 3f * uu * t * c1.y + 3f * u * tt * c2.y + ttt * p3.y
    return Offset(x, y)
}
