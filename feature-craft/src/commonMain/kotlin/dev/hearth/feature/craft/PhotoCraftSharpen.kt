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
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal const val PHOTO_UNSHARP = "filter.sharpen.unsharpMask"
internal const val PHOTO_SMART_SHARPEN = "filter.sharpen.smartSharpen"
internal data class PhotoSharpenValues(val amount: Float, val radius: Float, val detail: Float)

/** Native `filters.rs` defaults and `filters/validation.rs` accepted ranges. */
internal fun photoSharpenValues(id: String, params: JsonObject): PhotoSharpenValues? {
    if (id != PHOTO_UNSHARP && id != PHOTO_SMART_SHARPEN) return null
    fun read(key: String, default: Double, min: Double, max: Double): Float? {
        val element = params[key] ?: return default.toFloat()
        val number = (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        return number?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    val smart = id == PHOTO_SMART_SHARPEN
    return PhotoSharpenValues(
        read("amount", if (smart) 100.0 else 50.0, 1.0, 500.0) ?: return null,
        read("radius", 1.0, 0.1, if (smart) 64.0 else 1000.0) ?: return null,
        read(if (smart) "reduceNoise" else "threshold", if (smart) 10.0 else 0.0, 0.0, if (smart) 100.0 else 255.0) ?: return null,
    )
}

/** Preserve other parameters and target metadata when updating one control. */
internal fun photoSharpenUpdate(params: JsonObject, key: String, value: Float): JsonObject = buildJsonObject {
    params.forEach { (name, existing) -> put(name, existing) }
    put(key, value)
}

@Composable
internal fun PhotoCraftSharpen(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val current = photoSharpenValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(state.text("Invalid sharpen parameters. Reset them in advanced controls.", "إعدادات زيادة الحدة غير صالحة. أعد ضبطها في الإعدادات المتقدمة.", "锐化参数无效，请在高级控件中重置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: Float) = onAction(CraftAction.Parameters(id, photoSharpenUpdate(params, key, value).toString()))
        HearthRulerSlider(current.amount, { update("amount", it.roundToInt().toFloat()) }, state.text("Amount", "المقدار", "数量"), "${current.amount.roundToInt()}%", range = 1f..500f, step = 1f, enabled = enabled)
        var fullRadius by remember(id) { mutableStateOf(false) }
        val fullMaximum = if (id == PHOTO_SMART_SHARPEN) 64f else 1000f
        val showFullRange = fullRadius || current.radius > 20f
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Fine radius", "نصف قطر دقيق", "精细半径"), !showFullRange, { fullRadius = false }, enabled = enabled && current.radius <= 20f)
            HearthChoiceChip(state.text("Full range", "النطاق الكامل", "完整范围"), showFullRange, { fullRadius = true }, enabled = enabled)
        }
        HearthRulerSlider(current.radius, { update("radius", (it * 10f).roundToInt() / 10f) }, state.text("Radius", "نصف القطر", "半径"), "${current.radius} px", range = 0.1f..(if (showFullRange) fullMaximum else 20f), step = 0.1f, enabled = enabled)
        val smart = id == PHOTO_SMART_SHARPEN
        HearthRulerSlider(current.detail, { update(if (smart) "reduceNoise" else "threshold", it.roundToInt().toFloat()) }, if (smart) state.text("Reduce noise", "تقليل الضوضاء", "减少杂色") else state.text("Threshold", "الحد", "阈值"), current.detail.roundToInt().toString(), range = 0f..(if (smart) 100f else 255f), step = 1f, enabled = enabled)
        Text(state.text("Use intensity below to blend this filter. Apply saves all staged edits; Cancel discards them.", "استخدم الشدة أدناه لمزج المرشح. يحفظ التطبيق التعديلات، ويلغيها الإلغاء.", "使用下方强度混合滤镜。应用保存所有暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
