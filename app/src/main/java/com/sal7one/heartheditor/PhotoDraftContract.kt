package com.sal7one.heartheditor

import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectKind

/** A preview reads owned media and operations; it has no storage or publication authority. */
internal object PhotoDraftContract {
    fun validate(base: EditorProject, candidate: EditorProject) {
        require(base.kind == ProjectKind.PHOTO && candidate.kind == ProjectKind.PHOTO) {
            "Only photo documents can use this preview"
        }
        require(candidate.id == base.id && candidate.title == base.title) {
            "The preview belongs to another project"
        }
        require(candidate.assets.firstOrNull() == base.assets.firstOrNull()) {
            "The preview cannot replace the original photo"
        }
        require(candidate.assets.all { it in base.assets }) {
            "The preview cannot introduce unverified media"
        }
        require(candidate.tracks == base.tracks && candidate.videoHistory == base.videoHistory) {
            "The preview cannot change a timeline"
        }
        candidate.validate()
    }

    fun <T> reviewed(
        base: EditorProject,
        command: DocumentCommand,
        preview: PhotoDraftFrame<T>,
    ): Boolean {
        if (
            preview.base != base ||
                preview.pending ||
                preview.error != null ||
                preview.image == null
        )
            return false
        val candidate =
            runCatching { command.applyTo(base).also { validate(base, it) } }.getOrNull()
                ?: return false
        return candidate != base && preview.requested == candidate && preview.rendered == candidate
    }
}
