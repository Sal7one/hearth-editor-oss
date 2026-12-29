package dev.hearth.core.model

import kotlinx.serialization.Serializable

/**
 * Persisted application job metadata; completion must be supplied by a verified executor result.
 */
@Serializable
data class JobRecord(
    override val id: String,
    val kind: JobKind,
    val title: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long = createdAtEpochMs,
    val projectId: String? = null,
    val state: JobState = JobState.QUEUED,
    val progress: Double = 0.0,
    val error: String? = null,
    val outputReference: String? = null,
) : IdentifiedRecord {
    init {
        requireId(id)
        projectId?.let(::requireId)
        require(title.isNotBlank() && title.length <= 1024)
        require(createdAtEpochMs >= 0 && updatedAtEpochMs >= createdAtEpochMs)
        require(progress.isFinite() && progress in 0.0..1.0)
        require(error == null || (error.isNotBlank() && error.length <= 65536))
        require(
            outputReference == null ||
                (outputReference.isNotBlank() &&
                    outputReference.length <= 8192 &&
                    '\u0000' !in outputReference)
        )
        require(
            state != JobState.SUCCEEDED ||
                (progress == 1.0 && outputReference != null && error == null)
        )
        require(state == JobState.SUCCEEDED || outputReference == null)
        require(state == JobState.SUCCEEDED || progress < 1.0)
        require(state != JobState.QUEUED || progress == 0.0)
        require(error == null || state == JobState.FAILED || state == JobState.INTERRUPTED)
        require(state != JobState.FAILED || error != null)
    }
}
