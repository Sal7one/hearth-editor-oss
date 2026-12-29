package dev.hearth.feature.photo

/** Keep the pixel value, unit and error text legible at the current text scale. */
internal fun cropFieldColumns(availableWidthDp: Float, fontScale: Float): Int {
    val fieldWidth = 156f * fontScale.coerceAtLeast(1f)
    return when {
        availableWidthDp >= fieldWidth * 4 + 24f -> 4
        availableWidthDp >= fieldWidth * 2 + 8f -> 2
        else -> 1
    }
}
