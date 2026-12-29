package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlinx.coroutines.flow.StateFlow

interface ProposalRepository {
    val records: StateFlow<List<AutomationProposal>>

    suspend fun get(id: String): DataResult<AutomationProposal>

    suspend fun create(proposal: AutomationProposal): DataResult<AutomationProposal>

    /** Review only: never applies the workflow or mutates an editor document. */
    suspend fun review(
        id: String,
        decision: ProposalDecision,
        currentRevisionId: String,
        atEpochMs: Long,
    ): DataResult<AutomationProposal>

    suspend fun markStale(
        id: String,
        currentRevisionId: String,
        atEpochMs: Long,
    ): DataResult<AutomationProposal>

    suspend fun delete(id: String): DataResult<Unit>
}
