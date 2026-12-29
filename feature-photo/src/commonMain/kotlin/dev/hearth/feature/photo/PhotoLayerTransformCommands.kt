package dev.hearth.feature.photo

import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.PhotoLayerTransform
import dev.hearth.editor.core.SetPhotoLayerTransform
import dev.hearth.editor.core.livePhotoLayers

/*
 * Layer transform decisions. The document stores flips, clockwise quarter turns and a scale; the
 * native renderer applies them and refuses a layer above its size limits, so a candidate that would
 * not fit is never offered as a command.
 */

/** Native limit for one layer's output: every side, and the whole picture. */
internal const val LAYER_MAX_SIDE = 16_384
internal const val LAYER_MAX_PIXELS = 12_000_000L

internal fun transformFits(
    transform: PhotoLayerTransform,
    contentWidth: Int,
    contentHeight: Int,
): Boolean {
    val (width, height) = transform.footprint(contentWidth, contentHeight)
    return width <= LAYER_MAX_SIDE &&
        height <= LAYER_MAX_SIDE &&
        width.toLong() * height <= LAYER_MAX_PIXELS
}

/** The largest scale percent that fits with [transform]'s flips and turns; null when none does. */
internal fun maxScalePercent(
    transform: PhotoLayerTransform,
    contentWidth: Int,
    contentHeight: Int,
): Int? =
    (PhotoLayerTransform.MAX_SCALE_PERCENT downTo PhotoLayerTransform.MIN_SCALE_PERCENT)
        .firstOrNull {
            transformFits(transform.copy(scalePercent = it), contentWidth, contentHeight)
        }

/** Why a layer's transform controls are unavailable. NO_SIZE still allows Reset. */
internal enum class TransformBlock {
    PAINT,
    MASK_STROKES,
    NO_SIZE,
}

/** Builds the one command each transform control commits; null means that control is disabled. */
internal class TransformEditor(
    private val layer: PhotoLayer,
    private val box: LayerBox?,
    val block: TransformBlock?,
) {
    private val current = layer.transform

    /** The largest scale that fits with the current flips and turns; null when unknown. */
    val maxScale: Int? = box?.let { maxScalePercent(current, it.contentWidth, it.contentHeight) }

    fun flip(horizontal: Boolean): SetPhotoLayerTransform? =
        command(
            if (horizontal) current.copy(flipHorizontal = !current.flipHorizontal)
            else current.copy(flipVertical = !current.flipVertical)
        )

    fun rotate(clockwise: Boolean): SetPhotoLayerTransform? =
        command(current.copy(quarterTurns = (current.quarterTurns + if (clockwise) 1 else 3) % 4))

    fun scale(percent: Int): SetPhotoLayerTransform? = maxScale?.let {
        command(
            current.copy(scalePercent = percent.coerceIn(PhotoLayerTransform.MIN_SCALE_PERCENT, it))
        )
    }

    fun reset(): SetPhotoLayerTransform? = command(PhotoLayerTransform())

    private fun command(to: PhotoLayerTransform): SetPhotoLayerTransform? =
        when {
            block == TransformBlock.PAINT || block == TransformBlock.MASK_STROKES -> null
            to == current -> null
            to.isIdentity -> SetPhotoLayerTransform(layer.id, current, to)
            box == null || !transformFits(to, box.contentWidth, box.contentHeight) -> null
            else -> SetPhotoLayerTransform(layer.id, current, to)
        }
}

internal fun PhotoState.transformEditor(layer: PhotoLayer): TransformEditor {
    val box = layerBoxes[layer.id]
    val maskPainted =
        project.livePhotoLayers().firstOrNull { it.layer.id == layer.id }?.maskStrokes?.isNotEmpty()
    val block =
        when {
            layer.kind == PhotoLayerKind.PAINT -> TransformBlock.PAINT
            maskPainted == true -> TransformBlock.MASK_STROKES
            box == null -> TransformBlock.NO_SIZE
            else -> null
        }
    return TransformEditor(layer, box, block)
}

internal fun PhotoState.transformBlockText(block: TransformBlock): String =
    when (block) {
        TransformBlock.PAINT ->
            text(
                "A paint layer covers the whole photo, so it cannot be transformed.",
                "طبقة الرسم تغطي الصورة كاملة، لذا لا يمكن تحويلها.",
                "绘制图层覆盖整张照片，无法变换。",
            )
        TransformBlock.MASK_STROKES ->
            text(
                "Transform a layer before painting its mask. Remove the mask to transform it now.",
                "حوّل الطبقة قبل الرسم على قناعها. أزل القناع لتحويلها الآن.",
                "请先变换图层，再绘制其蒙版。移除蒙版后即可变换。",
            )
        TransformBlock.NO_SIZE ->
            text(
                "This layer's size is not available yet, so only Reset works.",
                "حجم هذه الطبقة غير متاح بعد، لذا يعمل إعادة الضبط فقط.",
                "此图层的尺寸暂不可用，目前只能重置。",
            )
    }

internal fun PhotoState.scaleLimitText(maxScale: Int): String =
    text(
        "Largest scale that fits: $maxScale%. A layer stays within 16,384 px a side and 12 MP.",
        "أكبر مقياس ممكن: $maxScale%. تبقى الطبقة ضمن 16384 بكسل للضلع و12 ميغابكسل.",
        "可用的最大缩放：$maxScale%。图层每边不超过 16384 像素，且不超过 1200 万像素。",
    )

/** The transform in words, for the Transform section. */
internal fun PhotoState.transformWords(transform: PhotoLayerTransform): String {
    val parts =
        listOfNotNull(
            when {
                transform.flipHorizontal && transform.flipVertical ->
                    text("Flipped both ways", "مقلوبة في الاتجاهين", "水平和垂直翻转")
                transform.flipHorizontal -> text("Flipped horizontally", "مقلوبة أفقيًا", "水平翻转")
                transform.flipVertical -> text("Flipped vertically", "مقلوبة عموديًا", "垂直翻转")
                else -> null
            },
            when (transform.quarterTurns) {
                1 -> text("Rotated 90° clockwise", "مدوّرة 90° مع عقارب الساعة", "顺时针旋转 90°")
                2 -> text("Rotated 180°", "مدوّرة 180°", "旋转 180°")
                3 -> text("Rotated 270° clockwise", "مدوّرة 270° مع عقارب الساعة", "顺时针旋转 270°")
                else -> null
            },
            if (transform.scalePercent == 100) null
            else
                text(
                    "Scaled to ${transform.scalePercent}%",
                    "الحجم ${transform.scalePercent}%",
                    "缩放至 ${transform.scalePercent}%",
                ),
        )
    return if (parts.isEmpty()) text("No transform", "بلا تحويل", "无变换")
    else parts.joinToString(" · ")
}

/** A short summary for the layer row; null while the transform is the identity. */
internal fun PhotoState.transformBrief(transform: PhotoLayerTransform): String? {
    val degrees = transform.quarterTurns * 90
    return listOfNotNull(
            text("flipped", "مقلوبة", "已翻转").takeIf {
                transform.flipHorizontal || transform.flipVertical
            },
            if (transform.quarterTurns == 0) null
            else text("rotated $degrees°", "مدوّرة $degrees°", "已旋转 $degrees°"),
            "${transform.scalePercent}%".takeIf { transform.scalePercent != 100 },
        )
        .joinToString(" · ")
        .ifEmpty { null }
}
