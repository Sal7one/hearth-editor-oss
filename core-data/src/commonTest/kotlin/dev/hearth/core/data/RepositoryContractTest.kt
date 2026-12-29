package dev.hearth.core.data

import dev.hearth.core.model.*
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

class RepositoryContractTest {
    @Test
    fun successfulDownloadCanLinkItsImportedProject() = runTest {
        val jobs = InMemoryHearthStore().repositories.jobs
        jobs.create(JobRecord("download", JobKind.DOWNLOAD, "Direct MP4", 1)).getOrThrow()
        jobs.transition("download", JobState.QUEUED, JobState.RUNNING, 2).getOrThrow()
        val complete =
            jobs
                .transition(
                    "download",
                    JobState.RUNNING,
                    JobState.SUCCEEDED,
                    3,
                    outputReference = "project:imported",
                    projectId = "imported",
                )
                .getOrThrow()
        assertEquals("imported", complete.projectId)
        assertEquals("project:imported", jobs.get("download").getOrThrow().outputReference)
    }

    private fun workflow() =
        WorkflowDefinition("workflow", "Trim", listOf(WorkflowStep.TrimVideo("trim", 0, 1_000_000)))

    private fun assertFailure(code: DataErrorCode, result: DataResult<*>) {
        assertEquals(code, assertIs<DataResult.Failure>(result).error.code)
    }

    @Test
    fun catalogsPreferencesAndTypedDefinitionsUseSameContract() = runTest {
        val store = InMemoryHearthStore()
        val repos = store.repositories
        val project =
            ProjectSummary("p", "Source", MediaProjectKind.VIDEO, "projects/p/project.json", 1, 2)
        assertEquals(emptyList(), repos.jobs.records.value)
        assertEquals(project, repos.projects.upsert(project).getOrThrow())
        assertEquals(listOf(project), repos.projects.records.value)
        repos.projects.upsert(project.copy(title = "Renamed")).getOrThrow()
        assertEquals("Renamed", repos.projects.get("p").getOrThrow().title)
        val preferences =
            UserPreferences(
                AppLanguage.AR,
                reducedMotion = true,
                autosave = false,
                snapToGrid = false,
                showGrid = true,
            )
        assertEquals(preferences, repos.preferences.save(preferences).getOrThrow())
        assertEquals(preferences, repos.preferences.state.value)
        repos.workflows.upsert(workflow()).getOrThrow()
        val template =
            ProjectTemplate(
                "t",
                "Portrait",
                MediaProjectKind.VIDEO,
                canvas = CanvasSpec(1080, 1920),
                steps = workflow().steps,
                createdAtEpochMs = 1,
            )
        repos.templates.upsert(template).getOrThrow()
        val preset = ExportPreset("e", "PNG", ExportConfiguration(ExportFormat.PNG))
        repos.presets.upsert(preset).getOrThrow()
        assertEquals(template, repos.templates.get("t").getOrThrow())
        assertEquals(preset, repos.presets.get("e").getOrThrow())
        repos.projects.delete("p").getOrThrow()
        assertFailure(DataErrorCode.NOT_FOUND, repos.projects.get("p"))
        store.close().getOrThrow()
        assertFailure(DataErrorCode.CLOSED, repos.workflows.get("workflow"))
    }

    @Test
    fun jobCancellationRejectsLateProgressAndFalseSuccess() = runTest {
        val store = InMemoryHearthStore()
        val jobs = store.repositories.jobs
        val job = JobRecord("j", JobKind.EXPORT, "Export", 1)
        assertFailure(DataErrorCode.INVALID, jobs.create(job.copy(state = JobState.RUNNING)))
        jobs.create(job).getOrThrow()
        jobs.transition("j", JobState.QUEUED, JobState.RUNNING, 2, progress = .2).getOrThrow()
        assertFailure(
            DataErrorCode.INVALID,
            jobs.transition("j", JobState.RUNNING, JobState.RUNNING, 3, progress = .1),
        )
        assertFailure(
            DataErrorCode.INVALID,
            jobs.transition("j", JobState.RUNNING, JobState.RUNNING, 3, progress = 1.0),
        )
        assertFailure(
            DataErrorCode.INVALID,
            jobs.transition("j", JobState.RUNNING, JobState.SUCCEEDED, 3),
        )
        assertFailure(DataErrorCode.CONFLICT, jobs.delete("j"))
        jobs.transition("j", JobState.RUNNING, JobState.CANCEL_REQUESTED, 3).getOrThrow()
        assertFailure(
            DataErrorCode.CONFLICT,
            jobs.transition(
                "j",
                JobState.RUNNING,
                JobState.SUCCEEDED,
                4,
                outputReference = "published",
            ),
        )
        assertFailure(
            DataErrorCode.CONFLICT,
            jobs.transition(
                "j",
                JobState.CANCEL_REQUESTED,
                JobState.SUCCEEDED,
                4,
                outputReference = "published",
            ),
        )
        jobs.transition("j", JobState.CANCEL_REQUESTED, JobState.CANCELLED, 4).getOrThrow()
        assertEquals(
            listOf(
                JobState.QUEUED,
                JobState.RUNNING,
                JobState.CANCEL_REQUESTED,
                JobState.CANCELLED,
            ),
            jobs.events.value.map { it.state },
        )
        assertFailure(
            DataErrorCode.CONFLICT,
            jobs.transition("j", JobState.CANCELLED, JobState.RUNNING, 5),
        )
        jobs.delete("j").getOrThrow()
        assertTrue(jobs.events.value.isEmpty())
        store.close()
    }

