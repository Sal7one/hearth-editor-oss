package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthButton
import dev.hearth.core.ui.HearthButtonVariant
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import kotlin.math.round
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private data class ShadowField(
    val key: String,
    val nativeDefault: Double,
    val min: Double,
    val max: Double,
    val step: Float,
)

private val shadowFields =
    listOf(
        ShadowField("shadowAmount", 35.0, 0.0, 100.0, 1f),
        ShadowField("shadowTone", 50.0, 0.0, 100.0, 1f),
        ShadowField("shadowRadius", 30.0, 0.0, 2500.0, 1f),
        ShadowField("highlightAmount", 0.0, 0.0, 100.0, 1f),
        ShadowField("highlightTone", 50.0, 0.0, 100.0, 1f),
        ShadowField("highlightRadius", 30.0, 0.0, 2500.0, 1f),
        ShadowField("color", 20.0, -100.0, 100.0, 1f),
        ShadowField("midtone", 0.0, -100.0, 100.0, 1f),
        ShadowField("blackClip", 0.01, 0.0, 50.0, 0.01f),
        ShadowField("whiteClip", 0.01, 0.0, 50.0, 0.01f),
    )

/** Explicit no-effect starting values; upstream's omitted values would apply a visible change. */
fun photoShadowsHighlightsNeutralDefaults(): JsonObject = buildJsonObject {
    shadowFields.forEach { field ->
        val value =
            if (
                field.key in
                    setOf("shadowAmount", "highlightAmount", "midtone", "blackClip", "whiteClip")
            )
                0.0
            else field.nativeDefault
        put(field.key, value)
    }
}

/** Fail closed for malformed typed values; PhotoCraft remains responsible for processing. */
internal fun photoShadowsHighlightsValues(params: JsonObject): Map<String, Float>? {
    val values = linkedMapOf<String, Float>()
    for (field in shadowFields) {
        val raw: JsonElement? = params[field.key]
        val number =
            if (raw == null || raw is JsonNull) field.nativeDefault
            else {
                val primitive = raw as? JsonPrimitive ?: return null
                if (primitive.isString) return null
                primitive.doubleOrNull?.takeIf { it.isFinite() } ?: return null
            }
        values[field.key] = number.coerceIn(field.min, field.max).toFloat()
    }
    return values
}

/** No-op only when every effect and clipping amount is zero and no unknown fields exist. */
fun photoShadowsHighlightsIsNeutral(params: JsonObject): Boolean {
    if (params.keys.any { key -> shadowFields.none { it.key == key } }) return false
    val values = photoShadowsHighlightsValues(params) ?: return false
    return listOf("shadowAmount", "highlightAmount", "midtone", "blackClip", "whiteClip").all {
        values[it] == 0f
    }
}

internal fun photoShadowsHighlightsUpdate(
    params: JsonObject,
    key: String,
    value: Double,
): JsonObject? {
    val field = shadowFields.firstOrNull { it.key == key } ?: return null
    if (!value.isFinite() || photoShadowsHighlightsValues(params) == null) return null
    return buildJsonObject {
        params.forEach { (name, existing) -> put(name, existing) }
        put(key, value.coerceIn(field.min, field.max))
    }
}

internal fun photoShadowsHighlightsReset(params: JsonObject): JsonObject = buildJsonObject {
    params.forEach { (key, value) -> put(key, value) }
    photoShadowsHighlightsNeutralDefaults().forEach { (key, value) -> put(key, value) }
}

/** Three compact pages; all changes are native draft parameters, never a direct commit. */
@Composable
internal fun PhotoCraftShadowsHighlights(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "image.adjustments.shadowsHighlights"
    val current = photoShadowsHighlightsValues(params)
    var section by rememberSaveable(state.projectId) { mutableIntStateOf(0) }
    val sections =
        listOf(
            state.text("Shadows", "الظلال", "阴影"),
            state.text("Highlights", "الإضاءات", "高光"),
            state.text("Finishing", "اللمسات", "细节"),
        )
    val labels =
        mapOf(
            "shadowAmount" to state.text("Amount", "المقدار", "数量"),
            "shadowTone" to state.text("Tone", "الدرجة", "色调"),
            "shadowRadius" to state.text("Radius", "نصف القطر", "半径"),
            "highlightAmount" to state.text("Amount", "المقدار", "数量"),
            "highlightTone" to state.text("Tone", "الدرجة", "色调"),
            "highlightRadius" to state.text("Radius", "نصف القطر", "半径"),
            "color" to state.text("Color", "اللون", "颜色"),
            "midtone" to state.text("Midtone contrast", "تباين الدرجات الوسطى", "中间调对比度"),
            "blackClip" to state.text("Black clip", "قص الأسود", "黑色裁剪"),
            "whiteClip" to state.text("White clip", "قص الأبيض", "白色裁剪"),
        )
    val shown =
        when (section) {
            0 -> shadowFields.take(3)
            1 -> shadowFields.drop(3).take(3)
            else -> shadowFields.drop(6)
        }
    fun update(next: JsonObject) = onAction(CraftAction.Parameters(id, next.toString()))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current == null) {
            Text(
                state.text(
                    "These values are invalid. Reset them to continue.",
                    "القيم غير صالحة. أعد ضبطها للمتابعة.",
                    "这些值无效，请重置后继续。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEachIndexed { index, label ->
                    HearthChoiceChip(
                        label,
                        section == index,
                        { section = index },
                        enabled = enabled,
                    )
                }
            }
            shown.forEach { field ->
                val amount = current.getValue(field.key)
                HearthRulerSlider(
                    amount,
                    { value ->
                        photoShadowsHighlightsUpdate(
                                params,
                                field.key,
                                round(value.toDouble() * 100) / 100,
                            )
                            ?.let(::update)
                    },
                    labels.getValue(field.key),
                    amount.toString(),
                    range = field.min.toFloat()..field.max.toFloat(),
                    step = field.step,
                    enabled = enabled,
                )
            }
        }
        HearthButton(
            state.text("Reset", "إعادة الضبط", "重置"),
            { update(photoShadowsHighlightsReset(params)) },
            enabled = enabled,
            compact = true,
            variant = HearthButtonVariant.Quiet,
        )
    }
}
