package dev.hearth.feature.photo

/** One pointer gesture is a reversible crop draft, independent of Compose recomposition timing. */
internal class CropDragSession(
    private val start: CropSelection,
    private val handle: CropHandle,
    private val minWidth: Float,
    private val minHeight: Float,
) {
    private var current = start

    fun drag(
        dx: Float,
        dy: Float,
        apply: (CropSelection) -> CropSelection,
    ): CropSelection {
        current = apply(current.resize(handle, dx, dy, minWidth, minHeight))
        return current
    }

    fun cancel(): CropSelection = start
}
