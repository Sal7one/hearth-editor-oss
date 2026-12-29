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

internal const val PHOTO_ZIGZAG = "filter.distort.zigZag"
private val zigZagStyles = listOf("pondRipples", "outFromCenter", "aroundCenter")
internal data class PhotoZigZagValues(val amount: Float, val ridges: Float, val style: String)

/** The native filter defaults to a visible effect; the outer blend starts at zero. */
internal fun photoZigZagValues(params: JsonObject): PhotoZigZagValues? {
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return default
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    val style = when (val value = params["style"]) {
        null -> "pondRipples"
        is JsonPrimitive -> value.takeIf { it.isString && it.content in zigZagStyles }?.content ?: return null
        else -> return null
    }
    return PhotoZigZagValues(number("amount", 10f, -100.0..100.0) ?: return null,
        number("ridges", 5f, 0.0..20.0) ?: return null, style)
}

internal fun photoZigZagUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftZigZag(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoZigZagValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Invalid zigzag settings. Correct them in exact parameters.", "إعدادات التعرج غير صالحة. صححها في المعاملات الدقيقة.", "锯齿效果设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_ZIGZAG, photoZigZagUpdate(params, key, value).toString()))
        HearthRulerSlider(values.amount, { update("amount", JsonPrimitive(it.roundToInt())) }, state.text("Amount", "المقدار", "数量"), values.amount.toString(), range = -100f..100f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.ridges, { update("ridges", JsonPrimitive(it.roundToInt())) }, state.text("Ridges", "التموجات", "波纹数"), values.ridges.toString(), range = 0f..20f, step = 1f, enabled = enabled)
        Text(state.text("Style", "الأسلوب", "样式"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = listOf(state.text("Pond ripples", "تموجات البركة", "池塘波纹"), state.text("Out from center", "خارج المركز", "从中心向外"), state.text("Around center", "حول المركز", "环绕中心"))
            zigZagStyles.forEachIndexed { index, style -> HearthChoiceChip(labels[index], values.style == style, { update("style", JsonPrimitive(style)) }, enabled = enabled) }
        }
        Text(state.text("Intensity blends this filter. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا المرشح. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度控制滤镜混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
