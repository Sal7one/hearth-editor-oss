package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.hearthTick
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private data class LevelField(
    val key: String,
    val default: Double,
    val min: Double,
    val max: Double,
    val step: Float,
)

private val levelFields =
    listOf(
        LevelField("inBlack", 0.0, 0.0, 253.0, 1f),
        LevelField("gamma", 1.0, 0.01, 9.99, 0.01f),
        LevelField("inWhite", 255.0, 2.0, 255.0, 1f),
        LevelField("outBlack", 0.0, 0.0, 255.0, 1f),
        LevelField("outWhite", 255.0, 0.0, 255.0, 1f),
    )
private val complexLevelKeys =
    setOf(
        "red",
        "green",
        "blue",
        "gray",
        "cyan",
        "magenta",
        "yellow",
        "black",
        "lightness",
        "a",
        "b",
        "eyedropper",
    )

internal fun photoLevelsHasComplexParameters(params: JsonObject): Boolean = complexLevelKeys.any {
    params[it] != null && params[it] !is JsonNull
}

/** Master-only display, with PhotoCraft's minimum two-level input white/black separation. */
internal fun photoLevelsValues(params: JsonObject): Map<String, Float>? {
    if (photoLevelsHasComplexParameters(params)) return null
    val values = linkedMapOf<String, Float>()
    for (field in levelFields) {
        val raw: JsonElement? = params[field.key]
        val number =
            if (raw == null || raw is JsonNull) field.default
            else {
                val primitive = raw as? JsonPrimitive ?: return null
                if (primitive.isString) return null
                primitive.doubleOrNull?.takeIf { it.isFinite() } ?: return null
            }
        values[field.key] = number.coerceIn(field.min, field.max).toFloat()
    }
    values["inWhite"] = maxOf(values.getValue("inWhite"), values.getValue("inBlack") + 2f)
    return values
}

/** Unknown, per-channel or eyedropper settings cannot be discarded as a no-op. */
fun photoLevelsIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { key -> levelFields.none { it.key == key } }) return false
    val values = photoLevelsValues(params) ?: return false
    return levelFields.all { values[it.key] == it.default.toFloat() }
}

internal fun photoLevelsUpdate(params: JsonObject, key: String, value: Double): JsonObject? {
    val field = levelFields.firstOrNull { it.key == key } ?: return null
    if (!value.isFinite() || photoLevelsValues(params) == null) return null
    return buildJsonObject {
        params.forEach { (name, existing) -> put(name, existing) }
        put(key, value.coerceIn(field.min, field.max))
    }
}

internal fun photoLevelsReset(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    levelFields.forEach { put(it.key, it.default) }
}

internal data class PhotoLevelsPreset(
    val id: String,
    val en: String,
    val ar: String,
    val zh: String,
    val inBlack: Int,
    val gamma: Double,
    val inWhite: Int,
    val outBlack: Int,
    val outWhite: Int,
)

internal val photoLevelsPresets: List<PhotoLevelsPreset> =
    listOf(
        PhotoLevelsPreset(
            id = "neutral",
            en = "Neutral",
            ar = "محايد",
            zh = "还原",
            inBlack = 0,
            gamma = 1.0,
            inWhite = 255,
            outBlack = 0,
            outWhite = 255,
        ),
        PhotoLevelsPreset(
            id = "auto_punch",
            en = "Auto Punch",
            ar = "تباين تلقائي",
            zh = "自动通透",
            inBlack = 14,
            gamma = 1.05,
            inWhite = 242,
            outBlack = 0,
            outWhite = 255,
        ),
        PhotoLevelsPreset(
            id = "deep_shadows",
            en = "Deep Shadows",
            ar = "ظلال عميقة",
            zh = "深邃阴影",
            inBlack = 26,
            gamma = 0.85,
            inWhite = 250,
            outBlack = 0,
            outWhite = 255,
        ),
        PhotoLevelsPreset(
            id = "bright_airy",
            en = "Bright Airy",
            ar = "مشرق ناعم",
            zh = "明亮通透",
            inBlack = 0,
            gamma = 1.25,
            inWhite = 238,
            outBlack = 8,
            outWhite = 255,
        ),
        PhotoLevelsPreset(
            id = "matte_lift",
            en = "Matte Lift",
            ar = "مطفأ ناعم",
            zh = "胶片哑光",
            inBlack = 8,
            gamma = 0.95,
            inWhite = 246,
            outBlack = 22,
            outWhite = 240,
        ),
        PhotoLevelsPreset(
            id = "high_contrast",
            en = "High Contrast",
            ar = "تباين عالٍ",
            zh = "高对比",
            inBlack = 24,
            gamma = 1.0,
            inWhite = 232,
            outBlack = 0,
            outWhite = 255,
        ),
    )

