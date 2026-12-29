package dev.hearth.feature.craft

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.LocalHearthReducedMotion
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal data class PhotoSelectionDraft(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val mode: String,
    val ellipse: Boolean,
    val antiAlias: Boolean,
    val feather: Float,
)

private val selectionModes = setOf("replace", "add", "subtract", "intersect")
private val selectionKeys =
    setOf("x", "y", "width", "height", "mode", "ellipse", "antiAlias", "feather")

/** Only show geometry we can map exactly onto the committed canvas. */
internal fun photoSelectionDraft(
    params: JsonObject,
    width: Int,
    height: Int,
): PhotoSelectionDraft? {
    if (width <= 0 || height <= 0 || params.keys.any { it !in selectionKeys }) return null
    fun int(key: String): Int? =
        (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    fun bool(key: String, fallback: Boolean): Boolean? {
        val raw = params[key] ?: return fallback
        if (raw is JsonNull) return fallback
        return (raw as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    }
    val x = int("x") ?: return null
    val y = int("y") ?: return null
    val w = int("width") ?: return null
    val h = int("height") ?: return null
    if (x < 0 || y < 0 || w <= 0 || h <= 0 || x.toLong() + w > width || y.toLong() + h > height)
        return null
    val rawMode = params["mode"]
    val mode =
        if (rawMode == null || rawMode is JsonNull) "replace"
        else (rawMode as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (mode !in selectionModes) return null
    val rawFeather = params["feather"]
    val feather =
        if (rawFeather == null || rawFeather is JsonNull) 0.0
        else (rawFeather as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    if (!feather.isFinite() || feather !in 0.0..1000.0) return null
    return PhotoSelectionDraft(
        x,
        y,
        w,
        h,
        mode,
        bool("ellipse", false) ?: return null,
        bool("antiAlias", true) ?: return null,
        feather.toFloat(),
    )
}

internal fun photoSelectionUpdate(
    params: JsonObject,
    width: Int,
    height: Int,
    mode: String? = null,
    ellipse: Boolean? = null,
    antiAlias: Boolean? = null,
    feather: Int? = null,
): JsonObject? {
    if (
        photoSelectionDraft(params, width, height) == null ||
            (mode != null && mode !in selectionModes)
    )
        return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        mode?.let { put("mode", it) }
        ellipse?.let { put("ellipse", it) }
        antiAlias?.let { put("antiAlias", it) }
        feather?.let { put("feather", it.coerceIn(0, 1000)) }
    }
}

/** Drawn after the image in the same fitted preview Box; never a claim of the resulting mask. */
@Composable
internal fun PhotoCraftSelectionOverlay(state: CraftWorkspaceState, modifier: Modifier = Modifier) {
    if (
        !state.photo ||
            !state.canvasGeometryStable ||
            "select.rect" !in state.stagedTools
    )
        return
    val image = state.image ?: return
    if (
        state.width <= 0 ||
            state.height <= 0 ||
            abs(image.width.toFloat() / image.height - state.width.toFloat() / state.height) >=
                0.01f
    )
        return
    val draft =
        state.parameters["select.rect"]?.let(::parseCraftParameters)?.let {
            photoSelectionDraft(it, state.width, state.height)
        } ?: return
    val reducedMotion = LocalHearthReducedMotion.current
    val marchProgress = if (reducedMotion) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "draft marching ants")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "draft ants phase",
        )
        value
    }
    Canvas(modifier) {
        val scale = min(size.width / state.width, size.height / state.height)
        val origin =
            Offset(
                (size.width - state.width * scale) / 2f,
                (size.height - state.height * scale) / 2f,
            )
        val topLeft = origin + Offset(draft.x * scale, draft.y * scale)
        val bounds = Size(draft.width * scale, draft.height * scale)
        val cyclePx = 14.dp.toPx()
        val phasePx = marchProgress * cyclePx
        val emberDash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), phase = phasePx)
        val whiteDash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 10.dp.toPx()), phase = phasePx + 4.dp.toPx())
        if (draft.ellipse) {
            drawOval(HearthColors.ember.copy(alpha = 0.07f), topLeft, bounds)
            drawOval(Color.Black.copy(alpha = 0.85f), topLeft, bounds, style = Stroke(width = 3.5.dp.toPx()))
            drawOval(HearthColors.ember, topLeft, bounds, style = Stroke(width = 2.dp.toPx(), pathEffect = emberDash))
            drawOval(Color.White, topLeft, bounds, style = Stroke(width = 1.5.dp.toPx(), pathEffect = whiteDash))
        } else {
            drawRect(HearthColors.ember.copy(alpha = 0.07f), topLeft, bounds)
            drawRect(Color.Black.copy(alpha = 0.85f), topLeft, bounds, style = Stroke(width = 3.5.dp.toPx()))
            drawRect(HearthColors.ember, topLeft, bounds, style = Stroke(width = 2.dp.toPx(), pathEffect = emberDash))
            drawRect(Color.White, topLeft, bounds, style = Stroke(width = 1.5.dp.toPx(), pathEffect = whiteDash))
        }
    }
}

