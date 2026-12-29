package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlinx.coroutines.flow.StateFlow

interface JobRepository {
    val records: StateFlow<List<JobRecord>>
    /** At most the latest 256 events per retained job. */
    val events: StateFlow<List<JobEvent>>

    suspend fun get(id: String): DataResult<JobRecord>

    suspend fun create(job: JobRecord): DataResult<JobRecord>

    /** Compare-and-set prevents a stale progress/cancel callback from reviving a terminal job. */
    suspend fun transition(
        id: String,
        expectedState: JobState,
        nextState: JobState,
        atEpochMs: Long,
        progress: Double? = null,
        error: String? = null,
        outputReference: String? = null,
        projectId: String? = null,
    ): DataResult<JobRecord>

    suspend fun delete(id: String): DataResult<Unit>
}