    @Test
    fun eventHistoryIsBoundedWithoutInventingCompletion() = runTest {
        val store = InMemoryHearthStore()
        val jobs = store.repositories.jobs
        jobs.create(JobRecord("j", JobKind.IMPORT, "Import", 0)).getOrThrow()
        jobs.transition("j", JobState.QUEUED, JobState.RUNNING, 1).getOrThrow()
        repeat(300) {
            jobs
                .transition(
                    "j",
                    JobState.RUNNING,
                    JobState.RUNNING,
                    it + 2L,
                    progress = it / 1000.0,
                )
                .getOrThrow()
        }
        assertEquals(256, jobs.events.value.size)
        assertEquals(301L, jobs.events.value.last().sequence)
        assertEquals(JobState.RUNNING, jobs.get("j").getOrThrow().state)
        val done =
            jobs
                .transition(
                    "j",
                    JobState.RUNNING,
                    JobState.SUCCEEDED,
                    302,
                    outputReference = "asset:verified-source",
                )
                .getOrThrow()
        assertEquals(1.0, done.progress)
        assertEquals("asset:verified-source", done.outputReference)
        store.close()
    }

    @Test
    fun proposalsRequireCurrentRevisionAndReviewDoesNotApplyWorkflow() = runTest {
        val store = InMemoryHearthStore()
        val repo = store.repositories.proposals
        val proposal = AutomationProposal("a", "p", "revision-1", workflow(), 1)
        repo.create(proposal).getOrThrow()
        assertFailure(
            DataErrorCode.CONFLICT,
            repo.review("a", ProposalDecision.ACCEPT, "revision-2", 2),
        )
        assertEquals(ProposalStatus.PROPOSED, repo.get("a").getOrThrow().status)
        assertEquals(ProposalStatus.STALE, repo.markStale("a", "revision-2", 3).getOrThrow().status)
        assertFailure(
            DataErrorCode.CONFLICT,
            repo.review("a", ProposalDecision.ACCEPT, "revision-1", 4),
        )
        repo.create(proposal.copy(id = "b")).getOrThrow()
        assertEquals(
            ProposalStatus.ACCEPTED,
            repo.review("b", ProposalDecision.ACCEPT, "revision-1", 3).getOrThrow().status,
        )
        assertTrue(store.repositories.jobs.records.value.isEmpty())
        assertTrue(store.repositories.projects.records.value.isEmpty())
        store.close()
    }

    @Test
    fun failedStorageDoesNotPublishStateAndDuplicateCreationIsSerialized() = runTest {
        val rows = MemoryRecordStorage()
        var reject = true
        val backend =
            object : RecordStorage {
                override fun readAll() = rows.readAll()

                override fun apply(mutations: List<StorageMutation>) {
                    if (reject) error("Injected disk failure")
                    rows.apply(mutations)
                }

                override fun close() = Unit
            }
        val store = RepositoryStore(backend, emptyList(), Dispatchers.Default)
        val jobs = store.repositories.jobs
        val job = JobRecord("j", JobKind.DOWNLOAD, "Request", 0)
        assertFailure(DataErrorCode.STORAGE, jobs.create(job))
        assertTrue(jobs.records.value.isEmpty())
        assertTrue(jobs.events.value.isEmpty())
        assertTrue(rows.readAll().isEmpty())
        reject = false
        val results = List(8) { async { jobs.create(job) } }.awaitAll()
        assertEquals(1, results.count { it is DataResult.Success })
        assertEquals(
            7,
            results.count { it is DataResult.Failure && it.error.code == DataErrorCode.CONFLICT },
        )
        assertEquals(1, jobs.events.value.size)
        store.close()
    }

    @Test
    fun memoryTransactionsRollBackAndStoredPayloadIdsAreValidated() {
        val storage = MemoryRecordStorage()
        val record = StoredRecord("projects", "p", "payload")
        assertFailsWith<DataException> {
            storage.apply(
                listOf(
                    StorageMutation.Put(record),
                    StorageMutation.Put(record, requireAbsent = true),
                )
            )
        }
        assertTrue(storage.readAll().isEmpty())
        assertFailsWith<IllegalArgumentException> {
            RepositoryStore(
                storage,
                listOf(
                    StoredRecord(
                        "projects",
                        "wrong",
                        """{"id":"p","title":"Photo","kind":"PHOTO","documentRelativePath":"p/project.json","createdAtEpochMs":0,"updatedAtEpochMs":0}""",
                    )
                ),
                Dispatchers.Default,
            )
        }
    }
}
