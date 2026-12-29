package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val colorRanges = setOf("reds", "yellows", "greens", "cyans", "blues", "magentas")
private val masterKeys = setOf("hue", "saturation", "lightness", "colorize")

internal data class PhotoHueSaturation(
    val hue: Float,
    val saturation: Float,
    val lightness: Float,
    val colorize: Boolean,
)

internal fun photoHueHasColorRanges(params: JsonObject): Boolean = colorRanges.any {
    params[it] != null && params[it] !is JsonNull
}

/** Only master controls are represented; do not interpret unvalidated per-color settings. */
internal fun photoHueSaturationValues(params: JsonObject): PhotoHueSaturation? {
    if (photoHueHasColorRanges(params)) return null
    fun number(value: JsonElement?, default: Float, low: Double, high: Double): Float? {
        if (value == null || value is JsonNull) return default
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(low, high)?.toFloat()
    }
    val rawColorize = params["colorize"]
    val colorize =
        if (rawColorize == null || rawColorize is JsonNull) false
        else {
            val primitive = rawColorize as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    return PhotoHueSaturation(
        number(params["hue"], 0f, if (colorize) 0.0 else -180.0, if (colorize) 360.0 else 180.0)
            ?: return null,
        number(
            params["saturation"],
            if (colorize) 25f else 0f,
            if (colorize) 0.0 else -100.0,
            100.0,
        ) ?: return null,
        number(params["lightness"], 0f, -100.0, 100.0) ?: return null,
        colorize,
    )
}

/** Only known master fields and known neutral values are safe to discard as a no-op. */
fun photoHueSaturationIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { it !in masterKeys }) return false
    return photoHueSaturationValues(params)?.let {
        !it.colorize && it.hue == 0f && it.saturation == 0f && it.lightness == 0f
    } == true
}

/** Retain other master values, targets and unsupported native range objects exactly. */
internal fun photoHueSaturationUpdate(
    params: JsonObject,
    hue: Int? = null,
    saturation: Int? = null,
    lightness: Int? = null,
    colorize: Boolean? = null,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    hue?.let { put("hue", it.coerceIn(-180, 360)) }
    saturation?.let { put("saturation", it.coerceIn(-100, 100)) }
    lightness?.let { put("lightness", it.coerceIn(-100, 100)) }
    colorize?.let { put("colorize", it) }
}

private fun parseHslMaster(params: JsonObject): PhotoHueSaturation? {
    fun number(value: JsonElement?, default: Float, low: Double, high: Double): Float? {
        if (value == null || value is JsonNull) return default
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(low, high)?.toFloat()
    }
    val rawColorize = params["colorize"]
    val colorize =
        if (rawColorize == null || rawColorize is JsonNull) false
        else {
            val primitive = rawColorize as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    return PhotoHueSaturation(
        number(params["hue"], 0f, if (colorize) 0.0 else -180.0, if (colorize) 360.0 else 180.0) ?: return null,
        number(params["saturation"], if (colorize) 25f else 0f, if (colorize) 0.0 else -100.0, 100.0) ?: return null,
        number(params["lightness"], 0f, -100.0, 100.0) ?: return null,
        colorize,
    )
}

private data class HslRangeTuple(val hue: Float, val saturation: Float, val lightness: Float)

private fun parseHslRange(params: JsonObject, key: String): HslRangeTuple? {
    val raw = params[key]
    if (raw == null || raw is JsonNull) return HslRangeTuple(0f, 0f, 0f)
    val obj = raw as? JsonObject ?: return null
    fun num(field: String, lo: Double, hi: Double): Float? {
        val v = obj[field]
        if (v == null || v is JsonNull) return 0f
        val p = v as? JsonPrimitive ?: return null
        if (p.isString) return null
        return p.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(lo, hi)?.toFloat()
    }
    return HslRangeTuple(
        num("hue", -180.0, 180.0) ?: return null,
        num("saturation", -100.0, 100.0) ?: return null,
        num("lightness", -100.0, 100.0) ?: return null,
    )
}

private fun updateHslRange(
    params: JsonObject,
    rangeKey: String,
    hue: Int,
    saturation: Int,
    lightness: Int,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> if (key != rangeKey) put(key, value) }
    val existing = params[rangeKey] as? JsonObject
    val hasCustomBounds = existing?.get("range") != null && existing["range"] !is JsonNull
    if (hue != 0 || saturation != 0 || lightness != 0 || hasCustomBounds) {
        put(
            rangeKey,
            buildJsonObject {
                existing?.forEach { (k, v) -> if (k !in setOf("hue", "saturation", "lightness")) put(k, v) }
                put("hue", hue.coerceIn(-180, 180))
                put("saturation", saturation.coerceIn(-100, 100))
                put("lightness", lightness.coerceIn(-100, 100))
            },
        )
    }
}

private fun resetAllHsl(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> if (key !in colorRanges && key !in masterKeys) put(key, value) }
    put("hue", 0)
    put("saturation", 0)
    put("lightness", 0)
    put("colorize", false)
}

