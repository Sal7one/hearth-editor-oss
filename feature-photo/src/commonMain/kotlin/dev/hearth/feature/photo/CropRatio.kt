package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.Saver

internal enum class CropRatio(val numerator: Int?, val denominator: Int?) {
    FREE(null, null),
    ORIGINAL(null, null),
    SQUARE(1, 1),
    PORTRAIT(4, 5),
    STORY(9, 16),
    WIDE(16, 9);

    fun selection(width: Int, height: Int): CropSelection =
        if (numerator == null || denominator == null) CropSelection()
        else CropSelection.aspect(width, height, numerator, denominator)

    fun label(state: PhotoState): String =
        when (this) {
            FREE -> state.text("Free", "حر", "自由")
            ORIGINAL -> state.text("Original", "الأصل", "原始")
            SQUARE -> "1:1"
            PORTRAIT -> "4:5"
            STORY -> "9:16"
            WIDE -> "16:9"
        }

    companion object {
        val Saver = Saver<CropRatio, String>(save = { it.name }, restore = { valueOf(it) })
    }
}
