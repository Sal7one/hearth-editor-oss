package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoAdjustments
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoFilterKind
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.SetPhotoLayerFilters
import dev.hearth.editor.core.withFilter
import kotlin.math.abs

/*
 * One vocabulary for the base Adjust panel and a layer's Filters section: the same kinds, slider
 * ranges, value text and labels, so a saved amount reads the same everywhere. Only document commands
 * are built here; every pixel is evaluated natively.
 */

/** Every kind a layer can carry, in native order. */
internal val LAYER_FILTER_KINDS: List<PhotoFilterKind> = PhotoFilterKind.entries

/** The base Adjust chips: tone, then hue, sepia, invert, blur and sharpen. Grayscale is B&W. */
internal val BASE_ADJUST_KINDS: List<PhotoFilterKind> =
    PhotoFilterKind.entries.filter { it != PhotoFilterKind.GRAYSCALE }

internal fun photoFilterKindOrDefault(name: String): PhotoFilterKind =
    PhotoFilterKind.entries.firstOrNull { it.name == name } ?: PhotoFilterKind.EXPOSURE

/**
 * A signed kind slides over its whole range; a percent kind from 0 (nothing to apply) to its top.
 */
internal val PhotoFilterKind.sliderRange: IntRange
    get() = if (range.first < 0) range else 0..range.last

internal val PhotoFilterKind.sliderStep: Int
    get() = 1

/** Stops with two decimals for exposure, degrees for hue, whole percent otherwise. */
internal fun filterValueText(kind: PhotoFilterKind, amount: Int): String {
    val sign = if (amount > 0) "+" else if (amount < 0) "−" else ""
    val magnitude = abs(amount)
    return when (kind) {
        PhotoFilterKind.EXPOSURE ->
            "$sign${magnitude / 100}.${(magnitude % 100).toString().padStart(2, '0')} EV"
        PhotoFilterKind.HUE -> "$sign$magnitude°"
        PhotoFilterKind.CONTRAST,
        PhotoFilterKind.HIGHLIGHTS,
        PhotoFilterKind.SHADOWS,
        PhotoFilterKind.SATURATION -> "$sign$magnitude"
        PhotoFilterKind.SEPIA,
        PhotoFilterKind.INVERT,
        PhotoFilterKind.GRAYSCALE,
        PhotoFilterKind.BLUR,
        PhotoFilterKind.SHARPEN -> "$magnitude%"
    }
}

/** The base-photo edit that adds [amount] of [kind], or null for zero and for grayscale (B&W). */
internal fun baseAdjustEdit(kind: PhotoFilterKind, amount: Int): PhotoEdit? {
    val value = amount.coerceIn(kind.sliderRange)
    if (value == 0) return null
    return when (kind) {
        PhotoFilterKind.EXPOSURE -> PhotoAdjustments.exposure(value)
        PhotoFilterKind.CONTRAST -> PhotoAdjustments.contrast(value)
        PhotoFilterKind.HIGHLIGHTS -> PhotoAdjustments.highlights(value)
        PhotoFilterKind.SHADOWS -> PhotoAdjustments.shadows(value)
        PhotoFilterKind.SATURATION -> PhotoAdjustments.saturation(value)
        PhotoFilterKind.HUE -> PhotoAdjustments.hue(value)
        PhotoFilterKind.SEPIA -> PhotoAdjustments.sepia(value)
        PhotoFilterKind.INVERT -> PhotoAdjustments.invert(value)
        PhotoFilterKind.BLUR -> PhotoAdjustments.blur(value)
        PhotoFilterKind.SHARPEN -> PhotoAdjustments.sharpen(value)
        PhotoFilterKind.GRAYSCALE -> null
    }
}

/** How many saved tone and filter adjustments the photo has. */
internal fun EditorProject.baseAdjustCount(): Int = photoEdits.count {
    it.kind in PhotoAdjustments.TONE_KINDS || it.kind in PhotoAdjustments.FILTER_KINDS
}

internal fun PhotoLayer.filterAmount(kind: PhotoFilterKind): Int? =
    filters.firstOrNull { it.kind == kind }?.amount

/**
 * Sets [kind] to the absolute [draft] (0 removes it); null when that is already the saved state.
 */
internal fun filterCommand(
    layer: PhotoLayer,
    kind: PhotoFilterKind,
    draft: Int,
): SetPhotoLayerFilters? {
    val amount = draft.coerceIn(kind.sliderRange).takeIf { it != 0 }
    val to = layer.filters.withFilter(kind, amount)
    return if (to == layer.filters) null else SetPhotoLayerFilters(layer.id, layer.filters, to)
}