internal fun photoLevelsApplyPreset(params: JsonObject, preset: PhotoLevelsPreset): JsonObject? {
    val inBlack = preset.inBlack.toDouble().coerceIn(0.0, 253.0)
    val inWhite = preset.inWhite.toDouble().coerceIn(inBlack + 2.0, 255.0)
    val gamma = round(preset.gamma.coerceIn(0.01, 9.99) * 100.0) / 100.0
    val outBlack = preset.outBlack.toDouble().coerceIn(0.0, 255.0)
    val outWhite = preset.outWhite.toDouble().coerceIn(0.0, 255.0)
    var next = photoLevelsUpdate(params, "inBlack", inBlack) ?: return null
    next = photoLevelsUpdate(next, "gamma", gamma) ?: return null
    next = photoLevelsUpdate(next, "inWhite", inWhite) ?: return null
    next = photoLevelsUpdate(next, "outBlack", outBlack) ?: return null
    return photoLevelsUpdate(next, "outWhite", outWhite)
}

internal fun photoLevelsMatchesPreset(
    values: Map<String, Float>,
    preset: PhotoLevelsPreset,
): Boolean {
    return abs((values["inBlack"] ?: return false) - preset.inBlack.toFloat()) < 0.5f &&
        abs((values["gamma"] ?: return false) - preset.gamma.toFloat()) < 0.005f &&
        abs((values["inWhite"] ?: return false) - preset.inWhite.toFloat()) < 0.5f &&
        abs((values["outBlack"] ?: return false) - preset.outBlack.toFloat()) < 0.5f &&
        abs((values["outWhite"] ?: return false) - preset.outWhite.toFloat()) < 0.5f
}

private fun formatLevelValue(key: String, value: Float): String {
    if (key != "gamma") return value.roundToInt().toString()
    val hundredths = (value * 100f).roundToInt().coerceAtLeast(1)
    val whole = hundredths / 100
    val frac = (hundredths % 100).toString().padStart(2, '0')
    return "$whole.$frac"
}

private fun photoLevelsApplyAll(
    params: JsonObject,
    inBlack: Double,
    gamma: Double,
    inWhite: Double,
    outBlack: Double,
    outWhite: Double,
): JsonObject = buildJsonObject {
    params.forEach { (k, v) -> put(k, v) }
    val b = inBlack.coerceIn(0.0, 253.0)
    val w = inWhite.coerceIn(b + 2.0, 255.0)
    put("inBlack", round(b))
    put("gamma", round(gamma.coerceIn(0.01, 9.99) * 100.0) / 100.0)
    put("inWhite", round(w))
    put("outBlack", round(outBlack.coerceIn(0.0, 255.0)))
    put("outWhite", round(outWhite.coerceIn(0.0, 255.0)))
}

