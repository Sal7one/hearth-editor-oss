package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.listSaver
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.PhotoResizePolicy

/** Pixel dimensions are a draft until the user applies one versioned document command. */
internal data class ResizeDraft(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val width: Int = sourceWidth,
    val height: Int = sourceHeight,
    val keepAspect: Boolean = true,
) {
    companion object {
        val Saver =
            listSaver<ResizeDraft, Any>(
                save = {
                    listOf(it.sourceWidth, it.sourceHeight, it.width, it.height, it.keepAspect)
                },
                restore = {
                    ResizeDraft(
                        it[0] as Int,
                        it[1] as Int,
                        it[2] as Int,
                        it[3] as Int,
                        it[4] as Boolean,
                    )
                },
            )

        fun saver(projectId: String, revision: String, width: Int, height: Int) =
            listSaver<ResizeDraft, Any>(
                save = {
                    listOf(
                        projectId,
                        revision,
                        it.sourceWidth,
                        it.sourceHeight,
                        it.width,
                        it.height,
                        it.keepAspect,
                    )
                },
                restore = { restore(it, projectId, revision, width, height) },
            )

        /** Saved dimensions must never silently rebase onto a different photo or revision. */
        fun restore(
            saved: List<Any>,
            projectId: String,
            revision: String,
            width: Int,
            height: Int,
        ): ResizeDraft {
            val clean = ResizeDraft(width, height)
            if (
                saved.size != 7 ||
                    saved[0] != projectId ||
                    saved[1] != revision ||
                    saved[2] != width ||
                    saved[3] != height
            )
                return clean
            return runCatching {
                    val restoredWidth = saved[4] as Int
                    val restoredHeight = saved[5] as Int
                    require(restoredWidth in 1..16_385 && restoredHeight in 1..16_385)
                    clean.copy(
                        width = restoredWidth,
                        height = restoredHeight,
                        keepAspect = saved[6] as Boolean,
                    )
                }
                .getOrDefault(clean)
        }
    }

    val valid: Boolean
        get() =
            width in 1..16_384 &&
                height in 1..16_384 &&
                width.toLong() * height <= 12_000_000L &&
                (width != sourceWidth || height != sourceHeight)

    fun withWidth(value: Int): ResizeDraft =
        copy(
            width = value,
            height = if (keepAspect) scaled(value, sourceHeight, sourceWidth) else height,
        )

    fun withHeight(value: Int): ResizeDraft =
        copy(
            width = if (keepAspect) scaled(value, sourceWidth, sourceHeight) else width,
            height = value,
        )

    fun edit(): PhotoEdit {
        require(valid) { "Resize dimensions are unchanged or exceed the supported limit" }
        return PhotoEdit(
            PhotoEditKind.RESIZE,
            width = width,
            height = height,
            resizePolicy = PhotoResizePolicy(),
        )
    }

    private fun scaled(value: Int, originalOther: Int, originalChanged: Int): Int =
        ((value.toLong() * originalOther + originalChanged / 2) / originalChanged)
            .coerceAtMost(16_385L)
            .toInt()
            .coerceAtLeast(1)
}

/** Invalid partial typing is a draft too, even before it parses into new pixel dimensions. */
internal fun resizeDraftDirty(
    draft: ResizeDraft,
    widthValid: Boolean,
    heightValid: Boolean,
): Boolean =
    draft.width != draft.sourceWidth ||
        draft.height != draft.sourceHeight ||
        !widthValid ||
        !heightValid
