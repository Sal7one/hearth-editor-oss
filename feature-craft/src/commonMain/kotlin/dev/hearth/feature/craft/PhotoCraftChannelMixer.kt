package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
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
import kotlinx.serialization.json.*

const val PHOTO_CHANNEL_MIXER = "image.adjustments.channelMixer"
private val mixerNames = listOf("red", "green", "blue")
private val mixerIdentity = listOf(listOf(100f, 0f, 0f, 0f), listOf(0f, 100f, 0f, 0f), listOf(0f, 0f, 100f, 0f))

/** RGB-only typed view; gray/monochrome/unknown settings remain available via exact parameters. */
internal fun photoChannelMixerValues(params: JsonObject): List<List<Float>>? {
    if (params.keys.any { it !in setOf("red", "green", "blue", "monochrome") }) return null
    val mono = when (val value = params["monochrome"]) {
        null, JsonNull -> false
        is JsonPrimitive -> value.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    if (mono) return null
    return mixerNames.mapIndexed { channel, key ->
        when (val row = params[key]) {
            null, JsonNull -> mixerIdentity[channel]
            is JsonArray -> {
                if (row.size != 4) return null
                row.map { value ->
                    (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                        ?.takeIf { it.isFinite() }?.coerceIn(-200.0, 200.0)?.toFloat() ?: return null
                }
            }
            else -> return null
        }
    }
}

/** A valid identity matrix is a true no-op; unsupported parameters must never clear a draft. */
fun photoChannelMixerIsNeutral(params: JsonObject): Boolean = photoChannelMixerValues(params) == mixerIdentity

internal fun photoChannelMixerUpdate(params: JsonObject, channel: Int, component: Int, value: Int): JsonObject? {
    val current = photoChannelMixerValues(params) ?: return null
    if (channel !in mixerNames.indices || component !in 0..3) return null
    val row = current[channel].toMutableList().also { it[component] = value.coerceIn(-200, 200).toFloat() }
    return buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(mixerNames[channel], JsonArray(row.map { JsonPrimitive(it) }))
    }
}

@Composable
internal fun PhotoCraftChannelMixer(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val matrix = photoChannelMixerValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (matrix == null) {
            Text(state.text("Monochrome, gray-channel or unsupported mixer settings require exact parameters. Existing values are preserved.", "تتطلب إعدادات المزج أحادي اللون أو الرمادي المعاملات الدقيقة. تُحفظ القيم الموجودة.", "单色、灰度或不支持的混合器设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        var selected by remember { mutableIntStateOf(0) }
        val labels = listOf(state.text("Red", "أحمر", "红色"), state.text("Green", "أخضر", "绿色"), state.text("Blue", "أزرق", "蓝色"))
        Text(state.text("Output channel", "قناة الإخراج", "输出通道"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { index, label -> HearthChoiceChip(label, selected == index, { selected = index }, enabled = enabled) }
        }
        val components = labels + state.text("Constant", "الثابت", "常量")
        matrix[selected].forEachIndexed { index, value ->
            HearthRulerSlider(value, { next -> photoChannelMixerUpdate(params, selected, index, next.roundToInt())?.let { onAction(CraftAction.Parameters(PHOTO_CHANNEL_MIXER, it.toString())) } },
                components[index], "$value%", range = -200f..200f, step = 1f, enabled = enabled)
        }
        HearthButton(state.text("Reset this channel", "إعادة القناة", "重置此通道"), {
            val row = mixerIdentity[selected]
            val updated = buildJsonObject { params.forEach { (key, value) -> put(key, value) }; put(mixerNames[selected], JsonArray(row.map { JsonPrimitive(it) })) }
            onAction(CraftAction.Parameters(PHOTO_CHANNEL_MIXER, updated.toString()))
        }, enabled = enabled && matrix[selected] != mixerIdentity[selected], variant = HearthButtonVariant.Quiet, compact = true)
        Text(state.text("Identity leaves the image unchanged. Apply saves all staged adjustments; Cancel discards them.", "الإعداد المحايد يترك الصورة كما هي. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "单位矩阵不改变图像。应用保存所有暂存调整，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
