package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal const val PHOTO_MOSAIC = "filter.pixelate.mosaic"

/** PhotoCraft accepts 2–200 px and defaults to 10 px; malformed existing values fail closed. */
internal fun photoMosaicCellSize(params: JsonObject): Float? {
    val input = params["cellSize"] ?: return 10f
    return (input as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() && it in 2.0..200.0 }?.toFloat()
}

internal fun photoMosaicUpdate(params: JsonObject, size: Int): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    put("cellSize", size.coerceIn(2, 200))
}

@Composable
internal fun PhotoCraftMosaic(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val size = photoMosaicCellSize(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (size == null) {
            Text(state.text("Pixel size is invalid. Reset it in exact parameters.", "حجم البكسل غير صالح. أعد ضبطه في المعاملات الدقيقة.", "像素尺寸无效，请在精确参数中重置。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        HearthRulerSlider(size, { onAction(CraftAction.Parameters(PHOTO_MOSAIC, photoMosaicUpdate(params, it.roundToInt()).toString())) },
            state.text("Pixel size", "حجم البكسل", "像素尺寸"), "$size px", range = 2f..200f, step = 1f, enabled = enabled)
        Text(state.text("Intensity below blends pixelation. Apply saves the staged filters; Cancel discards them.", "تمزج الشدة أدناه تأثير البكسلة. يحفظ التطبيق المرشحات ويلغيها الإلغاء.", "下方强度控制像素化混合。应用保存暂存滤镜，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
