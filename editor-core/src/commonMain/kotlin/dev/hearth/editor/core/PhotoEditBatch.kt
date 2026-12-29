package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One revision-bound command applying [edits] in their supplied order. One saved Undo removes the
 * entire batch, including after checkpoint/reopen. Layers retain their separate commands.
 */
@Serializable
@SerialName("photo.batch")
data class PhotoEditBatch(val edits: List<PhotoEdit>) : DocumentCommand {
    init {
        require(edits.size in 1..PhotoEditGroups.MAX_BATCH_EDITS) {
            "A photo instruction needs 1 to ${PhotoEditGroups.MAX_BATCH_EDITS} edits"
        }
        require(edits.none { it.kind == PhotoEditKind.LAYER }) {
            "A compound photo instruction cannot change layers"
        }
    }

    override fun applyTo(project: EditorProject): EditorProject =
        PhotoEditGroups.add(project, edits, grouped = true)
}

/** Group sizes partition the existing linear history without copying edits or source images. */
object PhotoEditGroups {
    const val LEGACY_MAX_BATCH_EDITS: Int = 8
    /** Bounded room for all ten base adjustments plus the explicit color choice in one Apply. */
    const val MAX_BATCH_EDITS: Int = 16

    fun requireRules(project: EditorProject) {
        val undo = project.photoUndoGroups
        val redo = project.photoRedoGroups
        if (undo == null && redo == null) return
        require(undo != null && redo != null) { "Photo undo and redo groups must be paired" }
        require(project.kind == ProjectKind.PHOTO) { "Only a photo project carries photo groups" }
        require(
            project.photoEdits.size.toLong() + project.redoEdits.size <=
                DocumentSchema.MAX_PHOTO_HISTORY
        ) {
            "Grouped photo history is too large"
        }
        partition(project.photoEdits, undo)
        partition(project.redoEdits, redo)
    }

    private fun partition(edits: List<PhotoEdit>, groups: List<Int>) {
        require(
            groups.size <= DocumentSchema.MAX_PHOTO_HISTORY &&
                groups.all { it in 1..MAX_BATCH_EDITS } &&
                groups.sumOf { it.toLong() } == edits.size.toLong()
        ) {
            "Photo undo groups do not partition the edit history"
        }
        var offset = 0
        groups.forEach { size ->
            require(
                size == 1 ||
                    edits.subList(offset, offset + size).none { it.kind == PhotoEditKind.LAYER }
            ) {
                "A compound photo group cannot contain layers"
            }
            offset += size
        }
    }

    internal fun add(
        project: EditorProject,
        edits: List<PhotoEdit>,
        grouped: Boolean,
    ): EditorProject {
        require(project.kind == ProjectKind.PHOTO) { "Photo edits need a photo project" }
        require(if (grouped) edits.size in 1..MAX_BATCH_EDITS else edits.size == 1) {
            "Invalid photo edit group size"
        }
        require(!grouped || edits.none { it.kind == PhotoEditKind.LAYER }) {
            "A compound photo instruction cannot change layers"
        }
        requireRules(project)
        val groups =
            if (grouped) project.photoUndoGroups ?: List(project.photoEdits.size) { 1 }
            else project.photoUndoGroups
        val changed =
            project.copy(
                photoEdits = project.photoEdits + edits,
                redoEdits = emptyList(),
                photoUndoGroups = groups?.plus(edits.size),
                photoRedoGroups = groups?.let { emptyList() },
            )
        return PhotoLayers.withoutDroppedImages(project, changed).validate()
    }

    internal fun undo(project: EditorProject): EditorProject {
        requireRules(project)
        if (project.photoEdits.isEmpty()) return project
        val size = project.photoUndoGroups?.last() ?: 1
        return project
            .copy(
                photoEdits = project.photoEdits.dropLast(size),
                redoEdits = project.redoEdits + project.photoEdits.takeLast(size).asReversed(),
                photoUndoGroups = project.photoUndoGroups?.dropLast(1),
                photoRedoGroups = project.photoRedoGroups?.plus(size),
            )
            .validate()
    }

    internal fun redo(project: EditorProject): EditorProject {
        requireRules(project)
        if (project.redoEdits.isEmpty()) return project
        val size = project.photoRedoGroups?.last() ?: 1
        return project
            .copy(
                photoEdits = project.photoEdits + project.redoEdits.takeLast(size).asReversed(),
                redoEdits = project.redoEdits.dropLast(size),
                photoUndoGroups = project.photoUndoGroups?.plus(size),
                photoRedoGroups = project.photoRedoGroups?.dropLast(1),
            )
            .validate()
    }
}
