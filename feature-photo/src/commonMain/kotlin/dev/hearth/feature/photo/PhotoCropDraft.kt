package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.listSaver
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoAdjustments
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditBatch
import dev.hearth.editor.core.PhotoEditKind

/** Crop coordinates always address the saved canvas; transforms follow the crop in the preview. */
internal data class PhotoCropDraft(
    val projectId: String,
    val revision: String,
    val crop: CropDraft = CropDraft(),
    val turns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val straighten: Int = 0,
) {
    init {
        require(turns in 0..3 && straighten in PhotoAdjustments.STRAIGHTEN_RANGE)
    }

    val dirty: Boolean
        get() = crop.dirty || turns != 0 || flipHorizontal || flipVertical || straighten != 0

    fun rotate(): PhotoCropDraft =
        copy(
            turns = (turns + 1) % 4,
            flipHorizontal = flipVertical,
            flipVertical = flipHorizontal,
        )

    fun reset(): PhotoCropDraft = PhotoCropDraft(projectId, revision)

    fun command(width: Int, height: Int): PhotoEditBatch? {
        val cropEdit = crop.selection.toEdit(width, height)
        var frameWidth = cropEdit.width
        var frameHeight = cropEdit.height
        val edits = buildList {
            if (
                cropEdit.x != 0 ||
                    cropEdit.y != 0 ||
                    cropEdit.width != width ||
                    cropEdit.height != height
            )
                add(cropEdit)
            repeat(turns) {
                add(PhotoEdit(PhotoEditKind.ROTATE_90))
                val previousWidth = frameWidth
                frameWidth = frameHeight
                frameHeight = previousWidth
            }
            if (flipHorizontal) add(PhotoEdit(PhotoEditKind.FLIP_HORIZONTAL))
            if (flipVertical) add(PhotoEdit(PhotoEditKind.FLIP_VERTICAL))
            if (straighten != 0)
                add(PhotoAdjustments.straighten(frameWidth, frameHeight, straighten))
        }
        return edits.takeIf { it.isNotEmpty() }?.let(::PhotoEditBatch)
    }

    fun preview(project: EditorProject, revision: String, width: Int, height: Int): EditorProject? =
        if (project.id == projectId && revision == this.revision)
            command(width, height)?.applyTo(project)
        else null

    companion object {
        fun saver(projectId: String, revision: String) =
            listSaver<PhotoCropDraft, Any>(
                save = {
                    listOf(
                        it.projectId,
                        it.revision,
                        it.crop.ratio.name,
                        it.crop.selection.left,
                        it.crop.selection.top,
                        it.crop.selection.right,
                        it.crop.selection.bottom,
                        it.turns,
                        it.flipHorizontal,
                        it.flipVertical,
                        it.straighten,
                    )
                },
                restore = { restore(it, projectId, revision) },
            )

        fun restore(saved: List<Any>, projectId: String, revision: String): PhotoCropDraft {
            val clean = PhotoCropDraft(projectId, revision)
            if (saved.size != 11 || saved[0] != projectId || saved[1] != revision) return clean
            return runCatching {
                    clean.copy(
                        crop =
                            CropDraft(
                                CropRatio.valueOf(saved[2] as String),
                                CropSelection(
                                    saved[3] as Float,
                                    saved[4] as Float,
                                    saved[5] as Float,
                                    saved[6] as Float,
                                ),
                            ),
                        turns = saved[7] as Int,
                        flipHorizontal = saved[8] as Boolean,
                        flipVertical = saved[9] as Boolean,
                        straighten = saved[10] as Int,
                    )
                }
                .getOrDefault(clean)
        }
    }
}
