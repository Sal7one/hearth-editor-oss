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

internal const val PHOTO_EXTRUDE = "filter.stylize.extrude"
internal data class PhotoExtrudeValues(val type: String, val size: Float, val depth: Float,
    val depthMode: String, val solidFront: Boolean, val maskIncomplete: Boolean, val seed: Long)

internal fun photoExtrudeValues(params: JsonObject): PhotoExtrudeValues? {
    fun choice(key: String, default: String, options: Set<String>) = when (val v = params[key]) {
        null -> default
        is JsonPrimitive -> v.takeIf { it.isString && it.content in options }?.content
        else -> null
    }
    fun number(key: String, default: Float, min: Double): Float? = when (val v = params[key]) {
        null -> default
        is JsonPrimitive -> v.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it in min..255.0 }?.toFloat()
        else -> null
    }
    fun flag(key: String): Boolean? = when (val v = params[key]) {
        null -> false
        is JsonPrimitive -> v.takeUnless { it.isString }?.booleanOrNull
        else -> null
    }
    val seed = when (val v = params["seed"]) {
        null -> 0L
        is JsonPrimitive -> v.takeUnless { it.isString }?.longOrNull?.takeIf { it in 0L..4294967295L } ?: return null
        else -> return null
    }
    return PhotoExtrudeValues(choice("type", "blocks", setOf("blocks", "pyramids")) ?: return null,
        number("size", 30f, 2.0) ?: return null, number("depth", 30f, 1.0) ?: return null,
        choice("depthMode", "random", setOf("random", "levelBased")) ?: return null,
        flag("solidFrontFaces") ?: return null, flag("maskIncompleteBlocks") ?: return null, seed)
}

internal fun photoExtrudeUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }; put(key, value)
}

@Composable
internal fun PhotoCraftExtrude(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoExtrudeValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Unsupported extrude settings. Correct them in Exact parameters.", "إعدادات البثق غير مدعومة. صححها في المعاملات الدقيقة.", "凸出设置不受支持，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(PHOTO_EXTRUDE, photoExtrudeUpdate(params, key, value).toString()))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Blocks", "مكعبات", "方块"), values.type == "blocks", { update("type", JsonPrimitive("blocks")) }, enabled = enabled)
            HearthChoiceChip(state.text("Pyramids", "أهرام", "金字塔"), values.type == "pyramids", { update("type", JsonPrimitive("pyramids")) }, enabled = enabled)
        }
        HearthRulerSlider(values.size, { update("size", JsonPrimitive(it.roundToInt())) }, state.text("Size", "الحجم", "大小"), values.size.toString(), range = 2f..255f, step = 1f, enabled = enabled)
        HearthRulerSlider(values.depth, { update("depth", JsonPrimitive(it.roundToInt())) }, state.text("Depth", "العمق", "深度"), values.depth.toString(), range = 1f..255f, step = 1f, enabled = enabled)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Random depth", "عمق عشوائي", "随机深度"), values.depthMode == "random", { update("depthMode", JsonPrimitive("random")) }, enabled = enabled)
            HearthChoiceChip(state.text("Based on brightness", "حسب الإضاءة", "基于亮度"), values.depthMode == "levelBased", { update("depthMode", JsonPrimitive("levelBased")) }, enabled = enabled)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Solid front faces", "واجهات صلبة", "实色正面"), values.solidFront, { update("solidFrontFaces", JsonPrimitive(!values.solidFront)) }, enabled = enabled)
            HearthChoiceChip(state.text("Mask incomplete blocks", "إخفاء المكعبات غير المكتملة", "遮罩不完整方块"), values.maskIncomplete, { update("maskIncompleteBlocks", JsonPrimitive(!values.maskIncomplete)) }, enabled = enabled)
        }
        Text(state.text("Pattern seed", "بذرة النمط", "图案种子") + " · ${values.seed}", style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0L, 1L, 17L, 42L).forEach { seed -> HearthChoiceChip(seed.toString(), values.seed == seed, { update("seed", JsonPrimitive(seed)) }, enabled = enabled) }
        }
        Text(state.text("Intensity blends this effect with the other staged filters. Apply saves them; Cancel discards them.", "تمزج الشدة هذا التأثير مع المرشحات الأخرى؛ يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "强度将效果与其他暂存滤镜混合。应用保存，取消丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
