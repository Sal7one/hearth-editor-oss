package dev.hearth.feature.craft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import kotlinx.serialization.json.*

internal const val PHOTO_TWIRL = "filter.distort.twirl"
internal const val PHOTO_PINCH = "filter.distort.pinch"
internal const val PHOTO_SPHERIZE = "filter.distort.spherize"
internal val photoDistortControls = setOf(PHOTO_TWIRL, PHOTO_PINCH, PHOTO_SPHERIZE)
internal data class PhotoDistortValues(val amount: Float, val mode: String?)

/** Native defaults and strict new-command limits from PhotoCraft filters and validation. */
internal fun photoDistortValues(id: String, params: JsonObject): PhotoDistortValues? {
    val (key, default, maximum) = when (id) {
        PHOTO_TWIRL -> Triple("angle", 50.0, 999.0)
        PHOTO_PINCH -> Triple("amount", 50.0, 100.0)
        PHOTO_SPHERIZE -> Triple("amount", 100.0, 100.0)
        else -> return null
    }
    val amount = when (val element = params[key]) {
        null -> default
        is JsonPrimitive -> element.takeUnless { it.isString }?.doubleOrNull ?: return null
        else -> return null
    }.takeIf { it.isFinite() && it in -maximum..maximum }?.toFloat() ?: return null
    val mode = if (id == PHOTO_SPHERIZE) {
        val value = when (val element = params["mode"]) {
            null -> "normal"
            is JsonPrimitive -> element.takeIf { it.isString }?.content ?: return null
            else -> return null
        }
        value.takeIf { it in setOf("normal", "horizontalOnly", "verticalOnly") } ?: return null
    } else null
    return PhotoDistortValues(amount, mode)
}

internal fun photoDistortUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject = buildJsonObject {
    params.forEach { (name, previous) -> put(name, previous) }
    put(key, value)
}

@Composable
internal fun PhotoCraftDistort(state: CraftWorkspaceState, id: String, params: JsonObject, enabled: Boolean, onAction: (CraftAction) -> Unit) {
    val values = photoDistortValues(id, params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(state.text("Distortion settings need exact parameters.", "تحتاج إعدادات التشويه إلى المعاملات الدقيقة.", "扭曲设置需要精确参数。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        fun update(key: String, value: JsonElement) = onAction(CraftAction.Parameters(id, photoDistortUpdate(params, key, value).toString()))
        val twirl = id == PHOTO_TWIRL
        val max = if (twirl) 999f else 100f
        HearthRulerSlider(values.amount, { update(if (twirl) "angle" else "amount", JsonPrimitive(it.roundToInt())) },
            if (twirl) state.text("Angle", "الزاوية", "角度") else state.text("Amount", "المقدار", "数量"),
            "${values.amount}${if (twirl) "°" else "%"}", range = -max..max, step = 1f, enabled = enabled)
        if (id == PHOTO_SPHERIZE) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("normal" to state.text("Both", "كلاهما", "双向"), "horizontalOnly" to state.text("Horizontal", "أفقي", "水平"), "verticalOnly" to state.text("Vertical", "عمودي", "垂直")).forEach { (mode, label) ->
                HearthChoiceChip(label, values.mode == mode, { update("mode", JsonPrimitive(mode)) }, enabled = enabled)
            }
        }
        Text(state.text("Intensity below blends this distortion. Apply saves staged edits; Cancel discards them.", "تمزج الشدة أدناه التشويه. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "下方强度控制扭曲混合。应用保存暂存编辑，取消则丢弃。"), style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
