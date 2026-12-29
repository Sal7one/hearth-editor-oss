package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Typed, replayable document changes. These cover only behavior the app already commits:
 * photo edit history and the single supported video trim. Serial names are stable journal data.
 */
@Serializable
sealed interface DocumentCommand {
    /** Returns the changed document or throws [IllegalArgumentException] without side effects. */
    fun applyTo(project: EditorProject): EditorProject

    @Serializable
    @SerialName("photo.add")
    data class AddPhotoEdit(val edit: PhotoEdit) : DocumentCommand {
        override fun applyTo(project: EditorProject): EditorProject = project.addPhotoEdit(edit)
    }

    @Serializable
    @SerialName("photo.undo")
    data object UndoPhotoEdit : DocumentCommand {
        override fun applyTo(project: EditorProject): EditorProject = project.undoPhotoEdit()
    }

    @Serializable
    @SerialName("photo.redo")
    data object RedoPhotoEdit : DocumentCommand {
        override fun applyTo(project: EditorProject): EditorProject = project.redoPhotoEdit()
    }

    /** [sourceDurationUs] is the platform's measurement, recorded so replay needs no media access. */
    @Serializable
    @SerialName("video.trim")
    data class TrimVideo(val inUs: Long, val outUs: Long, val sourceDurationUs: Long) : DocumentCommand {
        override fun applyTo(project: EditorProject): EditorProject =
            project.withVideoTrim(inUs, outUs, sourceDurationUs)
    }
}
