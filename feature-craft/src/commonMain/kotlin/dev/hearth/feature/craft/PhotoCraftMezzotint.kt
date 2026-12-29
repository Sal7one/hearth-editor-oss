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
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.*

internal const val PHOTO_MEZZOTINT = "filter.pixelate.mezzotint"
private val mezzotintTypes = listOf("fineDots", "mediumDots", "grainyDots", "coarseDots", "shortLines", "mediumLines", "longLines", "shortStrokes", "mediumStrokes", "longStrokes")

internal fun photoMezzotintType(params: JsonObject): String? = when (val input = params["type"]) {
    null -> "fineDots"
    is JsonPrimitive -> input.takeIf { it.isString && it.content in mezzotintTypes }?.content
    else -> null
}

internal fun photoMezzotintUpdate(params: JsonObject, type: String): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put("type", type)
}

@Composable
internal fun PhotoCraftMezzotint(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val type = photoMezzotintType(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (type == null) {
            Text(state.text("Unknown mezzotint type. Correct it in exact parameters.", "نوع التظليل غير معروف. صححه في المعاملات الدقيقة.", "未知的半色调类型，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        Text(state.text("Texture", "الملمس", "纹理"), style = HearthType.label, color = HearthColors.textPrimary)
        val labels = listOf(
            state.text("Fine dots", "نقاط دقيقة", "细点"), state.text("Medium dots", "نقاط متوسطة", "中点"),
            state.text("Grainy dots", "نقاط محببة", "颗粒点"), state.text("Coarse dots", "نقاط خشنة", "粗点"),
            state.text("Short lines", "خطوط قصيرة", "短线"), state.text("Medium lines", "خطوط متوسطة", "中线"),
            state.text("Long lines", "خطوط طويلة", "长线"), state.text("Short strokes", "ضربات قصيرة", "短笔触"),
            state.text("Medium strokes", "ضربات متوسطة", "中笔触"), state.text("Long strokes", "ضربات طويلة", "长笔触"),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            mezzotintTypes.forEachIndexed { index, option ->
                HearthChoiceChip(labels[index], type == option, {
                    onAction(CraftAction.Parameters(PHOTO_MEZZOTINT, photoMezzotintUpdate(params, option).toString()))
                }, enabled = enabled)
            }
        }
        Text(state.text("The existing seed is preserved in exact parameters. Intensity blends the preview; Apply saves staged filters.", "تبقى البذرة في المعاملات الدقيقة. تمزج الشدة المعاينة ويحفظ التطبيق المرشحات.", "随机种子保留在精确参数中。强度控制预览混合，应用保存暂存滤镜。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
