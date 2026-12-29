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

const val PHOTO_ROTATE_CANVAS = "image.rotation.arbitrary"

internal data class PhotoRotateCanvasValues(
    val signedDegrees: Float,
    val direction: String,
    val interpolation: String,
)

/** Keep unsupported native angles and interpolation settings intact in Exact parameters. */
internal fun photoRotateCanvasValues(params: JsonObject): PhotoRotateCanvasValues? {
    val angle = when (val value = params["angle"]) {
        null, JsonNull -> 0.0
        is JsonPrimitive -> value.takeUnless { it.isString }?.doubleOrNull ?: return null
        else -> return null
    }
    if (!angle.isFinite() || angle !in -180.0..180.0) return null
    fun option(key: String, fallback: String, allowed: Set<String>): String? = when (val value = params[key]) {
        null, JsonNull -> fallback
        is JsonPrimitive -> value.takeIf { it.isString && it.content in allowed }?.content
        else -> null
    }
    val direction = option("direction", "cw", setOf("cw", "ccw")) ?: return null
    val interpolation = option("interpolation", "bicubic", setOf("bicubic", "bilinear", "nearest")) ?: return null
    return PhotoRotateCanvasValues((if (direction == "cw") angle else -angle).toFloat(), direction, interpolation)
}

fun photoRotateCanvasIsNeutral(params: JsonObject): Boolean = photoRotateCanvasValues(params)?.signedDegrees == 0f

internal fun photoRotateCanvasUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject =
    buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(key, value)
    }

@Composable
internal fun PhotoCraftRotateCanvas(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = photoRotateCanvasValues(params)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (values == null) {
            Text(
                state.text("These rotation settings need Exact parameters and remain unchanged here.", "تحتاج إعدادات التدوير إلى المعاملات الدقيقة وتبقى دون تغيير هنا.", "这些旋转设置需要精确参数；此处不会更改它们。"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        fun update(key: String, value: JsonElement) {
            onAction(CraftAction.Parameters(PHOTO_ROTATE_CANVAS, photoRotateCanvasUpdate(params, key, value).toString()))
        }
        HearthRulerSlider(
            values.signedDegrees,
            { display ->
                val native = if (values.direction == "ccw") -display else display
                update("angle", JsonPrimitive((native * 10).roundToInt() / 10.0))
            },
            state.text("Rotation", "التدوير", "旋转"),
            "${(values.signedDegrees * 10).roundToInt() / 10.0}°",
            range = -180f..180f,
            step = .1f,
            enabled = enabled,
        )
        Text(state.text("Resampling", "إعادة التشكيل", "重采样"), style = HearthType.label, color = HearthColors.textPrimary)
        val options = listOf("bicubic", "bilinear", "nearest")
        val labels = listOf(state.text("Smooth", "ناعم", "平滑"), state.text("Bilinear", "ثنائي الخط", "双线性"), state.text("Nearest", "الأقرب", "最近邻"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index, option ->
                HearthChoiceChip(labels[index], values.interpolation == option, { update("interpolation", JsonPrimitive(option)) }, enabled = enabled)
            }
        }
        Text(
            state.text("Rotates the whole canvas and can expand its dimensions. Existing guides may be removed. Apply saves the preview; Cancel keeps the original.", "يدوّر اللوحة كاملة وقد يوسّع أبعادها. قد تُزال الأدلة الحالية. يحفظ التطبيق المعاينة ويلغيها الإلغاء.", "旋转整个画布可能扩大尺寸，也可能移除现有参考线。应用保存预览，取消保留原图。"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}
