package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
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

private val selectiveRanges =
    listOf(
        "reds",
        "yellows",
        "greens",
        "cyans",
        "blues",
        "magentas",
        "whites",
        "neutrals",
        "blacks",
    )
private val selectiveChannels = listOf("cyan", "magenta", "yellow", "black")
private val selectiveKeys =
    selectiveRanges.toSet() + selectiveChannels + setOf("method", "relative", "colors")

internal data class PhotoSelectiveColor(val relative: Boolean, val rows: List<List<Float>>)

/** Resolve PhotoCraft's per-range arrays followed by its selected-range flat-field overrides. */
internal fun photoSelectiveColorValues(params: JsonObject): PhotoSelectiveColor? {
    fun string(key: String): String? {
        val value = params[key] ?: return null
        if (value is JsonNull) return null
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    fun number(value: JsonElement): Float? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(-100.0, 100.0)?.toFloat()
    }
    val rawMethod = params["method"]
    if (rawMethod != null && rawMethod !is JsonNull && string("method") == null) return null
    val method = string("method") ?: "relative"
    if (method !in setOf("relative", "absolute")) return null
    val rawRelative = params["relative"]
    val relative =
        if (rawRelative == null || rawRelative is JsonNull) method == "relative"
        else {
            val primitive = rawRelative as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    val rows = selectiveRanges.map { key ->
        val raw = params[key]
        if (raw == null || raw is JsonNull) MutableList(4) { 0f }
        else {
            val array = raw as? JsonArray ?: return null
            if (array.size != 4) return null
            array.map { number(it) ?: return null }.toMutableList()
        }
    }
    val rawColors = params["colors"]
    if (rawColors != null && rawColors !is JsonNull && string("colors") == null) return null
    val colors = string("colors")
    if (colors != null && colors !in selectiveRanges) return null
    if (colors == null && selectiveChannels.any { params[it] != null && params[it] !is JsonNull })
        return null
    if (colors != null) {
        val row = rows[selectiveRanges.indexOf(colors)]
        selectiveChannels.forEachIndexed { index, key ->
            val raw = params[key]
            if (raw != null && raw !is JsonNull) row[index] = number(raw) ?: return null
        }
    }
    return PhotoSelectiveColor(relative, rows)
}

/** Unknown data or a malformed range is never discarded as neutral. */
fun photoSelectiveColorIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { it !in selectiveKeys }) return false
    return photoSelectiveColorValues(params)?.rows?.all { row -> row.all { it == 0f } } == true
}

/** Retain both forms without defeating the native flat-field override for its chosen range. */
internal fun photoSelectiveColorUpdate(
    params: JsonObject,
    range: String,
    channel: Int,
    value: Int,
): JsonObject? {
    if (range !in selectiveRanges || channel !in 0..3 || photoSelectiveColorValues(params) == null)
        return null
    val selected = (params["colors"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return buildJsonObject {
        params.forEach { (key, item) -> put(key, item) }
        if (selected == range) put(selectiveChannels[channel], value.coerceIn(-100, 100))
        else {
            val row: MutableList<JsonElement> =
                (params[range] as? JsonArray)?.toMutableList()
                    ?: MutableList(4) { JsonPrimitive(0) }
            row[channel] = JsonPrimitive(value.coerceIn(-100, 100))
            put(range, JsonArray(row))
        }
    }
}

internal fun photoSelectiveColorMethod(params: JsonObject, relative: Boolean): JsonObject? {
    if (photoSelectiveColorValues(params) == null) return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        put("method", if (relative) "relative" else "absolute")
        if (params["relative"] != null && params["relative"] !is JsonNull) put("relative", relative)
    }
}

internal fun photoSelectiveColorReset(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> if (key !in selectiveKeys) put(key, value) }
    put("method", "relative")
}

@Composable
internal fun PhotoCraftSelectiveColor(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.selectiveColor"
    val current = photoSelectiveColorValues(params)
    var range by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    val labels =
        listOf(
            state.text("Reds", "الأحمر", "红色"),
            state.text("Yellows", "الأصفر", "黄色"),
            state.text("Greens", "الأخضر", "绿色"),
            state.text("Cyans", "السماوي", "青色"),
            state.text("Blues", "الأزرق", "蓝色"),
            state.text("Magentas", "الأرجواني", "品红"),
            state.text("Whites", "الأبيض", "白色"),
            state.text("Neutrals", "المحايد", "中性色"),
            state.text("Blacks", "الأسود", "黑色"),
        )
    val channels =
        listOf(
            state.text("Cyan", "سماوي", "青色"),
            state.text("Magenta", "أرجواني", "品红"),
            state.text("Yellow", "أصفر", "黄色"),
            state.text("Black", "أسود", "黑色"),
        )
    fun update(next: JsonObject?) {
        if (next != null) onAction(CraftAction.Parameters(id, next.toString()))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(
                state.text(
                    "These color ranges are invalid. Reset them or use Exact parameters.",
                    "نطاقات الألوان غير صالحة. أعد ضبطها أو استخدم المعاملات الدقيقة.",
                    "这些颜色范围无效，请重置或使用精确参数。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    HearthChoiceChip(label, range == index, { range = index }, enabled = enabled)
                }
            }
            channels.forEachIndexed { index, label ->
                HearthRulerSlider(
                    current.rows[range][index],
                    { value ->
                        update(
                            photoSelectiveColorUpdate(
                                params,
                                selectiveRanges[range],
                                index,
                                value.roundToInt(),
                            )
                        )
                    },
                    label,
                    current.rows[range][index].toString(),
                    range = -100f..100f,
                    step = 1f,
                    enabled = enabled,
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthChoiceChip(
                    state.text("Relative", "نسبي", "相对"),
                    current.relative,
                    { update(photoSelectiveColorMethod(params, true)) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Absolute", "مطلق", "绝对"),
                    !current.relative,
                    { update(photoSelectiveColorMethod(params, false)) },
                    enabled = enabled,
                )
            }
        }
        HearthButton(
            state.text("Reset all ranges", "إعادة ضبط كل النطاقات", "重置所有范围"),
            { update(photoSelectiveColorReset(params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
