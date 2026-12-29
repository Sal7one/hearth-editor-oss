package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The last saved choice controls the base photo; crop, resize and image layers stay intact. */
fun EditorProject.blackAndWhiteEnabled(): Boolean =
    photoEdits.lastOrNull { it.kind.isBlackAndWhiteChoice() }?.kind == PhotoEditKind.GRAYSCALE

/**
 * Existing projects may contain repeated grayscale entries. Apply one, at the first selected
 * position since the last None choice, so old files retain their appearance without extra work.
 */
fun List<PhotoEdit>.activeGrayscaleIndex(): Int {
    if (lastOrNull { it.kind.isBlackAndWhiteChoice() }?.kind != PhotoEditKind.GRAYSCALE) return -1
    val afterNone = indexOfLast { it.kind == PhotoEditKind.GRAYSCALE_OFF } + 1
    return (afterNone until size).firstOrNull { get(it).kind == PhotoEditKind.GRAYSCALE } ?: -1
}

private fun PhotoEditKind.isBlackAndWhiteChoice(): Boolean =
    this == PhotoEditKind.GRAYSCALE || this == PhotoEditKind.GRAYSCALE_OFF

/** A radio choice recorded as one undoable journal command, never an enabled no-op. */
@Serializable
@SerialName("photo.filter.black_white")
data class SetBlackAndWhite(val enabled: Boolean) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject {
        require(project.kind == ProjectKind.PHOTO) { "A filter needs a photo project" }
        require(project.blackAndWhiteEnabled() != enabled) {
            "The selected black-and-white choice is already saved"
        }
        return project.addPhotoEdit(
            PhotoEdit(if (enabled) PhotoEditKind.GRAYSCALE else PhotoEditKind.GRAYSCALE_OFF)
        )
    }
}
