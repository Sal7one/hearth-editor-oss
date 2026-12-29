package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.listSaver

/** The displayed ratio and the pixel crop must describe the same draft. */
internal data class CropDraft(
    val ratio: CropRatio = CropRatio.ORIGINAL,
    val selection: CropSelection = CropSelection(),
) {
    val dirty: Boolean
        get() = selection != CropSelection()

    fun selectRatio(next: CropRatio, imageWidth: Int, imageHeight: Int): CropDraft =
        CropDraft(next, next.selection(imageWidth, imageHeight))

    fun setExact(next: CropSelection): CropDraft = CropDraft(CropRatio.FREE, next)

    fun drag(next: CropSelection): CropDraft = copy(selection = next)

    fun reset(): CropDraft = CropDraft()

    companion object {
        val Saver =
            listSaver<CropDraft, Any>(
                save = {
                    listOf(
                        it.ratio.name,
                        it.selection.left,
                        it.selection.top,
                        it.selection.right,
                        it.selection.bottom,
                    )
                },
                restore = {
                    CropDraft(
                        CropRatio.valueOf(it[0] as String),
                        CropSelection(
                            it[1] as Float,
                            it[2] as Float,
                            it[3] as Float,
                            it[4] as Float,
                        ),
                    )
                },
            )
    }
}
