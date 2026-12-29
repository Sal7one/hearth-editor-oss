package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_TRACE_CONTOUR = "filter.stylize.traceContour"
internal data class PhotoTraceContourValues(val level: Float, val edge: String)

internal fun photoTraceContourValues(params: JsonObject): PhotoTraceContourValues? {
    val level = when (val value = params["level"]) {
        null -> 128f
        is JsonPrimitive -> value.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..255.0 }?.toFloat() ?: return null
        else -> return null
    }
    val edge = when (val value = params["edge"]) {
        null -> "lower"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in setOf("lower", "upper") }?.content ?: return null
        else -> return null
    }
    return PhotoTraceContourValues(level, edge)
}

internal fun photoTraceContourUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftTraceContour(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoTraceContourValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid contour settings. Correct them in exact parameters.", "إعدادات الحدود غير صالحة. صححها في المعاملات الدقيقة.", "轮廓设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_TRACE_CONTOUR, photoTraceContourUpdate(params, key, value).toString()))
        HearthRulerSlider(values.level, { update("level", JsonPrimitive(it.roundToInt())) }, state.text("Level", "المستوى", "级别"), values.level.toString(), range = 0f..255f, step = 1f, enabled = enabled)
        Text(state.text("Edge", "الحافة", "边缘"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Lower", "سفلي", "下限"), values.edge == "lower", { update("edge", JsonPrimitive("lower")) }, enabled = enabled)
            HearthChoiceChip(state.text("Upper", "علوي", "上限"), values.edge == "upper", { update("edge", JsonPrimitive("upper")) }, enabled = enabled)
        }
        Text(state.text("Intensity blends this filter. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制滤镜混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
