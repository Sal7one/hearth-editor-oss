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

internal const val PHOTO_HIGH_PASS = "filter.other.highPass"
internal const val PHOTO_MINIMUM = "filter.other.minimum"
internal const val PHOTO_MAXIMUM = "filter.other.maximum"
internal val photoEdgeFilters = setOf(PHOTO_HIGH_PASS, PHOTO_MINIMUM, PHOTO_MAXIMUM)
internal data class PhotoEdgeFilterValues(val radius: Float, val preserve: String?)

internal fun photoEdgeFilterValues(id: String, params: JsonObject): PhotoEdgeFilterValues? {
    if (id !in photoEdgeFilters) return null
    val highPass = id == PHOTO_HIGH_PASS
    val radius = when (val value = params["radius"]) {
        null -> if (highPass) 10f else 1f
        is JsonPrimitive -> value.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in (if (highPass) 0.1..1000.0 else 0.2..500.0) }?.toFloat() ?: return null
        else -> return null
    }
    val preserve = if (highPass) null else when (val value = params["preserve"]) {
        null -> "squareness"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in setOf("squareness", "roundness") }?.content ?: return null
        else -> return null
    }
    return PhotoEdgeFilterValues(radius, preserve)
}

internal fun photoEdgeFilterUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftEdgeFilters(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoEdgeFilterValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid filter settings. Correct them in exact parameters.", "إعدادات المرشح غير صالحة. صححها في المعاملات الدقيقة.", "滤镜设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(id, photoEdgeFilterUpdate(params, key, value).toString()))
        val range = if (id == PHOTO_HIGH_PASS) 0.1f..1000f else 0.2f..500f
        HearthRulerSlider(values.radius, { update("radius", JsonPrimitive((it * 10).roundToInt() / 10.0)) },
            state.text("Radius", "نصف القطر", "半径"), "${values.radius} px", range = range, step = 0.1f, enabled = enabled)
        if (values.preserve != null) {
            Text(state.text("Preserve", "الحفاظ على", "保留"), style = HearthType.label, color = HearthColors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthChoiceChip(state.text("Squareness", "الشكل المربع", "方形"), values.preserve == "squareness", { update("preserve", JsonPrimitive("squareness")) }, enabled = enabled)
                HearthChoiceChip(state.text("Roundness", "الشكل المستدير", "圆形"), values.preserve == "roundness", { update("preserve", JsonPrimitive("roundness")) }, enabled = enabled)
            }
        }
        Text(state.text("Use intensity to blend this filter. Apply saves staged filters; Cancel discards them.", "استخدم الشدة لمزج المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "使用强度混合此滤镜。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
