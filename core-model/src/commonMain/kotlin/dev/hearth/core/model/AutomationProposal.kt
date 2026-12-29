package dev.hearth.core.model

import kotlinx.serialization.Serializable

/**
 * ACCEPTED records review only; applying operations to the authoritative document is a separate
 * job.
 */
@Serializable
data class AutomationProposal(
    override val id: String,
    val projectId: String,
    val baseRevisionId: String,
    val workflow: WorkflowDefinition,
    val createdAtEpochMs: Long,
    val status: ProposalStatus = ProposalStatus.PROPOSED,
    val reviewedAgainstRevisionId: String? = null,
    val reviewedAtEpochMs: Long? = null,
    val rationale: String = "",
) : IdentifiedRecord {
    init {
        requireId(id)
        requireId(projectId)
        requireId(baseRevisionId)
        require(createdAtEpochMs >= 0 && rationale.length <= 16384)
        reviewedAgainstRevisionId?.let(::requireId)
        require((reviewedAtEpochMs == null) == (reviewedAgainstRevisionId == null))
        require(reviewedAtEpochMs == null || reviewedAtEpochMs >= createdAtEpochMs)
        require(status == ProposalStatus.PROPOSED || reviewedAtEpochMs != null)
        require(status != ProposalStatus.PROPOSED || reviewedAtEpochMs == null)
        require(status != ProposalStatus.ACCEPTED || reviewedAgainstRevisionId == baseRevisionId)
    }
}
