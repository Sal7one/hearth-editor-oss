package com.sal7one.heartheditor

import dev.hearth.core.data.*
import dev.hearth.core.model.*
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectKind
import java.io.File

/** Rebuildable search index. Files remain the source of truth and are never removed here. */
internal class ProjectIndexSynchronizer(
    private val root: File,
    private val repository: RecordRepository<ProjectSummary>,
) {
    suspend fun sync(projects: List<EditorProject>) {
        for (project in projects) {
            val previous = (repository.get(project.id) as? DataResult.Success)?.value
            val modified =
                File(root, "projects/${project.id}/project.json").lastModified().coerceAtLeast(0)
            repository
                .upsert(
                    ProjectSummary(
                        project.id,
                        project.title,
                        if (project.kind == ProjectKind.PHOTO) MediaProjectKind.PHOTO
                        else MediaProjectKind.VIDEO,
                        "projects/${project.id}/project.json",
                        previous?.createdAtEpochMs ?: modified,
                        maxOf(previous?.createdAtEpochMs ?: 0, modified),
                        previous?.thumbnailRelativePath,
                    )
                )
                .getOrThrow()
        }
        // A corrupt/missing document is retained in the index for recovery rather than silently
        // discarded.
    }
}
