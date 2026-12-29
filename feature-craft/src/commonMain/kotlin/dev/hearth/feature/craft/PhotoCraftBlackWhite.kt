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
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val mixKeys = listOf("reds", "yellows", "greens", "cyans", "blues", "magentas")
private val mixDefaults = listOf(40f, 60f, 40f, 60f, 20f, 80f)

internal data class PhotoBlackWhite(val weights: List<Float>, val tint: Boolean)

/** Match PhotoCraft's accepted tint formats, including its alpha-ignored eight-digit form. */
private fun validBlackWhiteTint(value: JsonElement?): Boolean =
    when (value) {
        null,
        JsonNull -> true
        is JsonPrimitive ->
            if (!value.isString) false
            else {
                val hex = value.content.trimStart('#')
                hex.length in setOf(6, 8) &&
                    hex.take(6).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            }
        is JsonArray ->
            value.size >= 3 &&
                value.take(3).all {
                    it is JsonPrimitive && !it.isString && it.doubleOrNull?.isFinite() == true
                }
        else -> false
    }

/**
 * The default mix changes color, so neutral state is controlled by effect intensity, not weights.
 */
internal fun photoBlackWhiteValues(params: JsonObject): PhotoBlackWhite? {
    val weights = mixKeys.mapIndexed { i, key ->
        when (val raw = params[key]) {
            null,
            JsonNull -> mixDefaults[i]
            is JsonPrimitive ->
                if (raw.isString) return null
                else
                    raw.doubleOrNull?.takeIf { it.isFinite() }?.coerceIn(-200.0, 300.0)?.toFloat()
                        ?: return null
            else -> return null
        }
    }
    val tint =
        when (val raw = params["tint"]) {
            null,
            JsonNull -> false
            is JsonPrimitive -> if (raw.isString) return null else raw.booleanOrNull ?: return null
            else -> return null
        }
    if (!validBlackWhiteTint(params["tintColor"])) return null
    return PhotoBlackWhite(weights, tint)
}

internal fun photoBlackWhiteUpdate(
    params: JsonObject,
    weight: Pair<String, Int>? = null,
    tint: Boolean? = null,
    tintColor: String? = null,
    clearTintColor: Boolean = false,
): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> if (!(clearTintColor && key == "tintColor")) put(key, value) }
    weight?.takeIf { it.first in mixKeys }?.let { put(it.first, it.second.coerceIn(-200, 300)) }
    tint?.let { put("tint", it) }
    tintColor?.let { put("tintColor", it) }
}

internal fun photoBlackWhiteReset(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> if (key != "tintColor") put(key, value) }
    mixKeys.forEachIndexed { i, key -> put(key, mixDefaults[i].toInt()) }
    put("tint", false)
}

@Composable
internal fun PhotoCraftBlackWhite(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.blackWhite"
    val current = photoBlackWhiteValues(params)
    var channel by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    val labels =
        listOf(
            state.text("Reds", "الأحمر", "红色"),
            state.text("Yellows", "الأصفر", "黄色"),
            state.text("Greens", "الأخضر", "绿色"),
            state.text("Cyans", "السماوي", "青色"),
            state.text("Blues", "الأزرق", "蓝色"),
            state.text("Magentas", "الأرجواني", "品红"),
        )
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
            Text(
                state.text("Color mix", "مزج الألوان", "色彩混合"),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    HearthChoiceChip(
                        label,
                        channel == index,
                        { channel = index },
                        enabled = enabled,
                    )
                }
            }
            HearthRulerSlider(
                current.weights[channel],
                {
                    update(
                        photoBlackWhiteUpdate(params, weight = mixKeys[channel] to it.roundToInt())
                    )
                },
                labels[channel],
                current.weights[channel].toString(),
                range = -200f..300f,
                step = 1f,
                enabled = enabled,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Tint", "التلوين", "色调"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    current.tint,
                    { update(photoBlackWhiteUpdate(params, tint = it)) },
                    enabled = enabled,
                )
            }
            if (current.tint) {
                val color = (params["tintColor"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val options =
                    listOf(
                        state.text("Default", "افتراضي", "默认") to null,
                        state.text("Warm", "دافئ", "暖色") to "#e9bc94",
                        state.text("Cool", "بارد", "冷色") to "#b3cfff",
                    )
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    options.forEach { (label, choice) ->
                        val selected =
                            if (choice == null)
                                params["tintColor"] == null || params["tintColor"] is JsonNull
                            else color?.equals(choice, true) == true
                        HearthChoiceChip(
                            label,
                            selected,
                            {
                                update(
                                    photoBlackWhiteUpdate(
                                        params,
                                        tintColor = choice,
                                        clearTintColor = choice == null,
                                    )
                                )
                            },
                            enabled = enabled,
                        )
                    }
                }
            }
            if (
                (state.parameters["$id:intensity"]?.toIntOrNull() ?: craftDefaultIntensity(id)) == 0
            )
                Text(
                    state.text(
                        "Raise Intensity below to preview this mix.",
                        "ارفع الشدة أدناه لمعاينة هذا المزج.",
                        "提高下方强度以预览此混合。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoBlackWhiteReset(params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
