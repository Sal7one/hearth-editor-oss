package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthMotion
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthMotionSpec
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val balanceTones = listOf("shadows", "midtones", "highlights")
private val balanceKeys = balanceTones.toSet() + "preserveLuminosity"

internal data class PhotoColorBalance(val tones: List<List<Float>>, val preserveLuminosity: Boolean)

/** PhotoCraft reads each tone as exactly three finite numbers; missing/null means all zero. */
internal fun photoColorBalanceValues(params: JsonObject): PhotoColorBalance? {
    fun tone(raw: JsonElement?): List<Float>? {
        if (raw == null || raw is JsonNull) return listOf(0f, 0f, 0f)
        val array = raw as? JsonArray ?: return null
        if (array.size != 3) return null
        return array.map { element ->
            val primitive = element as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(-100.0, 100.0)?.toFloat()
                ?: return null
        }
    }
    val rawPreserve = params["preserveLuminosity"]
    val preserve =
        if (rawPreserve == null || rawPreserve is JsonNull) true
        else {
            val primitive = rawPreserve as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    val tones = balanceTones.map { tone(params[it]) ?: return null }
    return PhotoColorBalance(tones, preserve)
}

/** Unknown native fields and invalid arrays cannot be discarded as a neutral edit. */
fun photoColorBalanceIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { it !in balanceKeys }) return false
    return photoColorBalanceValues(params)?.tones?.all { range -> range.all { it == 0f } } == true
}

/** Change one native vector component without rewriting other ranges or targeting. */
internal fun photoColorBalanceUpdate(
    params: JsonObject,
    tone: String,
    component: Int,
    amount: Int,
): JsonObject? {
    if (tone !in balanceTones || component !in 0..2 || photoColorBalanceValues(params) == null)
        return null
    val previous: MutableList<JsonElement> =
        (params[tone] as? JsonArray)?.toMutableList() ?: MutableList(3) { JsonPrimitive(0) }
    previous[component] = JsonPrimitive(amount.coerceIn(-100, 100))
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put(tone, JsonArray(previous))
    }
}

internal fun photoColorBalancePreserve(params: JsonObject, enabled: Boolean): JsonObject =
    buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("preserveLuminosity", enabled)
    }

internal fun photoColorBalanceReset(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    balanceTones.forEach { put(it, JsonArray(List(3) { JsonPrimitive(0) })) }
    put("preserveLuminosity", true)
}

private data class ColorBalancePreset(
    val id: String,
    val en: String,
    val ar: String,
    val zh: String,
    val shadows: List<Int>,
    val midtones: List<Int>,
    val highlights: List<Int>,
)

private val colorBalancePresets = listOf(
    ColorBalancePreset("teal_orange", "Teal & Orange", "تيل وبرتقالي", "青橙电影", listOf(-22, 4, 18), listOf(6, 0, -4), listOf(18, 6, -16)),
    ColorBalancePreset("sunset", "Warm Sunset", "غروب دافئ", "暖阳日落", listOf(8, -4, -12), listOf(16, 4, -14), listOf(24, 10, -20)),
    ColorBalancePreset("cool_film", "Cool Film", "فيلم بارد", "冷调胶片", listOf(-14, 6, 16), listOf(-6, 2, 10), listOf(-4, 4, 12)),
    ColorBalancePreset("emerald", "Emerald", "زمردي", "祖母绿", listOf(-18, 16, 6), listOf(-4, 8, -4), listOf(10, 4, -10)),
)

private fun toneShiftPreviewColor(baseGray: Float, vals: List<Float>): Color {
    val cr = (vals.getOrElse(0) { 0f } / 100f) * 0.34f
    val mg = (vals.getOrElse(1) { 0f } / 100f) * 0.34f
    val yb = (vals.getOrElse(2) { 0f } / 100f) * 0.34f
    val r = (baseGray + cr - mg * 0.35f - yb * 0.35f).coerceIn(0.05f, 0.96f)
    val g = (baseGray - cr * 0.35f + mg - yb * 0.25f).coerceIn(0.05f, 0.96f)
    val b = (baseGray - cr * 0.35f - mg * 0.35f + yb).coerceIn(0.05f, 0.96f)
    return Color(r, g, b, 1f)
}

private fun formatSignedBalance(v: Float): String {
    val iv = v.roundToInt()
    return if (iv > 0) "+$iv" else "$iv"
}

