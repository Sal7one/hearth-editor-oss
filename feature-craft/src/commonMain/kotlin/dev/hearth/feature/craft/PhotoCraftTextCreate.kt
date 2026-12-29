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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthRulerSlider
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val textCreateKeys = setOf("x", "y", "text", "size", "align", "orientation")

internal data class PhotoTextCreate(
    val text: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val align: String,
)

/**
 * Only the represented point-text subset; unknown or complex native attributes stay in Exact
 * parameters.
 */
internal fun photoTextCreateValues(params: JsonObject, width: Int, height: Int): PhotoTextCreate? {
    if (width <= 0 || height <= 0 || params.keys.any { it !in textCreateKeys }) return null
    fun string(key: String, default: String): String? {
        val raw = params[key] ?: return default
        if (raw is JsonNull) return default
        return (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    fun number(key: String, default: Double, min: Double, max: Double): Float? {
        val raw = params[key] ?: return default.toFloat()
        if (raw is JsonNull) return if (key == "size") null else default.toFloat()
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.doubleOrNull?.takeIf { it.isFinite() && it in min..max }?.toFloat()
    }
    val text = string("text", "") ?: return null
    if (text.encodeToByteArray().size > 16_384) return null
    if (params["orientation"] is JsonNull) return null
    val orientation = string("orientation", "horizontal") ?: return null
    if (orientation != "horizontal") return null
    val align = string("align", "left") ?: return null
    if (align !in setOf("left", "center", "right")) return null
    return PhotoTextCreate(
        text,
        number("x", width * 0.1, 0.0, width.toDouble()) ?: return null,
        number("y", height * 0.5, 0.0, height.toDouble()) ?: return null,
        number("size", 12.0, 0.1, 1296.0) ?: return null,
        align,
    )
}

/**
 * Empty simple text creates no layer; keep settings locally instead of recording an invisible edit.
 */
fun photoTypeCreateIsEmpty(params: JsonObject, width: Int, height: Int): Boolean =
    photoTextCreateValues(params, width, height)?.text == ""

internal fun photoTextCreateUpdate(
    params: JsonObject,
    width: Int,
    height: Int,
    text: String? = null,
    x: Int? = null,
    y: Int? = null,
    size: Double? = null,
    align: String? = null,
): JsonObject? {
    val current = photoTextCreateValues(params, width, height) ?: return null
    if (text != null && text.encodeToByteArray().size > 16_384) return null
    if (size != null && (!size.isFinite() || size !in 0.1..1296.0)) return null
    if (align != null && align !in setOf("left", "center", "right")) return null
    return buildJsonObject {
        params.forEach { (key, value) -> put(key, value) }
        if (params["x"] == null || params["x"] is JsonNull) put("x", current.x.toDouble())
        if (params["y"] == null || params["y"] is JsonNull) put("y", current.y.toDouble())
        // Native user-saved type defaults can differ from these displayed values.
        if (params["size"] == null) put("size", current.size.toDouble())
        if (params["align"] == null || params["align"] is JsonNull) put("align", current.align)
        if (params["orientation"] == null) put("orientation", "horizontal")
        text?.let { put("text", it) }
        x?.let { put("x", it.coerceIn(0, width)) }
        y?.let { put("y", it.coerceIn(0, height)) }
        size?.let { put("size", it) }
        align?.let { put("align", it) }
    }
}

internal fun photoTextCreateCanStage(state: CraftWorkspaceState): Boolean =
    state.photo &&
        !state.busy &&
        state.canvasGeometryStable &&
        state.width > 0 &&
        state.height > 0 &&
        (state.draftCount == 0 && state.stagedTools.isEmpty() ||
            state.draftCount == 1 && state.stagedTools == setOf("type.create"))

/** Creates one native point-text layer in the draft; tap or drag freely on the photo to place it. */
@Composable
internal fun PhotoCraftTextCreate(
    state: CraftWorkspaceState,
    tool: CraftTool,
    params: JsonObject,
    enabled: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    if (!state.photo || tool.id != "type.create") return
    val current = photoStyledTextValues(params, state.width, state.height)
    val compatible = photoTextCreateCanStage(state)
    val canEdit = enabled && tool.enabled && tool.previewable && compatible && current != null

    // Initialize readable centered typography on fresh open instead of microscopic 12pt at the edge.
    LaunchedEffect(state.projectId, state.width, state.height, canEdit) {
        if (canEdit && state.parameters[tool.id] == null && state.width > 0 && state.height > 0) {
            val defaultSize = round((min(state.width, state.height) * 0.08).coerceIn(24.0, 140.0))
            val seeded = photoStyledTextUpdate(
                params,
                state.width,
                state.height,
                x = state.width / 2,
                y = state.height / 2,
                size = defaultSize,
                align = "center",
            )?.let { photoTextStyleUpdate(it, state.width, state.height, "color", JsonPrimitive("#ffffff")) ?: it }
            if (seeded != null) onAction(CraftAction.Parameters(tool.id, seeded.toString()))
        }
    }

    fun update(next: JsonObject?) {
        if (next != null) onAction(CraftAction.Parameters(tool.id, next.toString()))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (current == null || !compatible) {
            Text(
                state.text(
                    "Apply or cancel other edits before adding text.",
                    "طبّق التعديلات الأخرى أو ألغِها قبل إضافة النص.",
                    "添加文字前请先应用或取消其他更改。",
                ),
                style = HearthType.caption,
                color = HearthColors.ember,
            )
            return@Column
        }
        HearthTextField(
            current.text,
            { update(photoStyledTextUpdate(params, state.width, state.height, text = it)) },
            state.text("Type text…", "اكتب النص…", "输入文字…"),
            Modifier.fillMaxWidth(),
            enabled = canEdit,
            singleLine = false,
        )
        val sliderMax = if (current.size > 360f) 1296f else 360f
        HearthRulerSlider(
            current.size.coerceIn(8f, sliderMax),
            {
                update(
                    photoStyledTextUpdate(
                        params,
                        state.width,
                        state.height,
                        size = round(it.toDouble()).coerceAtLeast(8.0),
                    )
                )
            },
            state.text("Size", "الحجم", "字号"),
            "${current.size.roundToInt()} pt",
            range = 8f..sliderMax,
            step = 1f,
            enabled = canEdit,
        )
        PhotoCraftTextStyle(
            state = state,
            params = params,
            enabled = canEdit,
            onAction = onAction,
            currentAlign = current.align,
            onAlign = { value ->
                update(photoStyledTextUpdate(params, state.width, state.height, align = value))
            },
            onCenter = {
                update(
                    photoStyledTextUpdate(
                        params,
                        state.width,
                        state.height,
                        x = state.width / 2,
                        y = state.height / 2,
                    )
                )
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.text(
                    "Tap or drag anywhere on the photo to move text freely",
                    "اضغط أو اسحب في أي مكان على الصورة لتحريك النص بحرية",
                    "在照片上任意点按或拖动即可自由移动文字",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}
