package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

internal const val PHOTO_REDUCE_NOISE = "filter.noise.reduceNoise"
internal data class PhotoReduceNoiseValues(
    val strength: Float,
    val preserveDetails: Float,
    val reduceColorNoise: Float,
    val sharpenDetails: Float,
    val removeJpegArtifact: Boolean,
)

/** Filter defaults from PhotoCraft filters_ext.rs and strict rules from filters/validation.rs. */
internal fun photoReduceNoiseValues(params: JsonObject): PhotoReduceNoiseValues? {
    fun number(key: String, default: Double, max: Double): Float? {
        val element = params[key] ?: return default.toFloat()
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in 0.0..max }?.toFloat()
    }
    val jpeg = when (val element = params["removeJpegArtifact"]) {
        null -> false
        is JsonPrimitive -> element.takeUnless { it.isString }?.booleanOrNull ?: return null
        else -> return null
    }
    return PhotoReduceNoiseValues(
        number("strength", 6.0, 10.0) ?: return null,
        number("preserveDetails", 60.0, 100.0) ?: return null,
        number("reduceColorNoise", 45.0, 100.0) ?: return null,
        number("sharpenDetails", 25.0, 100.0) ?: return null,
        jpeg,
    )
}

internal fun photoReduceNoiseUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, existing) -> put(name, existing) }
    put(key, value)
}

@Composable
internal fun PhotoCraftReduceNoise(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoReduceNoiseValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (values == null) {
            Text(state.text("Invalid noise reduction parameters. Reset them in advanced controls.", "إعدادات تقليل الضوضاء غير صالحة. أعد ضبطها في الإعدادات المتقدمة.", "降噪参数无效，请在高级控件中重置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_REDUCE_NOISE, photoReduceNoiseUpdate(params, key, value).toString()))
        @Composable fun number(label: String, key: String, value: Float, max: Float) {
            val shown = if (value == value.roundToInt().toFloat()) value.roundToInt().toString() else value.toString()
            HearthRulerSlider(value, { update(key, JsonPrimitive(it.roundToInt())) }, label, shown, range = 0f..max, step = 1f, enabled = enabled)
        }
        number(state.text("Strength", "القوة", "强度"), "strength", values.strength, 10f)
        number(state.text("Preserve details", "الحفاظ على التفاصيل", "保留细节"), "preserveDetails", values.preserveDetails, 100f)
        number(state.text("Reduce color noise", "تقليل ضوضاء الألوان", "减少颜色杂色"), "reduceColorNoise", values.reduceColorNoise, 100f)
        number(state.text("Sharpen details", "زيادة حدة التفاصيل", "锐化细节"), "sharpenDetails", values.sharpenDetails, 100f)
        HearthChoiceChip(state.text("Remove JPEG artifacts", "إزالة آثار JPEG", "移除 JPEG 伪影"), values.removeJpegArtifact, { update("removeJpegArtifact", JsonPrimitive(!values.removeJpegArtifact)) }, enabled = enabled)
        Text(state.text("Intensity below controls the filter blend. Apply saves all staged edits; Cancel discards them.", "تتحكم الشدة أدناه في مزج المرشح. يحفظ التطبيق التعديلات، ويلغيها الإلغاء.", "下方强度控制滤镜混合。应用保存所有暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
