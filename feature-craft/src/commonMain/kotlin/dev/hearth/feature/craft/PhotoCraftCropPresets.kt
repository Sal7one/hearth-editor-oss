package dev.hearth.feature.craft

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private val cropRatios = listOf(1 to 1, 4 to 5, 3 to 2, 16 to 9, 9 to 16)

/** Center a rectangle within the committed canvas. Arithmetic stays integer and overflow-safe. */
internal fun photoCraftCropRectangle(
    width: Int,
    height: Int,
    ratioWidth: Int,
    ratioHeight: Int,
): PhotoRectangle? {
    if (width <= 0 || height <= 0 || ratioWidth <= 0 || ratioHeight <= 0) return null
    val (w, h) =
        if (width.toLong() * ratioHeight > height.toLong() * ratioWidth) {
            val cropped =
                ((height.toLong() * ratioWidth + ratioHeight / 2) / ratioHeight)
                    .coerceIn(1, width.toLong())
                    .toInt()
            cropped to height
        } else {
            val cropped =
                ((width.toLong() * ratioHeight + ratioWidth / 2) / ratioWidth)
                    .coerceIn(1, height.toLong())
                    .toInt()
            width to cropped
        }
    return PhotoRectangle((width - w) / 2, (height - h) / 2, w, h)
}

/** Replace only the rectangle; preserve PhotoCraft's other crop options. */
internal fun photoCraftCropParameters(existing: JsonObject, rectangle: PhotoRectangle): JsonObject =
    buildJsonObject {
        existing.forEach { (key, value) -> put(key, value) }
        put("x", rectangle.x)
        put("y", rectangle.y)
        put("width", rectangle.width)
        put("height", rectangle.height)
    }

internal fun photoCropCanReplace(stagedTools: Set<String>): Boolean = stagedTools.none { id ->
    val normalized = id.lowercase()
    normalized != "image.crop" &&
        (normalized.startsWith("image.crop") ||
            normalized.startsWith("image.imagesize") ||
            normalized.startsWith("image.canvassize") ||
            normalized.startsWith("image.imagerotation.") ||
            normalized.contains("rotatecanvas") ||
            normalized.contains("perspectivecrop") ||
            normalized.startsWith("edit.transform"))
}

/** Draft-only crop presets; the native PhotoCraft operation is committed only on Apply. */
@Composable
internal fun PhotoCraftCropPresets(
    state: CraftWorkspaceState,
    tool: CraftTool,
    onAction: (CraftAction) -> Unit,
) {
    if (!state.photo || tool.id != "image.crop") return
    val raw = state.parameters[tool.id] ?: craftDefaultParameters(tool.parameters)
    val params = parseCraftParameters(raw)
    val compatible = photoCropCanReplace(state.stagedTools)
    val enabled =
        tool.enabled &&
            !state.busy &&
            "hearth.place" !in state.stagedTools &&
            state.width > 0 &&
            state.height > 0 &&
            compatible &&
            params != null
    Text(
        state.text("Crop ratio", "نسبة القص", "裁剪比例"),
        style = HearthType.label,
        color = HearthColors.textPrimary,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        cropRatios.forEach { (rw, rh) ->
            val rectangle = photoCraftCropRectangle(state.width, state.height, rw, rh)
            val selected =
                rectangle != null &&
                    params != null &&
                    listOf("x", "y", "width", "height").map { key ->
                        (params[key] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
                    } == listOf(rectangle.x, rectangle.y, rectangle.width, rectangle.height) &&
                    tool.id in state.stagedTools
            HearthChoiceChip(
                "$rw:$rh",
                selected,
                {
                    if (rectangle != null && params != null)
                        onAction(
                            CraftAction.Parameters(
                                tool.id,
                                photoCraftCropParameters(params, rectangle).toString(),
                            )
                        )
                },
                enabled = enabled && rectangle != null,
            )
        }
    }
    Text(
        state.text(
            "Centered crop area, rounded to whole pixels. Output resizing uses its own settings.",
            "منطقة قص في الوسط، مقرّبة إلى وحدات بكسل كاملة. تغيير حجم الناتج له إعداداته الخاصة.",
            "居中裁剪区域会取整到像素。输出缩放使用其自身设置。",
        ),
        style = HearthType.caption,
        color = HearthColors.textSecondary,
    )
    if (!compatible)
        Text(
            state.text(
                "Apply or cancel the other geometry change before choosing a ratio.",
                "طبّق تغيير الأبعاد الآخر أو ألغِه قبل اختيار النسبة.",
                "选择比例前请应用或取消其他几何更改。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
}
