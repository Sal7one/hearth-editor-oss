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

const val PHOTO_COLOR_DECONTAMINATE = "layer.matting.colorDecontaminate"

/** PhotoCraft defaults to full strength; new Hearth drafts must instead begin unchanged. */
fun photoColorDecontaminateNeutralDefaults(): JsonObject = buildJsonObject { put("amount", 0) }

internal data class PhotoColorDecontaminateValues(val amount: Float, val radius: Float)

/** This native command targets the active raster layer; never imply that other targets are honored. */
internal fun photoColorDecontaminateValues(params: JsonObject): PhotoColorDecontaminateValues? {
    if (params.keys.any { it !in setOf("amount", "radius") }) return null
    fun number(key: String, fallback: Float, range: ClosedFloatingPointRange<Double>): Float? {
        val value = params[key] ?: return fallback
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it in range }?.toFloat()
    }
    return PhotoColorDecontaminateValues(
        number("amount", 100f, 0.0..100.0) ?: return null,
        number("radius", 4f, 1.0..100.0) ?: return null,
    )
}

fun photoColorDecontaminateIsValid(params: JsonObject): Boolean =
    photoColorDecontaminateValues(params) != null

fun photoColorDecontaminateIsNeutral(params: JsonObject): Boolean =
    photoColorDecontaminateValues(params)?.amount == 0f

internal fun photoColorDecontaminateUpdate(params: JsonObject, key: String, value: JsonElement): JsonObject =
    buildJsonObject {
        params.forEach { (name, previous) -> put(name, previous) }
        put(key, value)
    }

@Composable
internal fun PhotoCraftColorDecontaminate(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val values = photoColorDecontaminateValues(params)
    val target = state.photoLayerBlendTarget?.takeIf { it.kind == "Pixel" }
    val selectionSafe = state.photoSelectionContext?.hasSelection == false
    val compatible = state.draftCount == 0 && state.stagedTools.isEmpty() ||
        state.draftCount == 1 && state.stagedTools == setOf(PHOTO_COLOR_DECONTAMINATE)
    val controlsEnabled = enabled && target != null && selectionSafe && compatible && state.canvasGeometryStable
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (target == null || !selectionSafe) {
            Text(state.text("Select one pixel layer in composite view and clear the selection first.",
                "اختر طبقة بكسل واحدة في العرض المركب وألغِ التحديد أولاً.", "请在复合视图中选择一个像素图层并先清除选区。"), style = HearthType.caption, color = HearthColors.ember)
            return@Column
        }
        Text(state.text("Target: ${target.layer.name}", "الطبقة: ${target.layer.name}", "目标：${target.layer.name}"),
            style = HearthType.label, color = HearthColors.textPrimary)
        if (!compatible) Text(state.text("Apply or cancel the other edits first.", "طبّق التعديلات الأخرى أو ألغِها أولاً.", "请先应用或取消其他编辑。"), style = HearthType.caption, color = HearthColors.ember)
        if (values == null) {
            Text(
                state.text("These settings need Exact parameters and remain unchanged here.", "تحتاج هذه الإعدادات إلى المعاملات الدقيقة وتبقى دون تغيير هنا.", "这些设置需要精确参数；此处不会更改它们。"),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        fun update(key: String, value: Float) {
            onAction(CraftAction.Parameters(PHOTO_COLOR_DECONTAMINATE,
                photoColorDecontaminateUpdate(params, key, JsonPrimitive(value.roundToInt())).toString()))
        }
        HearthRulerSlider(values.amount, { update("amount", it) },
            state.text("Fringe correction", "تصحيح لون الحواف", "边缘颜色校正"), "${values.amount.roundToInt()}%",
            range = 0f..100f, step = 1f, enabled = controlsEnabled)
        HearthRulerSlider(values.radius, { update("radius", it) },
            state.text("Sample radius", "نطاق أخذ العينات", "取样半径"), "${values.radius.roundToInt()} px",
            range = 1f..100f, step = 1f, enabled = controlsEnabled)
        Text(
            state.text("Moves fringe colors near partially transparent edges toward colors from nearby opaque pixels on the active layer. Fully opaque images may show no change. Apply saves the preview; Cancel discards it.",
                "يصحح ألوان الحواف شبه الشفافة باستخدام ألوان قريبة معتمة في الطبقة النشطة. قد لا تتغير الصور المعتمة بالكامل. يحفظ التطبيق المعاينة ويلغيها الإلغاء.",
                "使用活动图层中附近不透明像素的颜色校正半透明边缘。完全不透明的图像可能没有变化。应用保存预览，取消则丢弃。"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}