@Composable
private fun ColorBalanceAxisTrack(
    value: Float,
    leftColor: Color,
    rightColor: Color,
) {
    Canvas(
        Modifier.fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp)),
    ) {
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(leftColor, Color(0xFF484850), rightColor)),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        )
        val norm = ((value + 100f) / 200f).coerceIn(0f, 1f)
        val cx = norm * size.width
        drawCircle(HearthColors.background, 4.5.dp.toPx(), Offset(cx, size.height / 2f))
        drawCircle(HearthColors.textPrimary, 2.8.dp.toPx(), Offset(cx, size.height / 2f))
    }
}

@Composable
internal fun PhotoCraftColorBalance(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.colorBalance"
    val current = photoColorBalanceValues(params)
    var tone by rememberSaveable(state.projectId) { mutableIntStateOf(1) }
    val toneLabels =
        listOf(
            state.text("Shadows", "الظلال", "阴影"),
            state.text("Midtones", "الدرجات الوسطى", "中间调"),
            state.text("Highlights", "الإضاءات", "高光"),
        )
    val channelSpecs =
        listOf(
            Triple(state.text("Cyan – Red", "سماوي – أحمر", "青 – 红"), Color(0xFF22D3EE), Color(0xFFEF4444)),
            Triple(state.text("Magenta – Green", "أرجواني – أخضر", "品红 – 绿"), Color(0xFFE879F9), Color(0xFF22C55E)),
            Triple(state.text("Yellow – Blue", "أصفر – أزرق", "黄 – 蓝"), Color(0xFFFACC15), Color(0xFF3B82F6)),
        )
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))
    val fadeInSpec = hearthMotionSpec<Float>(HearthMotion.standardMillis)
    val fadeOutSpec = hearthMotionSpec<Float>(HearthMotion.quickMillis)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (current == null) {
            Text(
                state.text(
                    "These values are invalid. Reset them to continue.",
                    "القيم غير صالحة. أعد ضبطها للمتابعة.",
                    "这些值无效，请重置后继续。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            // Live 3-tone tint visualizer (Shadows / Midtones / Highlights)
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(HearthColors.surface2)
                    .border(1.dp, HearthColors.line.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val baseGrays = listOf(0.24f, 0.52f, 0.78f)
                toneLabels.forEachIndexed { idx, label ->
                    val vals = current.tones[idx]
                    val active = tone == idx
                    val modified = vals.any { abs(it) >= 1f }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(16.dp)
                                .clip(CircleShape)
                                .background(toneShiftPreviewColor(baseGrays[idx], vals))
                                .border(
                                    if (active) 2.dp else 1.dp,
                                    if (active) HearthColors.ember else HearthColors.line,
                                    CircleShape,
                                ),
                        )
                        Text(
                            if (modified) "$label ·" else label,
                            style = HearthType.caption,
                            color = if (active) HearthColors.ember else HearthColors.textSecondary,
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                toneLabels.forEachIndexed { index, label ->
                    val modified = current.tones[index].any { abs(it) >= 1f }
                    HearthChoiceChip(
                        if (modified && tone != index) "$label ·" else label,
                        tone == index,
                        { tone = index },
                        enabled = enabled,
                    )
                }
                colorBalancePresets.forEach { preset ->
                    HearthChoiceChip(
                        state.text(preset.en, preset.ar, preset.zh),
                        false,
                        {
                            update(
                                buildJsonObject {
                                    params.forEach { (k, v) -> put(k, v) }
                                    put("shadows", JsonArray(preset.shadows.map(::JsonPrimitive)))
                                    put("midtones", JsonArray(preset.midtones.map(::JsonPrimitive)))
                                    put("highlights", JsonArray(preset.highlights.map(::JsonPrimitive)))
                                },
                            )
                        },
                        enabled = enabled,
                    )
                }
            }
            AnimatedContent(
                targetState = tone,
                transitionSpec = { fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec) },
                label = "color balance tone",
            ) { activeTone ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    channelSpecs.forEachIndexed { index, (label, leftColor, rightColor) ->
                        val v = current.tones[activeTone][index]
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ColorBalanceAxisTrack(v, leftColor, rightColor)
                            HearthRulerSlider(
                                v,
                                { value ->
                                    photoColorBalanceUpdate(
                                            params,
                                            balanceTones[activeTone],
                                            index,
                                            value.roundToInt(),
                                        )
                                        ?.let(::update)
                                },
                                label,
                                formatSignedBalance(v),
                                range = -100f..100f,
                                step = 1f,
                                enabled = enabled,
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Preserve luminosity", "الحفاظ على الإضاءة", "保持明度"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    current.preserveLuminosity,
                    { update(photoColorBalancePreserve(params, it)) },
                    enabled = enabled,
                )
            }
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoColorBalanceReset(params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
