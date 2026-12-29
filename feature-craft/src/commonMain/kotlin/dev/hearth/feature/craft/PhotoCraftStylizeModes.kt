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

internal const val PHOTO_DIFFUSE = "filter.stylize.diffuse"
internal const val PHOTO_WIND = "filter.stylize.wind"
internal val photoStylizeModes = setOf(PHOTO_DIFFUSE, PHOTO_WIND)
internal data class PhotoStylizeModeValues(val mode: String, val direction: String?)

internal fun photoStylizeModeValues(id: String, params: JsonObject): PhotoStylizeModeValues? {
    if (id !in photoStylizeModes) return null
    fun choice(key: String, default: String, allowed: Set<String>): String? = when (val value = params[key]) {
        null -> default
        is JsonPrimitive -> value.takeIf { it.isString && it.content in allowed }?.content
        else -> null
    }
    return if (id == PHOTO_DIFFUSE) PhotoStylizeModeValues(
        choice("mode", "normal", setOf("normal", "darkenOnly", "lightenOnly", "anisotropic")) ?: return null, null)
    else PhotoStylizeModeValues(choice("method", "wind", setOf("wind", "blast", "stagger")) ?: return null,
        choice("direction", "fromRight", setOf("fromRight", "fromLeft")) ?: return null)
}

internal fun photoStylizeModeUpdate(params: JsonObject, key: String, value: String): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftStylizeModes(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoStylizeModeValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Unknown filter settings. Correct them in exact parameters.", "إعدادات المرشح غير معروفة. صححها في المعاملات الدقيقة.", "未知滤镜设置，请在精确参数中修正。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: String) = onAction(CraftAction.Parameters(id, photoStylizeModeUpdate(params, key, value).toString()))
        val options = if (id == PHOTO_DIFFUSE) listOf("normal", "darkenOnly", "lightenOnly", "anisotropic") else listOf("wind", "blast", "stagger")
        val labels = if (id == PHOTO_DIFFUSE) listOf(state.text("Normal", "عادي", "正常"), state.text("Darken", "تعتيم", "变暗"), state.text("Lighten", "تفتيح", "变亮"), state.text("Anisotropic", "متباين الاتجاه", "各向异性"))
            else listOf(state.text("Wind", "رياح", "风"), state.text("Blast", "اندفاع", "强风"), state.text("Stagger", "متقطع", "交错"))
        Text(state.text("Method", "الطريقة", "方法"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index, option -> HearthChoiceChip(labels[index], values.mode == option, { update(if (id == PHOTO_DIFFUSE) "mode" else "method", option) }, enabled = enabled) }
        }
        if (values.direction != null) {
            Text(state.text("Direction", "الاتجاه", "方向"), style = HearthType.label, color = HearthColors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HearthChoiceChip(state.text("From left", "من اليسار", "从左"), values.direction == "fromLeft", { update("direction", "fromLeft") }, enabled = enabled)
                HearthChoiceChip(state.text("From right", "من اليمين", "从右"), values.direction == "fromRight", { update("direction", "fromRight") }, enabled = enabled)
            }
        }
        Text(state.text("The seed is preserved in exact parameters. Intensity blends the preview; Apply saves staged filters.", "تبقى البذرة في المعاملات الدقيقة. تمزج الشدة المعاينة ويحفظ التطبيق المرشحات.", "随机种子保留在精确参数中。强度控制预览混合，应用保存暂存滤镜。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
