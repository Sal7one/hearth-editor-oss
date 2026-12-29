package dev.hearth.core.model

import kotlinx.serialization.Serializable

/** Bounded retained history, ordered by sequence within one job. */
@Serializable
data class JobEvent(
    val jobId: String,
    val sequence: Long,
    val state: JobState,
    val atEpochMs: Long,
    val message: String? = null,
) {
    init {
        requireId(jobId)
        require(sequence >= 0 && atEpochMs >= 0)
        require(message == null || message.length <= 65536)
    }
}
