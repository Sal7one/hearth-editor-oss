package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.hearthTag
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

const val PHOTO_FILTER_ADJUSTMENT = "image.adjustments.photoFilter"
private val photoFilterGroups = listOf(
    listOf("warming85", "warmingLBA", "warming81", "cooling80", "coolingLBB", "cooling82"),
    listOf("red", "orange", "yellow", "green", "cyan", "blue", "violet", "magenta", "sepia"),
    listOf("deepRed", "deepBlue", "deepEmerald", "deepYellow", "underwater"),
)
private val photoFilterIds = photoFilterGroups.flatten().toSet()
internal data class PhotoFilterValues(val preset: String, val density: Float, val preserve: Boolean, val customColor: Boolean)

/** Native PhotoCraft defaults include 25% density; new Hearth browsing explicitly starts at zero. */
fun photoFilterNeutralDefaults(): JsonObject = buildJsonObject { put("density", 0) }

/** Fail closed on unsupported native parameter shapes rather than discarding them. */
internal fun photoFilterValues(params: JsonObject): PhotoFilterValues? {
    if (params.keys.any { it !in setOf("filter", "color", "density", "preserveLuminosity") }) return null
    val preset = when (val p = params["filter"]) {
        null, JsonNull -> "warming85"
        is JsonPrimitive -> p.takeIf { it.isString }?.content ?: return null
        else -> return null
    }.takeIf { it in photoFilterIds } ?: return null
    val density = when (val p = params["density"]) {
        null, JsonNull -> 25.0
        is JsonPrimitive -> p.takeUnless { it.isString }?.doubleOrNull ?: return null
        else -> return null
    }.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.toFloat() ?: return null
    val preserve = when (val p = params["preserveLuminosity"]) {
        null, JsonNull -> true
        is JsonPrimitive -> p.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    val color = params["color"]
    if (color != null && color !is JsonNull) {
        val valid = when (color) {
            is JsonPrimitive -> color.isString && color.content.removePrefix("#").let { it.length in setOf(6, 8) && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
            is JsonArray -> color.size >= 3 && color.take(3).all { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull?.isFinite() == true }
            else -> false
        }
        if (!valid) return null
    }
    return PhotoFilterValues(preset, density, preserve, color != null && color !is JsonNull)
}

fun photoFilterIsNeutral(params: JsonObject): Boolean = photoFilterValues(params)?.density == 0f

internal fun photoFilterUpdate(params: JsonObject, key: String, value: JsonElement, choosePreset: Boolean = false): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> if (!(choosePreset && name == "color")) put(name, previous) }
    put(key, value)
}

/** Choosing a swatch from a neutral document starts at PhotoCraft's native 25% strength. */
internal fun photoFilterPreset(params: JsonObject, preset: String): JsonObject? {
    val values = photoFilterValues(params) ?: return null
    if (preset !in photoFilterIds) return null
    val next = photoFilterUpdate(params, "filter", JsonPrimitive(preset), choosePreset = true)
    return if (values.density == 0f) photoFilterUpdate(next, "density", JsonPrimitive(25)) else next
}

private fun CraftWorkspaceState.photoFilterTitle(preset: String) = when (preset) {
    "warming85" -> text("Warm 85", "دافئ 85", "暖色 85")
    "warmingLBA" -> text("Warm LBA", "دافئ LBA", "暖色 LBA")
    "warming81" -> text("Warm 81", "دافئ 81", "暖色 81")
    "cooling80" -> text("Cool 80", "بارد 80", "冷色 80")
    "coolingLBB" -> text("Cool LBB", "بارد LBB", "冷色 LBB")
    "cooling82" -> text("Cool 82", "بارد 82", "冷色 82")
    "red" -> text("Red", "أحمر", "红色")
    "orange" -> text("Orange", "برتقالي", "橙色")
    "yellow" -> text("Yellow", "أصفر", "黄色")
    "green" -> text("Green", "أخضر", "绿色")
    "cyan" -> text("Cyan", "سماوي", "青色")
    "blue" -> text("Blue", "أزرق", "蓝色")
    "violet" -> text("Violet", "بنفسجي", "紫色")
    "magenta" -> text("Magenta", "أرجواني", "洋红")
    "sepia" -> text("Sepia", "بني عتيق", "棕褐")
    "deepRed" -> text("Deep red", "أحمر داكن", "深红")
    "deepBlue" -> text("Deep blue", "أزرق داكن", "深蓝")
    "deepEmerald" -> text("Deep emerald", "زمردي داكن", "深翡翠绿")
    "deepYellow" -> text("Deep yellow", "أصفر داكن", "深黄")
    "underwater" -> text("Underwater", "تحت الماء", "水下")
    else -> preset
}

@Composable
internal fun PhotoCraftPhotoFilter(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoFilterValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("These filter settings need exact parameters.", "تحتاج إعدادات المرشح إلى المعاملات الدقيقة.", "这些滤镜设置需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_FILTER_ADJUSTMENT, photoFilterUpdate(params, key, value).toString()))
        HearthRulerSlider(values.density, { update("density", JsonPrimitive(it.roundToInt())) }, state.text("Density", "الكثافة", "浓度"), "${values.density.roundToInt()}%", range = 0f..100f, step = 1f, enabled = enabled)
        if (values.customColor) Text(state.text("Custom color is active. Choosing a preset replaces that color.", "اللون المخصص نشط. يبدله اختيار إعداد مسبق.", "当前使用自定义颜色，选择预设会将其替换。"), style = HearthType.caption, color = HearthColors.textSecondary)
        var group by remember(state.projectId, values.preset) { mutableIntStateOf(photoFilterGroups.indexOfFirst { values.preset in it }.coerceAtLeast(0)) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(state.text("Warm / cool", "دافئ / بارد", "暖色 / 冷色"), state.text("Colors", "الألوان", "颜色"), state.text("Deep", "عميق", "深色")).forEachIndexed { index, label ->
                HearthChoiceChip(label, index == group, { group = index }, enabled = enabled)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            photoFilterGroups[group].forEach { preset ->
                HearthChoiceChip(
                    state.photoFilterTitle(preset),
                    !values.customColor && values.density > 0f && values.preset == preset,
                    {
                        photoFilterPreset(params, preset)?.let {
                            onAction(CraftAction.Parameters(PHOTO_FILTER_ADJUSTMENT, it.toString()))
                        }
                    },
                    Modifier.hearthTag("craft.photo.filter.$preset"),
                    enabled = enabled,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(state.text("Preserve luminosity", "الحفاظ على الإضاءة", "保留明度"), style = HearthType.label, color = HearthColors.textPrimary)
            Switch(values.preserve, { update("preserveLuminosity", JsonPrimitive(it)) }, enabled = enabled)
        }
        if (values.density == 0f) Text(
            state.text(
                "Choose a filter to preview it at 25% density.",
                "اختر مرشحًا لمعاينته بكثافة 25٪.",
                "选择滤镜以 25% 浓度预览。",
            ),
            style = HearthType.caption, color = HearthColors.textSecondary,
        )
    }
}