/** Interactive tonal ramp + live Levels response curve with draggable Black / Gamma / White stops. */
@Composable
private fun LevelsToneBar(
    inBlack: Float,
    gamma: Float,
    inWhite: Float,
    outBlack: Float,
    outWhite: Float,
    enabled: Boolean,
    onDragChange: (Double, Double, Double) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val latestInBlack by rememberUpdatedState(inBlack)
    val latestGamma by rememberUpdatedState(gamma)
    val latestInWhite by rememberUpdatedState(inWhite)
    val latestOnChange by rememberUpdatedState(onDragChange)

    // Gamma handle visual position in [inBlack/255, inWhite/255]: gamma=1.0 sits at 0.50
    fun gammaToFrac(g: Float): Float {
        // Maps g in [0.25 .. 4.0] smoothly to [0.10 .. 0.90] with 1.0 -> 0.50 (higher gamma moves left -> brighter midtones)
        val logVal = (ln(g.coerceIn(0.2f, 5.0f).toDouble()) / ln(4.0)).toFloat()
        return (0.5f - logVal * 0.40f).coerceIn(0.08f, 0.92f)
    }

    fun fracToGamma(f: Float): Double {
        val logVal = ((0.5f - f.coerceIn(0.08f, 0.92f)) / 0.40f).toDouble()
        return (4.0.pow(logVal)).coerceIn(0.15, 4.5)
    }

    Box(
        Modifier.fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HearthColors.surface2)
            .border(1.dp, HearthColors.line.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pad = 14.dp.toPx()
                    val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
                    val tapNorm = ((down.position.x - pad) / usableW).coerceIn(0f, 1f)
                    val bNorm = latestInBlack / 255f
                    val wNorm = latestInWhite / 255f
                    val gNorm = bNorm + (wNorm - bNorm) * gammaToFrac(latestGamma)
                    val dB = abs(tapNorm - bNorm)
                    val dG = abs(tapNorm - gNorm)
                    val dW = abs(tapNorm - wNorm)
                    val activeHandle = when {
                        dB <= dG && dB <= dW -> 0
                        dW <= dG -> 2
                        else -> 1
                    }
                    haptic.hearthTick()
                    down.consume()

                    fun applyAt(px: Float) {
                        val n = ((px - pad) / usableW).coerceIn(0f, 1f)
                        when (activeHandle) {
                            0 -> {
                                val nextB = (n * 255f).coerceIn(0f, latestInWhite - 2f).toDouble()
                                latestOnChange(nextB, latestGamma.toDouble(), latestInWhite.toDouble())
                            }
                            2 -> {
                                val nextW = (n * 255f).coerceIn(latestInBlack + 2f, 255f).toDouble()
                                latestOnChange(latestInBlack.toDouble(), latestGamma.toDouble(), nextW)
                            }
                            else -> {
                                val span = (wNorm - bNorm).coerceAtLeast(0.04f)
                                val localF = ((n - bNorm) / span).coerceIn(0.08f, 0.92f)
                                val nextG = fracToGamma(localF)
                                latestOnChange(latestInBlack.toDouble(), nextG, latestInWhite.toDouble())
                            }
                        }
                    }

                    applyAt(down.position.x)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) {
                            ch.consume()
                            break
                        }
                        applyAt(ch.position.x)
                        ch.consume()
                    }
                }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val w = size.width
            val curveH = size.height * 0.58f
            val barTop = curveH + 6.dp.toPx()
            val barH = 8.dp.toPx()

            // Subtle tonal grid lines
            for (i in 1..3) {
                val x = w * (i / 4f)
                drawLine(HearthColors.line.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, curveH), 1.dp.toPx())
            }
            // Diagonal neutral reference line
            drawLine(
                HearthColors.textTertiary.copy(alpha = 0.28f),
                Offset(0f, curveH),
                Offset(w, 0f),
                1.dp.toPx(),
            )

            // Live Levels transfer curve
            val bN = (inBlack / 255f).coerceIn(0f, 0.99f)
            val wN = (inWhite / 255f).coerceIn(bN + 0.008f, 1f)
            val oBN = (outBlack / 255f).coerceIn(0f, 1f)
            val oWN = (outWhite / 255f).coerceIn(0f, 1f)
            val invG = (1.0 / gamma.coerceIn(0.05f, 9.99f).toDouble()).toFloat()
            val path = Path()
            val samples = 48
            for (i in 0..samples) {
                val xNorm = i.toFloat() / samples
                val clamped = ((xNorm - bN) / (wN - bN)).coerceIn(0f, 1f)
                val curved = clamped.toDouble().pow(invG.toDouble()).toFloat()
                val yNorm = (oBN + curved * (oWN - oBN)).coerceIn(0f, 1f)
                val px = xNorm * w
                val py = curveH * (1f - yNorm)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, HearthColors.ember, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))

            // Tonal black-to-white ramp bar
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(Color(0xFF0B0B0D), Color(0xFF808088), Color(0xFFF6F6F8))),
                topLeft = Offset(0f, barTop),
                size = Size(w, barH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )

            // Draggable Black / Gamma / White triangle handles
            fun drawHandle(xNorm: Float, fill: Color, stroke: Color) {
                val cx = xNorm.coerceIn(0f, 1f) * w
                val tipY = barTop + barH - 1.dp.toPx()
                val baseY = size.height
                val half = 5.5.dp.toPx()
                val tri = Path().apply {
                    moveTo(cx, tipY)
                    lineTo(cx + half, baseY)
                    lineTo(cx - half, baseY)
                    close()
                }
                drawPath(tri, fill)
                drawPath(tri, stroke, style = Stroke(1.3.dp.toPx()))
            }

            val gNorm = bN + (wN - bN) * gammaToFrac(gamma)
            drawHandle(bN, Color(0xFF141418), HearthColors.textPrimary)
            drawHandle(gNorm, HearthColors.ember, HearthColors.textPrimary)
            drawHandle(wN, Color(0xFFF5F5F7), HearthColors.ember)
        }
    }
}