/** Full HSL Color Mixer (Master + Reds/Yellows/Greens/Cyans/Blues/Magentas) backed by PhotoCraft Rust. */
@Composable
internal fun PhotoCraftHueSaturation(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.hueSaturation"
    val master = parseHslMaster(params)
    var activeBand by rememberSaveable(state.projectId) { mutableStateOf("master") }
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))

    val bands = listOf(
        "master" to state.text("Master", "الكل", "全部"),
        "reds" to state.text("Reds", "أحمر", "红"),
        "yellows" to state.text("Yellows", "أصفر", "黄"),
        "greens" to state.text("Greens", "أخضر", "绿"),
        "cyans" to state.text("Cyans", "سماوي", "青"),
        "blues" to state.text("Blues", "أزرق", "蓝"),
        "magentas" to state.text("Magentas", "أرجواني", "洋红"),
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (master == null) {
            Text(
                state.text(
                    "These values are invalid. Reset them to continue.",
                    "القيم غير صالحة. أعد ضبطها للمتابعة.",
                    "这些值无效，请重置后继续。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            HearthButton(
                state.text("Reset", "إعادة الضبط", "重置"),
                { update(resetAllHsl(params)) },
                enabled = enabled,
                compact = true,
                variant = HearthButtonVariant.Quiet,
            )
            return@Column
        }

        // Color band selector strip
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            bands.forEach { (key, label) ->
                val edited = if (key == "master") {
                    master.colorize || master.hue != 0f || master.saturation != 0f || master.lightness != 0f
                } else {
                    parseHslRange(params, key)?.let { it.hue != 0f || it.saturation != 0f || it.lightness != 0f } == true
                }
                HearthChoiceChip(
                    if (edited && activeBand != key) "$label ·" else label,
                    activeBand == key,
                    { activeBand = key },
                    enabled = enabled,
                )
            }
        }

        if (activeBand == "master") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Colorize", "تلوين", "着色"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    master.colorize,
                    { update(photoHueSaturationUpdate(params, colorize = it)) },
                    enabled = enabled,
                )
            }
            HearthRulerSlider(
                master.hue,
                { update(photoHueSaturationUpdate(params, hue = it.roundToInt())) },
                state.text("Hue", "درجة اللون", "色相"),
                "${master.hue.roundToInt()}°",
                range = (if (master.colorize) 0f else -180f)..(if (master.colorize) 360f else 180f),
                step = 1f,
                enabled = enabled,
            )
            HearthRulerSlider(
                master.saturation,
                { update(photoHueSaturationUpdate(params, saturation = it.roundToInt())) },
                state.text("Saturation", "التشبّع", "饱和度"),
                "${master.saturation.roundToInt()}",
                range = (if (master.colorize) 0f else -100f)..100f,
                step = 1f,
                enabled = enabled,
            )
            HearthRulerSlider(
                master.lightness,
                { update(photoHueSaturationUpdate(params, lightness = it.roundToInt())) },
                state.text("Lightness", "الإضاءة", "明度"),
                "${master.lightness.roundToInt()}",
                range = -100f..100f,
                step = 1f,
                enabled = enabled,
            )
            if (master.colorize && master.saturation == 0f) {
                Text(
                    state.text(
                        "At zero saturation, Colorize produces grayscale.",
                        "عند انعدام التشبّع ينتج التلوين صورة رمادية.",
                        "着色饱和度为零时会产生灰度图。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
        } else {
            val rangeVals = parseHslRange(params, activeBand)
            if (rangeVals == null) {
                Text(
                    state.text(
                        "This color range has custom values. Review it in Exact parameters.",
                        "لهذا النطاق اللوني قيم مخصصة. راجعها في المعاملات الدقيقة.",
                        "此颜色范围包含自定义参数，请在精确参数中查看。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.ember,
                )
            } else {
                HearthRulerSlider(
                    rangeVals.hue,
                    { update(updateHslRange(params, activeBand, it.roundToInt(), rangeVals.saturation.roundToInt(), rangeVals.lightness.roundToInt())) },
                    state.text("Hue", "درجة اللون", "色相"),
                    "${rangeVals.hue.roundToInt()}°",
                    range = -180f..180f,
                    step = 1f,
                    enabled = enabled,
                )
                HearthRulerSlider(
                    rangeVals.saturation,
                    { update(updateHslRange(params, activeBand, rangeVals.hue.roundToInt(), it.roundToInt(), rangeVals.lightness.roundToInt())) },
                    state.text("Saturation", "التشبّع", "饱和度"),
                    "${rangeVals.saturation.roundToInt()}",
                    range = -100f..100f,
                    step = 1f,
                    enabled = enabled,
                )
                HearthRulerSlider(
                    rangeVals.lightness,
                    { update(updateHslRange(params, activeBand, rangeVals.hue.roundToInt(), rangeVals.saturation.roundToInt(), it.roundToInt())) },
                    state.text("Lightness", "الإضاءة", "明度"),
                    "${rangeVals.lightness.roundToInt()}",
                    range = -100f..100f,
                    step = 1f,
                    enabled = enabled,
                )
            }
        }

        HearthButton(
            state.text("Reset HSL", "إعادة ضبط HSL", "重置 HSL"),
            { update(resetAllHsl(params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
