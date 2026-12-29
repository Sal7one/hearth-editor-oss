package dev.hearth.feature.photo

import dev.hearth.editor.core.AddGeneratedPhotoLayer
import dev.hearth.editor.core.AddLayerStroke
import dev.hearth.editor.core.DuplicatePhotoLayer
import dev.hearth.editor.core.LayerStroke
import dev.hearth.editor.core.MovePhotoLayer
import dev.hearth.editor.core.PhotoBlendMode
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.PhotoLayers
import dev.hearth.editor.core.PhotoStrokeMode
import dev.hearth.editor.core.PhotoStrokeTarget
import dev.hearth.editor.core.RemovePhotoLayer
import dev.hearth.editor.core.ReorderPhotoLayer
import dev.hearth.editor.core.SetPhotoLayerBlend
import dev.hearth.editor.core.SetPhotoLayerMask
import dev.hearth.editor.core.SetPhotoLayerOpacity
import dev.hearth.editor.core.SetPhotoLayerVisibility
import dev.hearth.editor.core.photoLayers

/*
 * P03 command decisions, kept apart from Compose so they are tested directly. Every enabled layer
 * control maps to exactly one journal command built from the saved layer record it was shown, so a
 * stale screen is refused by the document instead of changing a different state.
 */

/** Saved layers above the base, top of the stack first (the order the list shows). */
internal fun PhotoState.layersTopFirst(): List<PhotoLayer> = project.photoLayers().asReversed()

/** Image Add is offered only when the host has an intake and a layer slot is free. */
internal fun PhotoState.canAddLayer(): Boolean =
    layerIntakeAvailable && !busy && project.photoLayers().size < PhotoLayers.MAX_LAYERS

/** The opacity command for a slider draft, or null when the draft equals the saved value. */
internal fun opacityCommand(layer: PhotoLayer, draftPercent: Int): SetPhotoLayerOpacity? {
    val target = draftPercent.coerceIn(0, 100)
    return if (target == layer.opacityPercent) null
    else SetPhotoLayerOpacity(layer.id, layer.opacityPercent, target)
}

internal fun visibilityCommand(layer: PhotoLayer) =
    SetPhotoLayerVisibility(layer.id, layer.visible, !layer.visible)

internal fun removeCommand(layer: PhotoLayer) = RemovePhotoLayer(layer)

/** The Layers tool rail's canvas tools. Adjust and Mask are actions, not canvas tools. */
enum class LayerTool {
    NONE,
    MOVE,
    BRUSH,
    ERASE,
    SELECT,
}

/** Brush settings shared by Brush and Erase; the radius is in base-photo pixels. */
data class BrushSettings(
    val radiusPx: Int = 24,
    val hardnessPercent: Int = 60,
    val opacityPercent: Int = 100,
    /** 0xAARRGGBB. */
    val argb: Int = 0xFFFF8A3D.toInt(),
)

internal fun blendCommand(layer: PhotoLayer, mode: PhotoBlendMode): SetPhotoLayerBlend? =
    if (mode == layer.blend) null else SetPhotoLayerBlend(layer.id, layer.blend, mode)

internal fun maskCommand(layer: PhotoLayer) = SetPhotoLayerMask(layer.id, !layer.masked)

internal fun moveCommand(layer: PhotoLayer, toX: Int, toY: Int): MovePhotoLayer? {
    val x = toX.coerceIn(-PhotoLayers.MAX_OFFSET, PhotoLayers.MAX_OFFSET)
    val y = toY.coerceIn(-PhotoLayers.MAX_OFFSET, PhotoLayers.MAX_OFFSET)
    return if (layer.kind == PhotoLayerKind.PAINT || (x == layer.x && y == layer.y)) null
    else MovePhotoLayer(layer.id, layer.x, layer.y, x, y)
}

