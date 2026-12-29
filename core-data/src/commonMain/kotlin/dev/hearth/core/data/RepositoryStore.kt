package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

internal class RepositoryStore(
    private val storage: RecordStorage,
    private val initial: List<StoredRecord>,
    private val dispatcher: CoroutineDispatcher,
) : HearthStore {
    private val mutex = Mutex()
    private var closed = false
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
    }
    private val initialRows = initial.associateBy { it.collection to it.id }
    private val committedRows = initialRows.toMutableMap()

    init {
        require(initialRows.size == initial.size) { "Duplicate stored record" }
        require(initial.all { it.collection in collections }) { "Unknown stored collection" }
        require(initial.filter { it.collection == "preferences" }.all { it.id == "user" }) {
            "Invalid preferences key"
        }
    }

    private fun <T> decode(
        collection: String,
        serializer: KSerializer<T>,
        id: (T) -> String,
    ): List<T> =
        initial
            .filter { it.collection == collection }
            .map { stored ->
                json.decodeFromString(serializer, stored.payload).also {
                    require(id(it) == stored.id) { "Stored ID does not match payload" }
                }
            }

    private fun <T> row(
        collection: String,
        id: String,
        serializer: KSerializer<T>,
        value: T,
    ): StoredRecord {
        val payload = json.encodeToString(serializer, value)
        require(payload.length <= 262_144) { "Record exceeds metadata size limit" }
        return StoredRecord(collection, id, payload)
    }

    private fun commit(mutations: List<StorageMutation>) {
        storage.apply(mutations)
        for (mutation in mutations) when (mutation) {
            is StorageMutation.Put ->
                committedRows[mutation.record.collection to mutation.record.id] = mutation.record
            is StorageMutation.Delete -> committedRows.remove(mutation.collection to mutation.id)
        }
    }

    private suspend fun <T> access(block: () -> T): DataResult<T> =
        withContext(dispatcher) {
            mutex.withLock {
                if (closed)
                    return@withLock DataResult.Failure(
                        DataError(DataErrorCode.CLOSED, "Store is closed")
                    )
                try {
                    DataResult.Success(block())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: DataException) {
                    DataResult.Failure(error.error)
                } catch (error: IllegalArgumentException) {
                    DataResult.Failure(
                        DataError(DataErrorCode.INVALID, error.message ?: "Invalid record")
                    )
                } catch (error: Exception) {
                    DataResult.Failure(
                        DataError(
                            DataErrorCode.STORAGE,
                            error.message ?: "Storage operation failed",
                        )
                    )
                }
            }
        }

    private inner class Catalog<T : IdentifiedRecord>(
        private val collection: String,
        private val serializer: KSerializer<T>,
    ) : RecordRepository<T> {
        private val state =
            MutableStateFlow(decode(collection, serializer) { it.id }.sortedBy { it.id })
        override val records: StateFlow<List<T>> = state.asStateFlow()

        init {
            for (record in state.value) require(initialRows[collection to record.id] != null) {
                "Stored ID does not match payload"
            }
        }

        override suspend fun get(id: String): DataResult<T> = access {
            state.value.find { it.id == id }
                ?: fail(DataErrorCode.NOT_FOUND, "Record not found: $id")
        }

        override suspend fun upsert(record: T): DataResult<T> = access {
            // Round-trip makes a detached snapshot: mutable caller-owned lists cannot rewrite
            // persisted state.
            val encoded = row(collection, record.id, serializer, record)
            val snapshot = json.decodeFromString(serializer, encoded.payload)
            commit(listOf(StorageMutation.Put(encoded)))
            state.value =
                (state.value.filterNot { it.id == record.id } + snapshot).sortedBy { it.id }
            snapshot
        }

        override suspend fun delete(id: String): DataResult<Unit> = access {
            if (state.value.none { it.id == id })
                fail(DataErrorCode.NOT_FOUND, "Record not found: $id")
            commit(listOf(StorageMutation.Delete(collection, id)))
            state.value = state.value.filterNot { it.id == id }
        }
    }

    private inner class Preferences : PreferencesRepository {
        private val value =
            MutableStateFlow(
                decode("preferences", UserPreferences.serializer()) { "user" }.singleOrNull()
                    ?: UserPreferences()
            )
        override val state: StateFlow<UserPreferences> = value.asStateFlow()

        override suspend fun save(preferences: UserPreferences): DataResult<UserPreferences> =
            access {
                commit(
                    listOf(
                        StorageMutation.Put(
                            row("preferences", "user", UserPreferences.serializer(), preferences)
                        )
                    )
                )
                value.value = preferences
                preferences
            }
    }

    private inner class Jobs : JobRepository {
        private val state =
            MutableStateFlow(
                decode("jobs", JobRecord.serializer()) { it.id }
                    .sortedByDescending { it.createdAtEpochMs }
            )
        private val history =
            MutableStateFlow(
                decode("job_events", JobEvent.serializer(), ::eventId)
                    .sortedWith(compareBy({ it.jobId }, { it.sequence }))
            )
        override val records: StateFlow<List<JobRecord>> = state.asStateFlow()
        override val events: StateFlow<List<JobEvent>> = history.asStateFlow()

        init {
            require(state.value.all { initialRows["jobs" to it.id] != null }) {
                "Stored job ID does not match payload"
            }
            require(
                history.value.all { event ->
                    state.value.any { it.id == event.jobId } &&
                        initialRows["job_events" to eventId(event)] != null
                }
            ) {
                "Orphan or mismatched job event"
            }
            require(history.value.groupBy { it.jobId }.values.all { it.size <= 256 }) {
                "Job event history exceeds limit"
            }
        }

        private fun eventId(event: JobEvent) = "${event.jobId}:${event.sequence}"

        private fun find(id: String) =
            state.value.find { it.id == id } ?: fail(DataErrorCode.NOT_FOUND, "Job not found: $id")

        private fun put(job: JobRecord, previous: JobRecord?): JobRecord {
            val previousEvents = history.value.filter { it.jobId == job.id }
            val sequence =
                previousEvents
                    .maxOfOrNull { it.sequence }
                    ?.let {
                        check(it < Long.MAX_VALUE) { "Job event sequence exhausted" }
                        it + 1
                    } ?: 0
            val event = JobEvent(job.id, sequence, job.state, job.updatedAtEpochMs, job.error)
            val retained = (previousEvents + event).takeLast(256)
            val removed = previousEvents.take((previousEvents.size + 1 - 256).coerceAtLeast(0))
            val mutations =
                listOf(
                    StorageMutation.Put(
                        row("jobs", job.id, JobRecord.serializer(), job),
                        expectedPayload =
                            previous?.let { committedRows["jobs" to it.id]!!.payload },
                        requireAbsent = previous == null,
                    ),
                    StorageMutation.Put(
                        row("job_events", eventId(event), JobEvent.serializer(), event),
                        requireAbsent = true,
                    ),
                ) + removed.map { StorageMutation.Delete("job_events", eventId(it)) }
            commit(mutations)
            state.value =
                (state.value.filterNot { it.id == job.id } + job).sortedByDescending {
                    it.createdAtEpochMs
                }
            history.value =
                (history.value.filterNot { it.jobId == job.id } + retained).sortedWith(
                    compareBy({ it.jobId }, { it.sequence })
                )
            return job
        }

        override suspend fun get(id: String): DataResult<JobRecord> = access { find(id) }

        override suspend fun create(job: JobRecord): DataResult<JobRecord> = access {
            require(
                job.state == JobState.QUEUED &&
                    job.progress == 0.0 &&
                    job.error == null &&
                    job.outputReference == null
            ) {
                "A new job must be queued without a result"
            }
            if (state.value.any { it.id == job.id })
                fail(DataErrorCode.CONFLICT, "Job already exists: ${job.id}")
            put(job, null)
        }

        override suspend fun transition(
            id: String,
            expectedState: JobState,
            nextState: JobState,
            atEpochMs: Long,
            progress: Double?,
            error: String?,
            outputReference: String?,
            projectId: String?,
        ): DataResult<JobRecord> = access {
            val old = find(id)
            if (old.state != expectedState)
                fail(DataErrorCode.CONFLICT, "Job state changed: ${old.state}")
            val allowed =
                when (old.state) {
                    JobState.QUEUED -> setOf(JobState.RUNNING, JobState.CANCELLED, JobState.FAILED)
                    JobState.RUNNING ->
                        setOf(
                            JobState.RUNNING,
                            JobState.CANCEL_REQUESTED,
                            JobState.SUCCEEDED,
                            JobState.FAILED,
                            JobState.CANCELLED,
                            JobState.INTERRUPTED,
                        )
                    JobState.CANCEL_REQUESTED ->
                        setOf(JobState.CANCELLED, JobState.FAILED, JobState.INTERRUPTED)
                    else -> emptySet()
                }
            if (nextState !in allowed)
                fail(DataErrorCode.CONFLICT, "Invalid job transition ${old.state} to $nextState")
            require(atEpochMs >= old.updatedAtEpochMs) { "Job time cannot move backwards" }
            val nextProgress =
                if (nextState == JobState.SUCCEEDED) 1.0 else progress ?: old.progress
            require(nextProgress >= old.progress) { "Job progress cannot move backwards" }
            require(nextState == JobState.SUCCEEDED || nextProgress < 1.0) {
                "Only successful completion may report 100 percent"
            }
            require(nextState in setOf(JobState.FAILED, JobState.INTERRUPTED) || error == null) {
                "Error belongs to a failed or interrupted job"
            }
            require(
                projectId == null || nextState in setOf(JobState.SUCCEEDED, JobState.INTERRUPTED)
            ) {
                "Project handoff belongs to a terminal job"
            }
            put(
                old.copy(
                    state = nextState,
                    updatedAtEpochMs = atEpochMs,
                    progress = nextProgress,
                    error = error,
                    outputReference = outputReference,
                    projectId = projectId ?: old.projectId,
                ),
                old,
            )
        }

        override suspend fun delete(id: String): DataResult<Unit> = access {
            val job = find(id)
            if (job.state == JobState.RUNNING || job.state == JobState.CANCEL_REQUESTED) {
                fail(DataErrorCode.CONFLICT, "Cannot delete an active job")
            }
            commit(
                listOf(StorageMutation.Delete("jobs", id, committedRows["jobs" to id]!!.payload)) +
                    history.value
                        .filter { it.jobId == id }
                        .map { StorageMutation.Delete("job_events", eventId(it)) }
            )
            state.value = state.value.filterNot { it.id == id }
            history.value = history.value.filterNot { it.jobId == id }
        }

        fun recoverInterrupted(atEpochMs: Long) {
            val active =
                state.value.filter {
                    it.state == JobState.RUNNING || it.state == JobState.CANCEL_REQUESTED
                }
            // Each record/event pair is transactional. A later reopen resumes remaining recovery if
            // one commit fails.
            for (old in active) put(
                old.copy(
                    state = JobState.INTERRUPTED,
                    updatedAtEpochMs = maxOf(atEpochMs, old.updatedAtEpochMs),
                    error = "Work was interrupted before a terminal result was recorded",
                ),
                old,
            )
        }
    }

    private inner class Proposals : ProposalRepository {
        private val state =
            MutableStateFlow(
                decode("proposals", AutomationProposal.serializer()) { it.id }.sortedBy { it.id }
            )
        override val records: StateFlow<List<AutomationProposal>> = state.asStateFlow()

        init {
            require(state.value.all { initialRows["proposals" to it.id] != null }) {
                "Stored proposal ID does not match payload"
            }
        }

        private fun find(id: String) =
            state.value.find { it.id == id }
                ?: fail(DataErrorCode.NOT_FOUND, "Proposal not found: $id")

        private fun put(value: AutomationProposal, old: AutomationProposal?): AutomationProposal {
            val encoded = row("proposals", value.id, AutomationProposal.serializer(), value)
            val snapshot = json.decodeFromString(AutomationProposal.serializer(), encoded.payload)
            commit(
                listOf(
                    StorageMutation.Put(
                        encoded,
                        old?.let {
                            committedRows["proposals" to it.id]!!.payload
                        },
                        requireAbsent = old == null,
                    )
                )
            )
            state.value =
                (state.value.filterNot { it.id == value.id } + snapshot).sortedBy { it.id }
            return snapshot
        }

        override suspend fun get(id: String): DataResult<AutomationProposal> = access { find(id) }

        override suspend fun create(proposal: AutomationProposal): DataResult<AutomationProposal> =
            access {
                require(proposal.status == ProposalStatus.PROPOSED) {
                    "A new proposal must await review"
                }
                if (state.value.any { it.id == proposal.id })
                    fail(DataErrorCode.CONFLICT, "Proposal already exists")
                put(proposal, null)
            }

        override suspend fun review(
            id: String,
            decision: ProposalDecision,
            currentRevisionId: String,
            atEpochMs: Long,
        ): DataResult<AutomationProposal> = access {
            val old = find(id)
            if (old.status != ProposalStatus.PROPOSED)
                fail(DataErrorCode.CONFLICT, "Proposal was already reviewed")
            if (decision == ProposalDecision.ACCEPT && currentRevisionId != old.baseRevisionId) {
                fail(DataErrorCode.CONFLICT, "Proposal belongs to an older document revision")
            }
            put(
                old.copy(
                    status =
                        if (decision == ProposalDecision.ACCEPT) ProposalStatus.ACCEPTED
                        else ProposalStatus.REJECTED,
                    reviewedAgainstRevisionId = currentRevisionId,
                    reviewedAtEpochMs = atEpochMs,
                ),
                old,
            )
        }

        override suspend fun markStale(
            id: String,
            currentRevisionId: String,
            atEpochMs: Long,
        ): DataResult<AutomationProposal> = access {
            val old = find(id)
            if (old.status != ProposalStatus.PROPOSED)
                fail(DataErrorCode.CONFLICT, "Proposal was already reviewed")
            require(currentRevisionId != old.baseRevisionId) {
                "Proposal still belongs to the current revision"
            }
            put(
                old.copy(
                    status = ProposalStatus.STALE,
                    reviewedAgainstRevisionId = currentRevisionId,
                    reviewedAtEpochMs = atEpochMs,
                ),
                old,
            )
        }

        override suspend fun delete(id: String): DataResult<Unit> = access {
            val old = find(id)
            commit(
                listOf(
                    StorageMutation.Delete(
                        "proposals",
                        id,
                        committedRows["proposals" to id]!!.payload,
                    )
                )
            )
            state.value = state.value.filterNot { it.id == id }
        }
    }

    private val jobs = Jobs()
    override val repositories =
        HearthRepositories(
            projects = Catalog("projects", ProjectSummary.serializer()),
            preferences = Preferences(),
            jobs = jobs,
            presets = Catalog("presets", ExportPreset.serializer()),
            templates = Catalog("templates", ProjectTemplate.serializer()),
            workflows = Catalog("workflows", WorkflowDefinition.serializer()),
            proposals = Proposals(),
            craftRecipes = Catalog(CRAFT_RECIPES, SavedCraftRecipe.serializer()),
        )

    internal suspend fun recoverInterrupted(atEpochMs: Long): DataResult<Unit> = access {
        jobs.recoverInterrupted(atEpochMs)
    }

    override suspend fun close(): DataResult<Unit> =
        withContext(dispatcher) {
            mutex.withLock {
                if (closed) DataResult.Success(Unit)
                else
                    try {
                        storage.close()
                        closed = true
                        DataResult.Success(Unit)
                    } catch (error: Exception) {
                        DataResult.Failure(
                            DataError(DataErrorCode.STORAGE, error.message ?: "Cannot close store")
                        )
                    }
            }
        }
}