/** Show after `select.rect` geometry has been drawn; options edit that same native draft. */
@Composable
internal fun PhotoCraftSelectionControls(
    state: CraftWorkspaceState,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val id = "select.rect"
    val draft = photoSelectionDraft(params, state.width, state.height)
    fun update(next: JsonObject?) {
        if (next != null) onAction(CraftAction.Parameters(id, next.toString()))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (draft == null) {
            Text(
                state.text(
                    "Draw a selection on the image first, or review custom geometry in Exact parameters.",
                    "ارسم تحديداً على الصورة أولاً أو راجع الإحداثيات في المعاملات الدقيقة.",
                    "请先在图像上绘制选区，或在精确参数中查看自定义几何。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            return@Column
        }
        val modes =
            listOf(
                "replace" to state.text("Replace", "استبدال", "替换"),
                "add" to state.text("Add", "إضافة", "添加"),
                "subtract" to state.text("Subtract", "طرح", "减去"),
                "intersect" to state.text("Intersect", "تقاطع", "交集"),
            )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            modes.forEach { (id, label) ->
                HearthChoiceChip(
                    label,
                    draft.mode == id,
                    { update(photoSelectionUpdate(params, state.width, state.height, mode = id)) },
                    enabled = enabled,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HearthChoiceChip(
                state.text("Rectangle", "مستطيل", "矩形"),
                !draft.ellipse,
                {
                    update(photoSelectionUpdate(params, state.width, state.height, ellipse = false))
                },
                enabled = enabled,
            )
            HearthChoiceChip(
                state.text("Ellipse", "بيضاوي", "椭圆"),
                draft.ellipse,
                { update(photoSelectionUpdate(params, state.width, state.height, ellipse = true)) },
                enabled = enabled,
            )
        }
        if (draft.ellipse)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.text("Smooth edge", "حافة ناعمة", "平滑边缘"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Switch(
                    draft.antiAlias,
                    {
                        update(
                            photoSelectionUpdate(params, state.width, state.height, antiAlias = it)
                        )
                    },
                    enabled = enabled,
                )
            }
        HearthRulerSlider(
            draft.feather,
            {
                update(
                    photoSelectionUpdate(
                        params,
                        state.width,
                        state.height,
                        feather = it.roundToInt(),
                    )
                )
            },
            state.text("Feather", "التنعيم", "羽化"),
            "${draft.feather} px",
            range = 0f..1000f,
            step = 1f,
            enabled = enabled,
        )
        Text(
            state.text(
                "Outline shows the new shape; combined and feathered masks may differ.",
                "يظهر الحد الشكل الجديد؛ قد يختلف القناع المدمج أو الناعم.",
                "轮廓显示新形状；合并或羽化后的蒙版可能不同。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    }
}
