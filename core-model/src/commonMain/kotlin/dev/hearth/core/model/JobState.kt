package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class JobState {
    QUEUED,
    RUNNING,
    CANCEL_REQUESTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    INTERRUPTED;

    val isTerminal: Boolean
        get() = this in setOf(SUCCEEDED, FAILED, CANCELLED, INTERRUPTED)
}
