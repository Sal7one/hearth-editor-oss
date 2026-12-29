package dev.hearth.feature.home

import dev.hearth.core.model.MediaProjectKind

/** Filtering preserves the repository's recency order and never changes project records. */
internal enum class LibraryFilter {
    ALL,
    PHOTOS,
    VIDEOS;

    fun apply(projects: List<HomeProject>, query: String): List<HomeProject> {
        val name = query.trim()
        return projects.filter { project ->
            (this == ALL ||
                (this == PHOTOS && project.kind == MediaProjectKind.PHOTO) ||
                (this == VIDEOS && project.kind == MediaProjectKind.VIDEO)) &&
                project.title.contains(name, ignoreCase = true)
        }
    }

    companion object {
        fun restore(value: String) = entries.firstOrNull { it.name == value } ?: ALL
    }
}
