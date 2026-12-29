package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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

internal const val PHOTO_OFFSET = "filter.other.offset"
private val offsetPolicies = listOf("wrap", "repeat", "transparent")
internal data class PhotoOffsetValues(val horizontal: Float, val vertical: Float, val policy: String)

/** Conservatively expose up to 2048 px; larger native offsets remain in exact parameters. */
internal fun photoOffsetValues(params: JsonObject): PhotoOffsetValues? {
    fun number(key: String): Float? {
        val value = params[key] ?: return 0f
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in -2048.0..2048.0 }?.toFloat()
    }
    val policy = when (val value = params["undefinedAreas"]) {
        null -> "wrap"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in offsetPolicies }?.content ?: return null
        else -> return null
    }
    return PhotoOffsetValues(number("horizontal") ?: return null, number("vertical") ?: return null, policy)
}

internal fun photoOffsetUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftOffset(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoOffsetValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Custom offset settings require exact parameters; existing values are preserved.", "تحتاج قيم الإزاحة المخصصة إلى المعاملات الدقيقة وتبقى محفوظة.", "自定义偏移设置需要精确参数，现有值会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_OFFSET, photoOffsetUpdate(params, key, value).toString()))
        HearthRulerSlider(values.horizontal, { update("horizontal", JsonPrimitive(it.roundToInt())) }, state.text("Horizontal offset", "الإزاحة الأفقية", "水平偏移"), "${values.horizontal} px", range = -2048f..2048f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.vertical, { update("vertical", JsonPrimitive(it.roundToInt())) }, state.text("Vertical offset", "الإزاحة الرأسية", "垂直偏移"), "${values.vertical} px", range = -2048f..2048f, step = 1f, enabled = enabled)
        Text(state.text("Empty edges", "الحواف الفارغة", "空白边缘"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = listOf(state.text("Wrap", "التفاف", "环绕"), state.text("Repeat edge", "تكرار الحافة", "重复边缘"), state.text("Transparent", "شفاف", "透明"))
            offsetPolicies.forEachIndexed { index, policy -> HearthChoiceChip(labels[index], values.policy == policy, { update("undefinedAreas", JsonPrimitive(policy)) }, enabled = enabled) }
        }
        Text(state.text("Offsets use image pixels. Intensity blends the effect; Apply saves staged filters and Cancel discards them.", "الإزاحة ببكسلات الصورة. تمزج الشدة التأثير؛ يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "偏移使用图像像素。强度混合效果；应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
