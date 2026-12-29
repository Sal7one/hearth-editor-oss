package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal const val PHOTO_ADD_NOISE = "filter.noise.addNoise"
internal data class PhotoAddNoiseValues(val amount: Float, val distribution: String, val monochromatic: Boolean, val seed: Long)

/** Native filter defaults and strict dispatch bounds, including its deterministic u32 seed. */
internal fun photoAddNoiseValues(params: JsonObject): PhotoAddNoiseValues? {
    val amount = when (val element = params["amount"]) {
        null -> 12.5
        is JsonPrimitive -> element.takeUnless { it.isString }?.doubleOrNull ?: return null
        else -> return null
    }.takeIf { it.isFinite() && it in 0.1..400.0 } ?: return null
    val distribution = when (val element = params["distribution"]) {
        null -> "uniform"
        is JsonPrimitive -> element.takeIf { it.isString }?.content ?: return null
        else -> return null
    }.takeIf { it == "uniform" || it == "gaussian" } ?: return null
    val mono = when (val element = params["monochromatic"]) {
        null -> false
        is JsonPrimitive -> element.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    val seed = when (val element = params["seed"]) {
        null -> 0L
        is JsonPrimitive -> element.takeUnless { it.isString }?.longOrNull ?: return null
        else -> return null
    }.takeIf { it in 0L..4_294_967_295L } ?: return null
    return PhotoAddNoiseValues(amount.toFloat(), distribution, mono, seed)
}

internal fun photoAddNoiseUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, existing) -> put(name, existing) }
    put(key, value)
}

@Composable
internal fun PhotoCraftAddNoise(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoAddNoiseValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (values == null) {
            Text(state.text("Invalid noise parameters. Reset them in advanced controls.", "إعدادات الضوضاء غير صالحة. أعد ضبطها في الإعدادات المتقدمة.", "杂色参数无效，请在高级控件中重置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_ADD_NOISE, photoAddNoiseUpdate(params, key, value).toString()))
        var full by remember { mutableStateOf(false) }
        val wide = full || values.amount > 50f
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Fine amount", "مقدار دقيق", "精细数量"), !wide, { full = false }, enabled = enabled && values.amount <= 50f)
            HearthChoiceChip(state.text("Full range", "النطاق الكامل", "完整范围"), wide, { full = true }, enabled = enabled)
        }
        HearthRulerSlider(values.amount, { update("amount", JsonPrimitive((it * 10f).roundToInt() / 10f)) }, state.text("Amount", "المقدار", "数量"), "${values.amount}%", range = 0.1f..(if (wide) 400f else 50f), step = 0.1f, enabled = enabled)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Uniform", "منتظم", "均匀"), values.distribution == "uniform", { update("distribution", JsonPrimitive("uniform")) }, enabled = enabled)
            HearthChoiceChip(state.text("Gaussian", "غاوسي", "高斯"), values.distribution == "gaussian", { update("distribution", JsonPrimitive("gaussian")) }, enabled = enabled)
        }
        HearthChoiceChip(state.text("Monochrome", "أحادي اللون", "单色"), values.monochromatic, { update("monochromatic", JsonPrimitive(!values.monochromatic)) }, enabled = enabled)
        HearthChoiceChip(state.text("Change pattern · ${values.seed}", "تغيير النمط · ${values.seed}", "更改图案 · ${values.seed}"), false, { update("seed", JsonPrimitive((values.seed + 1L) % 4_294_967_296L)) }, enabled = enabled)
        Text(state.text("The pattern stays the same for preview and Apply. Intensity below blends the filter.", "يبقى النمط نفسه في المعاينة والتطبيق. تمزج الشدة أدناه المرشح.", "预览与应用使用相同图案，下方强度控制滤镜混合。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
