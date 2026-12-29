package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

@Composable
internal fun PhotoCraftGalleryColorControl(
    state: CraftWorkspaceState, name: String, effect: JsonObject, gallery: JsonObject,
    enabled: Boolean, onChange: (JsonObject) -> Unit,
) {
    val keys = photoGalleryColorKeys(name)
    if (keys.isEmpty()) return
    var selected by remember(name) { mutableStateOf(keys.first()) }
    if (selected !in keys) selected = keys.first()
    fun label(key: String) = when (key) {
        "foreground" -> state.text("Foreground", "المقدمة", "前景色")
        "background" -> state.text("Background", "الخلفية", "背景色")
        "color" -> state.text("Color to remove", "اللون المراد إزالته", "要移除的颜色")
        else -> state.text("Glow color", "لون التوهج", "发光颜色")
    }
    val color = photoGalleryColor(effect, gallery, selected)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(state.text("Effect colors", "ألوان التأثير", "效果颜色"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            keys.forEach { key -> HearthChoiceChip(label(key), selected == key, { selected = key }, enabled = enabled) }
        }
        when (color) {
            PhotoGalleryColor.Unsupported -> Text(state.text("Custom color format is preserved in Exact parameters; simple color editing is unavailable.", "يُحفظ تنسيق اللون المخصص في المعاملات الدقيقة ولا يتوفر التعديل المبسط.", "自定义颜色格式保留在精确参数中，简单颜色编辑不可用。"), style = HearthType.caption, color = HearthColors.ember)
            PhotoGalleryColor.SessionDefault -> Text(state.text("Uses the current session color. Choose a swatch to set an explicit color for this effect.", "يستخدم لون الجلسة الحالي. اختر لوناً لتحديد لون صريح لهذا التأثير.", "使用当前会话颜色。请选择色块，为此效果设置明确颜色。"), style = HearthType.caption, color = HearthColors.textSecondary)
            is PhotoGalleryColor.Known -> if (color.inherited) Text(state.text("Uses an inherited or default color until you change it here.", "يستخدم لوناً موروثاً أو افتراضياً حتى تغييره هنا.", "更改前使用继承或默认颜色。"), style = HearthType.caption, color = HearthColors.textSecondary)
        }
        val palette = listOf("#000000" to Color(0xff000000), "#ffffff" to Color(0xffffffff), "#ff7845" to Color(0xffff7845),
            "#e3379f" to Color(0xffe3379f), "#3769e8" to Color(0xff3769e8), "#a4e967" to Color(0xffa4e967))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            palette.forEach { (hex, swatch) ->
                val currentMatches = color is PhotoGalleryColor.Known && color.channels.take(3).map { (it.doubleOrNull!! * 255).roundToInt() } ==
                    listOf(hex.substring(1, 3).toInt(16), hex.substring(3, 5).toInt(16), hex.substring(5, 7).toInt(16))
                androidx.compose.foundation.layout.Box(
                    Modifier.size(38.dp).clip(CircleShape).background(swatch)
                        .border(if (currentMatches) 3.dp else 1.dp, if (currentMatches) HearthColors.ember else HearthColors.textSecondary, CircleShape)
                        .clickable(enabled = enabled && color != PhotoGalleryColor.Unsupported) {
                            val chosen = photoGalleryColor(JsonObject(mapOf(selected to JsonPrimitive(hex))), JsonObject(emptyMap()), selected) as PhotoGalleryColor.Known
                            val channels = chosen.channels.toMutableList()
                            if (color is PhotoGalleryColor.Known) channels[3] = color.channels[3]
                            onChange(photoGalleryColorUpdate(effect, selected, channels))
                        }.semantics { contentDescription = "${label(selected)} $hex" }
                ) {}
            }
        }
        if (color is PhotoGalleryColor.Known) {
            val labels = listOf(state.text("Red", "أحمر", "红"), state.text("Green", "أخضر", "绿"), state.text("Blue", "أزرق", "蓝"))
            color.channels.take(3).forEachIndexed { index, channel ->
                val value = channel.doubleOrNull!!.toFloat()
                HearthRulerSlider(value, { raw ->
                    val next = color.channels.toMutableList()
                    next[index] = JsonPrimitive((raw * 100).roundToInt() / 100.0)
                    onChange(photoGalleryColorUpdate(effect, selected, next))
                }, labels[index], "${(value * 100).roundToInt()}%", range = 0f..1f, step = .01f, enabled = enabled)
            }
        }
    }
}
