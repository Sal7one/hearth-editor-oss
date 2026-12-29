package dev.hearth.feature.export

import dev.hearth.core.model.JobKind
import dev.hearth.core.model.JobRecord
import dev.hearth.core.model.JobState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JobActionPolicyTest {
    private fun job(state: JobState): JobRecord =
        JobRecord(
            id = "job-1",
            kind = JobKind.EXPORT,
            title = "Export photo",
            createdAtEpochMs = 1L,
            state = state,
            progress = if (state == JobState.SUCCEEDED) 1.0 else 0.0,
            error = if (state == JobState.FAILED) "Provider denied write" else null,
            outputReference = if (state == JobState.SUCCEEDED) "content://saved/photo" else null,
        )

    @Test
    fun onlySucceededOpenableJobGetsOpen() {
        val state = JobsState(openableIds = setOf("job-1"))
        assertEquals(JobPrimaryAction.Open, job(JobState.SUCCEEDED).primaryAction(state))
        assertNull(job(JobState.RUNNING).primaryAction(state))
        assertNull(job(JobState.FAILED).primaryAction(state))
        assertNull(job(JobState.SUCCEEDED).primaryAction(JobsState()))
    }

    @Test
    fun retryAndCancelNeedExplicitCapabilitiesAndValidStates() {
        val state = JobsState(cancellableIds = setOf("job-1"), retryableIds = setOf("job-1"))
        assertEquals(JobPrimaryAction.Cancel, job(JobState.QUEUED).primaryAction(state))
        assertEquals(JobPrimaryAction.Cancel, job(JobState.RUNNING).primaryAction(state))
        assertEquals(JobPrimaryAction.Retry, job(JobState.FAILED).primaryAction(state))
        assertNull(job(JobState.SUCCEEDED).primaryAction(state))
        assertNull(job(JobState.FAILED).primaryAction(JobsState()))
    }
}
