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

internal const val PHOTO_RIPPLE = "filter.distort.ripple"
private val rippleSizes = listOf("small", "medium", "large")
internal data class PhotoRippleValues(val amount: Float, val size: String)

internal fun photoRippleValues(params: JsonObject): PhotoRippleValues? {
    val amount = when (val input = params["amount"]) {
        null -> 100f
        is JsonPrimitive -> input.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in -999.0..999.0 }?.toFloat() ?: return null
        else -> return null
    }
    val size = when (val input = params["size"]) {
        null -> "medium"
        is JsonPrimitive -> input.takeIf { it.isString && it.content in rippleSizes }?.content ?: return null
        else -> return null
    }
    return PhotoRippleValues(amount, size)
}

internal fun photoRippleUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftRipple(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoRippleValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid ripple settings. Correct them in exact parameters.", "إعدادات التموج غير صالحة. صححها في المعاملات الدقيقة.", "波纹设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_RIPPLE, photoRippleUpdate(params, key, value).toString()))
        HearthRulerSlider(values.amount, { update("amount", JsonPrimitive(it.roundToInt())) }, state.text("Amount", "المقدار", "数量"), values.amount.toString(), range = -999f..999f, step = 1f, enabled = enabled)
        Text(state.text("Ripple size", "حجم التموج", "波纹大小"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = listOf(state.text("Small", "صغير", "小"), state.text("Medium", "متوسط", "中"), state.text("Large", "كبير", "大"))
            rippleSizes.forEachIndexed { index, size -> HearthChoiceChip(labels[index], values.size == size, { update("size", JsonPrimitive(size)) }, enabled = enabled) }
        }
        Text(state.text("Intensity blends this filter. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制滤镜混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
