package dev.hearth.core.model

import kotlinx.serialization.Serializable

/** A searchable index only. The editor document and its assets remain authoritative files. */
@Serializable
data class ProjectSummary(
    override val id: String,
    val title: String,
    val kind: MediaProjectKind,
    val documentRelativePath: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val thumbnailRelativePath: String? = null,
) : IdentifiedRecord {
    init {
        requireId(id)
        require(title.isNotBlank() && title.length <= 1024)
        requireRelativePath(documentRelativePath)
        thumbnailRelativePath?.let(::requireRelativePath)
        require(createdAtEpochMs >= 0 && updatedAtEpochMs >= createdAtEpochMs)
    }
}
