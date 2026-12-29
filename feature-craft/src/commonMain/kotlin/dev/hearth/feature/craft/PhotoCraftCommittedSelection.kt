package dev.hearth.feature.craft

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.LocalHearthReducedMotion
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

data class PhotoCraftSelectionBounds(val x: Int, val y: Int, val width: Int, val height: Int)

/** PhotoCraft reports selection content bounds, not the actual mask or its shape. */
fun photoCraftCommittedSelectionBounds(snapshot: JsonObject): PhotoCraftSelectionBounds? {
    fun int(value: kotlinx.serialization.json.JsonElement?): Int? =
        (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    val selected =
        (snapshot["hasSelection"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            ?: return null
    if (!selected) return null
    val width = int(snapshot["width"]) ?: return null
    val height = int(snapshot["height"]) ?: return null
    val bounds = snapshot["selectionBounds"] as? JsonArray ?: return null
    if (width <= 0 || height <= 0 || bounds.size != 4) return null
    val x = int(bounds[0]) ?: return null
    val y = int(bounds[1]) ?: return null
    val w = int(bounds[2]) ?: return null
    val h = int(bounds[3]) ?: return null
    // Outside/empty bounds require the actual native mask; do not infer a clipped mask.
    if (x < 0 || y < 0 || w <= 0 || h <= 0 || x.toLong() + w > width || y.toLong() + h > height)
        return null
    return PhotoCraftSelectionBounds(x, y, w, h)
}

/** High-contrast animated marching-ants selection indicator; stays visible during non-geometry drafts. */
@Composable
internal fun PhotoCraftCommittedSelection(
    state: CraftWorkspaceState,
    bounds: PhotoCraftSelectionBounds?,
    committedFrameRevision: String?,
    modifier: Modifier = Modifier,
) {
    if (
        !state.photo ||
            state.busy ||
            !state.canvasGeometryStable ||
            "select.deselect" in state.stagedTools ||
            bounds == null ||
            state.image == null ||
            committedFrameRevision == null ||
            committedFrameRevision != state.revision ||
            state.width <= 0 ||
            state.height <= 0
    )
        return
    if (
        abs(
            state.image.width.toFloat() / state.image.height - state.width.toFloat() / state.height
        ) >= 0.01f
    )
        return
    val reducedMotion = LocalHearthReducedMotion.current
    val marchProgress = if (reducedMotion) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "marching ants")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ants phase",
        )
        value
    }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val scale = min(size.width / state.width, size.height / state.height)
            val origin =
                Offset(
                    (size.width - state.width * scale) / 2f,
                    (size.height - state.height * scale) / 2f,
                )
            val topLeft = origin + Offset(bounds.x * scale, bounds.y * scale)
            val rectangle = Size(bounds.width * scale, bounds.height * scale)
            val cyclePx = 14.dp.toPx()
            val phasePx = marchProgress * cyclePx
            // Subtle warm tint + high-contrast dark halo + smoothly marching ember/white ants
            drawRect(HearthColors.ember.copy(alpha = 0.07f), topLeft, rectangle)
            drawRect(Color.Black.copy(alpha = 0.85f), topLeft, rectangle, style = Stroke(width = 3.5.dp.toPx()))
            drawRect(
                HearthColors.ember,
                topLeft,
                rectangle,
                style =
                    Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), phase = phasePx),
                    ),
            )
            drawRect(
                Color.White,
                topLeft,
                rectangle,
                style =
                    Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 10.dp.toPx()), phase = phasePx + 4.dp.toPx()),
                    ),
            )
        }
    }
}
