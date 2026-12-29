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

internal const val PHOTO_GRADIENT_MAP = "image.adjustments.gradientMap"
private val gradientMapPresets = listOf(
    Triple("Mono", "#000000", "#ffffff"), Triple("Sepia", "#271609", "#efd9a4"),
    Triple("Sunset", "#321253", "#ffba66"), Triple("Ocean", "#071b46", "#89e7df"),
)
internal data class PhotoGradientMapValues(val dark: String, val light: String, val reverse: Boolean, val dither: Boolean)

/** Represent only two endpoint colors; keep arbitrary native stop lists in exact parameters. */
internal fun photoGradientMapValues(params: JsonObject): PhotoGradientMapValues? {
    fun flag(key: String): Boolean? = when (val v = params[key]) {
        null, JsonNull -> false
        is JsonPrimitive -> v.takeUnless { it.isString }?.booleanOrNull
        else -> null
    }
    val stops = params["stops"]
    val colors = if (stops == null || stops is JsonNull) listOf("#000000", "#ffffff") else {
        val array = (stops as? JsonArray)?.takeIf { it.size == 2 } ?: return null
        array.mapIndexed { index, item ->
            val pair = (item as? JsonArray)?.takeIf { it.size == 2 } ?: return null
            val location = (pair[0] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
            if (!location.isFinite() || location != index.toDouble()) return null
            val color = (pair[1] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            if (!Regex("^#[0-9a-fA-F]{6}$").matches(color)) return null
            color.lowercase()
        }
    }
    return PhotoGradientMapValues(colors[0], colors[1], flag("reverse") ?: return null, flag("dither") ?: return null)
}

internal fun photoGradientMapUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject? {
    if (key !in setOf("stops", "reverse", "dither") || photoGradientMapValues(params) == null) return null
    return buildJsonObject { params.forEach { (k, v) -> put(k, v) }; put(key, value) }
        .takeIf { photoGradientMapValues(it) != null }
}

@Composable
internal fun PhotoCraftGradientMap(state: CraftWorkspaceState, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoGradientMapValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (values == null) {
            Text(state.text("Custom gradient stops need exact parameters; they are preserved.", "تتطلب نقاط التدرج المخصصة المعاملات الدقيقة وتبقى محفوظة.", "自定义渐变节点需要精确参数，现有设置会保留。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = photoGradientMapUpdate(params, key, value)?.let { onAction(CraftAction.Parameters(PHOTO_GRADIENT_MAP, it.toString())) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            gradientMapPresets.forEach { (label, dark, light) ->
                HearthChoiceChip(label, values.dark == dark && values.light == light, {
                    update("stops", JsonArray(listOf(JsonArray(listOf(JsonPrimitive(0), JsonPrimitive(dark))), JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(light))))))
                }, enabled = enabled)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Reverse", "عكس", "反转"), values.reverse, { update("reverse", JsonPrimitive(!values.reverse)) }, enabled = enabled)
            HearthChoiceChip(state.text("Dither", "تنقيط", "抖动"), values.dither, { update("dither", JsonPrimitive(!values.dither)) }, enabled = enabled)
        }
        Text(state.text("Intensity below blends the color map. Apply saves staged edits; Cancel discards them.", "تمزج الشدة أدناه خريطة الألوان. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "下方强度控制颜色映射混合。应用保存暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
