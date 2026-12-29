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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val lookupIds =
    setOf(
        "none",
        "warm",
        "cool",
        "tealOrange",
        "bleachBypass",
        "fadedFilm",
        "dayForNight",
        "monoContrast",
        "crossProcess",
    )
private val lookupKeys = setOf("lut", "interpolation", "dither")

internal data class PhotoColorLookup(val id: String, val interpolation: String, val dither: Boolean)

/** Native file/data inputs take precedence over built-ins; never silently hide or replace them. */
internal fun photoLookupHasExternalSource(params: JsonObject): Boolean =
    listOf("file", "fileName", "data", "tetrahedral").any {
        params[it] != null && params[it] !is JsonNull
    }

internal fun photoLookupValues(params: JsonObject): PhotoColorLookup? {
    if (photoLookupHasExternalSource(params)) return null
    fun string(key: String, default: String): String? {
        val raw = params[key] ?: return default
        if (raw is JsonNull) return default
        return (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    val lut = string("lut", "none")?.ifEmpty { "none" } ?: return null
    if (lut !in lookupIds) return null
    val interpolation = string("interpolation", "trilinear") ?: return null
    if (interpolation !in setOf("trilinear", "tetrahedral")) return null
    val rawDither = params["dither"]
    val dither =
        if (rawDither == null || rawDither is JsonNull) false
        else {
            val primitive = rawDither as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            primitive.booleanOrNull ?: return null
        }
    return PhotoColorLookup(lut, interpolation, dither)
}

/** With no LUT PhotoCraft applies no lookup; unknown/external params must not be discarded. */
fun photoLookupIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { it !in lookupKeys }) return false
    return photoLookupValues(params)?.id == "none"
}

internal fun photoLookupUpdate(
    params: JsonObject,
    lut: String? = null,
    interpolation: String? = null,
    dither: Boolean? = null,
): JsonObject? {
    if (
        photoLookupValues(params) == null ||
            (lut != null && lut !in lookupIds) ||
            (interpolation != null && interpolation !in setOf("trilinear", "tetrahedral"))
    )
        return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        lut?.let { put("lut", it) }
        interpolation?.let { put("interpolation", it) }
        dither?.let { put("dither", it) }
    }
}

@Composable
internal fun PhotoCraftColorLookup(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.colorLookup"
    val current = photoLookupValues(params)
    val external = photoLookupHasExternalSource(params)
    val looks =
        listOf(
            "none" to state.text("None", "بلا", "无"),
            "warm" to state.text("Warm", "دافئ", "暖色"),
            "cool" to state.text("Cool", "بارد", "冷色"),
            "tealOrange" to state.text("Teal & orange", "سماوي وبرتقالي", "青橙"),
            "bleachBypass" to state.text("Bleach bypass", "تجاوز التبييض", "漂白旁路"),
            "fadedFilm" to state.text("Faded film", "فيلم باهت", "褪色胶片"),
            "dayForNight" to state.text("Day for night", "نهار إلى ليل", "日景变夜景"),
            "monoContrast" to state.text("Mono contrast", "أحادي متباين", "单色对比"),
            "crossProcess" to state.text("Cross process", "معالجة متقاطعة", "交叉冲印"),
        )
    fun update(next: JsonObject?) {
        if (next != null) onAction(CraftAction.Parameters(id, next.toString()))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(
                if (external)
                    state.text(
                        "The custom lookup is preserved. Review it in Exact parameters.",
                        "جدول الألوان المخصص محفوظ. راجعه في المعاملات الدقيقة.",
                        "已保留自定义查找表，请在精确参数中查看。",
                    )
                else
                    state.text(
                        "These lookup values are not supported here. Review Exact parameters.",
                        "قيم جدول الألوان غير مدعومة هنا. راجع المعاملات الدقيقة.",
                        "此处不支持这些查找表参数，请查看精确参数。",
                    ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            Text(
                state.text("Look", "المظهر", "风格"),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                looks.forEach { (key, label) ->
                    HearthChoiceChip(
                        label,
                        current.id == key,
                        { update(photoLookupUpdate(params, lut = key)) },
                        enabled = enabled,
                    )
                }
            }
            Text(
                state.text("Interpolation", "الاستيفاء", "插值"),
                style = HearthType.label,
                color = HearthColors.textPrimary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                        "trilinear" to state.text("Trilinear", "ثلاثي خطي", "三线性"),
                        "tetrahedral" to state.text("Tetrahedral", "رباعي السطوح", "四面体"),
                    )
                    .forEach { (key, label) ->
                        HearthChoiceChip(
                            label,
                            current.interpolation == key,
                            { update(photoLookupUpdate(params, interpolation = key)) },
                            enabled = enabled,
                        )
                    }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Dither", "تدرّج", "抖动"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    current.dither,
                    { update(photoLookupUpdate(params, dither = it)) },
                    enabled = enabled,
                )
            }
            if (
                current.id != "none" &&
                    (state.parameters["$id:intensity"]?.toIntOrNull()
                        ?: craftDefaultIntensity(id)) == 0
            )
                Text(
                    state.text(
                        "Raise Intensity below to preview this look.",
                        "ارفع الشدة أدناه لمعاينة المظهر.",
                        "提高下方强度以预览此风格。",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
        }
    }
}
