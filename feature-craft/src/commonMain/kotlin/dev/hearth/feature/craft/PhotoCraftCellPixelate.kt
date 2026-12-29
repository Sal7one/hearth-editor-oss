package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_CRYSTALLIZE = "filter.pixelate.crystallize"
internal const val PHOTO_POINTILLIZE = "filter.pixelate.pointillize"
internal val photoCellPixelateTools = setOf(PHOTO_CRYSTALLIZE, PHOTO_POINTILLIZE)

internal fun photoCellPixelateSize(id: String, params: JsonObject): Float? {
    if (id !in photoCellPixelateTools) return null
    val value = params["cellSize"] ?: return if (id == PHOTO_CRYSTALLIZE) 10f else 5f
    return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() && it in 3.0..300.0 }?.toFloat()
}

internal fun photoCellPixelateUpdate(params: JsonObject, size: Int): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put("cellSize", size)
}

internal fun photoCellPixelateSeed(params: JsonObject): Long? = when (val seed = params["seed"]) {
    null -> 0L
    is JsonPrimitive -> seed.takeUnless { it.isString }?.longOrNull?.takeIf { it in 0L..4294967295L }
    else -> null
}

internal fun photoCellPixelateSeedUpdate(params: JsonObject, seed: Long): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put("seed", seed)
}

@Composable
internal fun PhotoCraftCellPixelate(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val size = photoCellPixelateSize(id, params)
    val seed = photoCellPixelateSeed(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (size == null || seed == null || params.containsKey("params")) {
            Text(state.text("Invalid cell or seed settings. Correct them in exact parameters.", "إعدادات الخلية أو البذرة غير صالحة. صححها في المعاملات الدقيقة.", "单元或随机种子设置无效，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        HearthRulerSlider(size, { onAction(CraftAction.Parameters(id, photoCellPixelateUpdate(params, it.roundToInt()).toString())) },
            state.text("Cell size", "حجم الخلية", "单元尺寸"), "$size px", range = 3f..300f, step = 1f, enabled = enabled)
        Text(state.text("Pattern seed", "بذرة النمط", "图案种子") + " · $seed", style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0L, 1L, 17L, 42L).forEach { option ->
                HearthChoiceChip(option.toString(), seed == option,
                    { onAction(CraftAction.Parameters(id, photoCellPixelateSeedUpdate(params, option).toString())) }, enabled = enabled)
            }
        }
        if (id == PHOTO_POINTILLIZE) PhotoCraftGalleryColorControl(state, id, params, JsonObject(emptyMap()), enabled) { changed ->
            onAction(CraftAction.Parameters(id, changed.toString()))
        }
        Text(state.text("Intensity blends this effect with the current preview. Apply saves staged filters; Cancel discards them.", "تمزج الشدة هذا التأثير في المعاينة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "强度将效果混合到当前预览。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