/** Reorder by top-first list positions, as the list shows them. */
internal fun PhotoState.reorderCommand(layer: PhotoLayer, toTopFirst: Int): ReorderPhotoLayer? {
    val layers = project.photoLayers()
    val from = layers.indexOfFirst { it.id == layer.id }
    val to = layers.lastIndex - toTopFirst.coerceIn(0, layers.lastIndex)
    return if (from < 0 || to == from) null else ReorderPhotoLayer(layer.id, from, to)
}

/** Where each Arrange button sends the selected layer in the top-first list. */
internal enum class ArrangeMove {
    FRONT,
    FORWARD,
    BACKWARD,
    BACK,
}

/** The reorder for [move]; null when [layer] already sits at that end of the stack. */
internal fun PhotoState.arrangeCommand(layer: PhotoLayer, move: ArrangeMove): ReorderPhotoLayer? {
    val layers = layersTopFirst()
    val top = layers.indexOfFirst { it.id == layer.id }
    if (top < 0) return null
    val target =
        when (move) {
            ArrangeMove.FRONT -> 0
            ArrangeMove.FORWARD -> top - 1
            ArrangeMove.BACKWARD -> top + 1
            ArrangeMove.BACK -> layers.lastIndex
        }
    return reorderCommand(layer, target)
}

internal fun PhotoState.canAddGeneratedLayer(): Boolean =
    !busy && project.photoLayers().size < PhotoLayers.MAX_LAYERS

private const val DUPLICATE_OFFSET = 32

/**
 * A copy just above [layer], nudged down and right so it can be told apart; paint keeps its place.
 */
internal fun duplicateCommand(
    layer: PhotoLayer,
    newId: String = newLayerId("layer"),
): DuplicatePhotoLayer {
    val paint = layer.kind == PhotoLayerKind.PAINT
    val x = if (paint) layer.x else nudged(layer.x)
    val y = if (paint) layer.y else nudged(layer.y)
    return DuplicatePhotoLayer(layer.id, newId, x, y)
}

private fun nudged(offset: Int): Int =
    (offset + DUPLICATE_OFFSET).coerceIn(-PhotoLayers.MAX_OFFSET, PhotoLayers.MAX_OFFSET)

/** Why Duplicate cannot add another layer; null while a slot is free. */
internal fun PhotoState.duplicateBlockedReason(): String? =
    if (project.photoLayers().size < PhotoLayers.MAX_LAYERS) null
    else
        text(
            "This photo has the maximum of ${PhotoLayers.MAX_LAYERS} layers. Remove one to duplicate this layer.",
            "تحتوي هذه الصورة على الحد الأقصى وهو ${PhotoLayers.MAX_LAYERS} طبقات. أزل طبقة لنسخ هذه الطبقة.",
            "此照片已有 ${PhotoLayers.MAX_LAYERS} 个图层（上限）。请先移除一个再复制。",
        )

internal fun newLayerId(prefix: String): String =
    prefix + "-" + kotlin.random.Random.nextLong().toULong().toString(16).padStart(16, '0')

/** A transparent paint layer covering the whole finished photo. */
internal fun PhotoState.newPaintLayerCommand() =
    AddGeneratedPhotoLayer(
        PhotoLayer(
            newLayerId("paint"),
            null,
            0,
            0,
            100,
            true,
            kind = PhotoLayerKind.PAINT,
            width = width,
            height = height,
        )
    )

/**
 * What a Brush or Erase stroke on [layer] changes: its mask while mask editing is on (masked layers
 * only), otherwise a paint layer's pixels, otherwise an existing mask. Null means the tool cannot
 * act on this layer.
 */
internal fun strokeTarget(layer: PhotoLayer, maskEditing: Boolean): PhotoStrokeTarget? =
    when {
        maskEditing && layer.masked -> PhotoStrokeTarget.MASK
        layer.kind == PhotoLayerKind.PAINT -> PhotoStrokeTarget.PAINT
        layer.masked -> PhotoStrokeTarget.MASK
        else -> null
    }

