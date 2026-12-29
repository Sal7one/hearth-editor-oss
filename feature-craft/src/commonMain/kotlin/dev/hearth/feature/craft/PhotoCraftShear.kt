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

const val PHOTO_SHEAR = "filter.distort.shear"

internal data class PhotoShearValues(val amount: Float, val undefinedAreas: String)

/** Never replace or reinterpret a native custom point curve with the simple bend slider. */
internal fun photoShearValues(params: JsonObject): PhotoShearValues? {
    if (params["points"] != null && params["points"] !is JsonNull) return null
    val amount = when (val value = params["amount"]) {
        null, JsonNull -> 0.0
        is JsonPrimitive -> value.takeUnless { it.isString }?.doubleOrNull ?: return null
        else -> return null
    }
    if (!amount.isFinite() || amount !in -100.0..100.0) return null
    val edge = when (val value = params["undefinedAreas"]) {
        null, JsonNull -> "wrap"
        is JsonPrimitive -> value.takeIf { it.isString }?.content ?: return null
        else -> return null
    }
    if (edge !in setOf("wrap", "repeat")) return null
    return PhotoShearValues(amount.toFloat(), edge)
}

/** The default three-point curve with zero bend maps every row to its original position. */
fun photoShearIsNeutral(params: JsonObject): Boolean = photoShearValues(params)?.amount == 0f

internal fun photoShearUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject =
    buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(key, value)
    }

@Composable
internal fun PhotoCraftShear(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = photoShearValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(
                state.text("Custom shear curves or invalid settings need Exact parameters; they remain unchanged here.", "تتطلب منحنيات القص المخصصة أو الإعدادات غير الصالحة المعاملات الدقيقة وتبقى دون تغيير هنا.", "自定义剪切曲线或无效设置需要精确参数；此处不会更改它们。"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        fun update(key: String, value: JsonElement) {
            onAction(CraftAction.Parameters(PHOTO_SHEAR, photoShearUpdate(params, key, value).toString()))
        }
        HearthRulerSlider(
            values.amount,
            { update("amount", JsonPrimitive(it.roundToInt())) },
            state.text("Center bend", "انحناء المنتصف", "中心弯曲"),
            "${values.amount.roundToInt()}%",
            range = -100f..100f,
            step = 1f,
            enabled = enabled,
        )
        Text(state.text("Fill exposed edges", "ملء الحواف المكشوفة", "填充露出的边缘"), style = HearthType.label, color = HearthColors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthChoiceChip(state.text("Wrap", "التفاف", "环绕"), values.undefinedAreas == "wrap", { update("undefinedAreas", JsonPrimitive("wrap")) }, enabled = enabled)
            HearthChoiceChip(state.text("Extend edge", "تمديد الحافة", "延伸边缘"), values.undefinedAreas == "repeat", { update("undefinedAreas", JsonPrimitive("repeat")) }, enabled = enabled)
        }
        Text(
            state.text("Zero leaves the image unchanged. Apply saves staged edits; Cancel discards them.", "الصفر يترك الصورة دون تغيير. يحفظ التطبيق التعديلات ويلغيها الإلغاء.", "零值不改变图像。应用保存暂存编辑，取消则丢弃。"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}