/** Removes just [kind]; null while that filter is off. */
internal fun filterResetCommand(layer: PhotoLayer, kind: PhotoFilterKind): SetPhotoLayerFilters? =
    filterCommand(layer, kind, 0)

internal fun filterClearCommand(layer: PhotoLayer): SetPhotoLayerFilters? =
    if (layer.filters.isEmpty()) null
    else SetPhotoLayerFilters(layer.id, layer.filters, emptyList())

internal fun PhotoState.filterLabel(kind: PhotoFilterKind): String =
    when (kind) {
        PhotoFilterKind.EXPOSURE -> text("Exposure", "التعريض", "曝光")
        PhotoFilterKind.CONTRAST -> text("Contrast", "التباين", "对比度")
        PhotoFilterKind.HIGHLIGHTS -> text("Highlights", "الإضاءات", "高光")
        PhotoFilterKind.SHADOWS -> text("Shadows", "الظلال", "阴影")
        PhotoFilterKind.SATURATION -> text("Saturation", "التشبع", "饱和度")
        PhotoFilterKind.HUE -> text("Hue", "تدرج اللون", "色相")
        PhotoFilterKind.SEPIA -> text("Sepia", "سيبيا", "棕褐色")
        PhotoFilterKind.INVERT -> text("Invert", "عكس الألوان", "反相")
        PhotoFilterKind.GRAYSCALE -> text("Grayscale", "التدرج الرمادي", "灰度")
        PhotoFilterKind.BLUR -> text("Blur", "تمويه", "模糊")
        PhotoFilterKind.SHARPEN -> text("Sharpen", "زيادة الحدة", "锐化")
    }

/** One line saying what a non-obvious kind does; null for the five tone kinds. */
internal fun PhotoState.filterCaption(kind: PhotoFilterKind): String? =
    when (kind) {
        PhotoFilterKind.EXPOSURE,
        PhotoFilterKind.CONTRAST,
        PhotoFilterKind.HIGHLIGHTS,
        PhotoFilterKind.SHADOWS,
        PhotoFilterKind.SATURATION -> null
        PhotoFilterKind.HUE ->
            text(
                "Turns every color around the color wheel.",
                "يدير كل الألوان على عجلة الألوان.",
                "沿色轮旋转所有颜色。",
            )
        PhotoFilterKind.SEPIA ->
            text(
                "Warms the picture toward a brown, old-photo tone.",
                "يمنح الصورة لونًا بنيًا دافئًا يشبه الصور القديمة.",
                "让画面呈现偏棕的老照片色调。",
            )
        PhotoFilterKind.INVERT ->
            text(
                "Flips every color to its opposite, like a negative.",
                "يعكس كل لون إلى نقيضه كما في الفيلم السلبي.",
                "将每种颜色变为其反色，就像底片。",
            )
        PhotoFilterKind.GRAYSCALE ->
            text(
                "Drains color toward grey; 100% is fully grey.",
                "يسحب اللون نحو الرمادي؛ 100% رمادي بالكامل.",
                "将颜色向灰色过渡；100% 为纯灰度。",
            )
        PhotoFilterKind.BLUR ->
            text(
                "Softens detail; a higher amount blurs more.",
                "يلطّف التفاصيل؛ كلما زادت القيمة زاد التمويه.",
                "柔化细节；数值越大越模糊。",
            )
        PhotoFilterKind.SHARPEN ->
            text(
                "Brings out edges and fine detail; too much looks harsh.",
                "يبرز الحواف والتفاصيل الدقيقة؛ الإفراط يبدو قاسيًا.",
                "增强边缘与细节；过多会显得生硬。",
            )
    }

/** "Sepia · 40%" while [kind] is active on [layer], else just the label. */
internal fun PhotoState.filterChipLabel(layer: PhotoLayer, kind: PhotoFilterKind): String =
    layer.filterAmount(kind)?.let { "${filterLabel(kind)} · ${filterValueText(kind, it)}" }
        ?: filterLabel(kind)

/** "2 filters", for the layer row. */
internal fun PhotoState.filterCountText(count: Int): String =
    when (language) {
        AppLanguage.EN -> if (count == 1) "1 filter" else "$count filters"
        AppLanguage.AR ->
            when (count) {
                1 -> "مرشح واحد"
                2 -> "مرشحان"
                in 3..10 -> "$count مرشحات"
                else -> "$count مرشحًا"
            }
        AppLanguage.ZH -> "$count 个滤镜"
    }