/**
 * Builds the stroke command for points given in base-photo pixels. Points are converted into the
 * target's own space (a mask follows its layer's placement; a paint layer starts at 0,0), thinned
 * to at least a quarter radius apart and capped to [PhotoLayers.MAX_STROKE_POINTS].
 */
internal fun strokeCommand(
    layer: PhotoLayer,
    target: PhotoStrokeTarget,
    mode: PhotoStrokeMode,
    settings: BrushSettings,
    basePoints: List<Pair<Float, Float>>,
): AddLayerStroke? {
    if (basePoints.isEmpty()) return null
    val originX = if (target == PhotoStrokeTarget.MASK) layer.x else 0
    val originY = if (target == PhotoStrokeTarget.MASK) layer.y else 0
    val spacing = maxOf(1f, settings.radiusPx / 4f)
    val kept = mutableListOf(basePoints.first())
    for (point in basePoints.drop(1)) {
        val last = kept.last()
        val dx = point.first - last.first
        val dy = point.second - last.second
        if (dx * dx + dy * dy >= spacing * spacing) kept += point
    }
    if (kept.size > 1 && kept.last() != basePoints.last()) kept += basePoints.last()
    val limit = PhotoLayers.MAX_OFFSET * 16
    val points =
        kept.take(PhotoLayers.MAX_STROKE_POINTS).flatMap { (x, y) ->
            listOf(
                ((x - originX) * 16).toInt().coerceIn(-limit, limit * 2),
                ((y - originY) * 16).toInt().coerceIn(-limit, limit * 2),
            )
        }
    val argb = settings.argb
    val rgba = (argb shl 8) or ((argb ushr 24) and 0xFF)
    return AddLayerStroke(
        layer.id,
        LayerStroke(
            target,
            mode,
            points,
            radiusPx16 = (settings.radiusPx * 16).coerceIn(8, 8192),
            hardnessPercent = settings.hardnessPercent.coerceIn(0, 100),
            opacityPercent = settings.opacityPercent.coerceIn(1, 100),
            rgba =
                if (target == PhotoStrokeTarget.PAINT && mode == PhotoStrokeMode.PAINT) rgba else 0,
        ),
    )
}

/** The name the list and accessibility labels use for [layer]. */
internal fun PhotoState.layerName(layer: PhotoLayer): String =
    when (layer.kind) {
        PhotoLayerKind.IMAGE ->
            project.assets.firstOrNull { it.id == layer.assetId }?.displayName
                ?: text("Layer", "طبقة", "图层")
        PhotoLayerKind.TEXT -> layer.text?.text?.lineSequence()?.firstOrNull().orEmpty()
        PhotoLayerKind.PAINT -> text("Paint", "رسم", "绘制")
    }

internal fun PhotoState.layerKindLabel(layer: PhotoLayer): String =
    when (layer.kind) {
        PhotoLayerKind.IMAGE -> text("Image", "صورة", "图片")
        PhotoLayerKind.TEXT -> text("Text", "نص", "文字")
        PhotoLayerKind.PAINT -> text("Paint", "رسم", "绘制")
    }

internal fun PhotoState.blendLabel(mode: PhotoBlendMode): String =
    when (mode) {
        PhotoBlendMode.NORMAL -> text("Normal", "عادي", "正常")
        PhotoBlendMode.MULTIPLY -> text("Multiply", "ضرب", "正片叠底")
        PhotoBlendMode.SCREEN -> text("Screen", "شاشة", "滤色")
        PhotoBlendMode.OVERLAY -> text("Overlay", "تراكب", "叠加")
        PhotoBlendMode.SOFT_LIGHT -> text("Soft light", "ضوء ناعم", "柔光")
        PhotoBlendMode.DARKEN -> text("Darken", "تغميق", "变暗")
        PhotoBlendMode.LIGHTEN -> text("Lighten", "تفتيح", "变亮")
    }
