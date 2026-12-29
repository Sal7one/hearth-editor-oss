package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProposalStatus {
    PROPOSED,
    ACCEPTED,
    REJECTED,
    STALE,
}