/** Composite levels preview; per-channel and eyedropper state remains in Exact parameters. */
@Composable
internal fun PhotoCraftLevels(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.levels"
    val current = photoLevelsValues(params)
    val complex = photoLevelsHasComplexParameters(params)
    var page by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    val pages = listOf(state.text("Input", "الإدخال", "输入"), state.text("Output", "الإخراج", "输出"))
    val labels =
        mapOf(
            "inBlack" to state.text("Black point", "نقطة الأسود", "黑场"),
            "gamma" to state.text("Gamma", "غاما", "伽马"),
            "inWhite" to state.text("White point", "نقطة الأبيض", "白场"),
            "outBlack" to state.text("Output black", "أسود الناتج", "输出黑场"),
            "outWhite" to state.text("Output white", "أبيض الناتج", "输出白场"),
        )
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))
    val fadeInSpec = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val fadeOutSpec = hearthMotionSpec<Float>(HearthMotion.quickMillis)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            complex ->
                Text(
                    state.text(
                        "Channel and eyedropper settings are preserved. Review them in Exact parameters.",
                        "إعدادات القنوات والقطّارة باقية. راجعها في المعاملات الدقيقة.",
                        "已保留通道与吸管设置，请在精确参数中查看。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            current == null ->
                Text(
                    state.text(
                        "These values are invalid. Reset them to continue.",
                        "القيم غير صالحة. أعد ضبطها للمتابعة.",
                        "这些值无效，请重置后继续。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            else -> {
                LevelsToneBar(
                    inBlack = current.getValue("inBlack"),
                    gamma = current.getValue("gamma"),
                    inWhite = current.getValue("inWhite"),
                    outBlack = current.getValue("outBlack"),
                    outWhite = current.getValue("outWhite"),
                    enabled = enabled,
                    onDragChange = { b, g, w ->
                        update(
                            photoLevelsApplyAll(
                                params,
                                inBlack = b,
                                gamma = g,
                                inWhite = w,
                                outBlack = current.getValue("outBlack").toDouble(),
                                outWhite = current.getValue("outWhite").toDouble(),
                            ),
                        )
                    },
                )
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    photoLevelsPresets.forEach { preset ->
                        val active = photoLevelsMatchesPreset(current, preset)
                        HearthChoiceChip(
                            state.text(preset.en, preset.ar, preset.zh),
                            active,
                            { photoLevelsApplyPreset(params, preset)?.let(::update) },
                            modifier = Modifier.hearthTag("photo_levels_preset_${preset.id}"),
                            enabled = enabled,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    pages.forEachIndexed { index, label ->
                        HearthChoiceChip(label, page == index, { page = index }, enabled = enabled)
                    }
                }
                AnimatedContent(
                    targetState = page,
                    transitionSpec = { fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec) },
                    label = "levels page",
                ) { activePage ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        (if (activePage == 0) levelFields.take(3) else levelFields.drop(3)).forEach { field ->
                            val amount = current.getValue(field.key)
                            HearthRulerSlider(
                                amount,
                                { value ->
                                    val rounded = round(value.toDouble() * 100.0) / 100.0
                                    val bounded =
                                        if (field.key == "inWhite")
                                            maxOf(rounded, current.getValue("inBlack") + 2.0)
                                        else rounded
                                    photoLevelsUpdate(params, field.key, bounded)?.let(::update)
                                },
                                labels.getValue(field.key),
                                formatLevelValue(field.key, amount),
                                range = field.min.toFloat()..field.max.toFloat(),
                                step = field.step,
                                enabled = enabled,
                            )
                        }
                    }
                }
            }
        }
        if (!complex)
            HearthButton(
                state.text("Reset", "إعادة الضبط", "重置"),
                { update(photoLevelsReset(params)) },
                enabled = enabled,
                compact = true,
                variant = HearthButtonVariant.Quiet,
            )
    }
}
