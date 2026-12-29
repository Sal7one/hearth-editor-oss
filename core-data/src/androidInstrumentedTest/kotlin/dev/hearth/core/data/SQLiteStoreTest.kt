package dev.hearth.core.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.hearth.core.model.*
import java.io.File
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SQLiteStoreTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun name() = "hearth-store-test-${UUID.randomUUID()}.db"

    private val project =
        ProjectSummary(
            "p",
            "Original project",
            MediaProjectKind.VIDEO,
            "projects/p/project.json",
            1,
            2,
        )
    private val preferences = UserPreferences(AppLanguage.ZH, true, false, false, true)
    private val workflow =
        WorkflowDefinition("w", "Trim", listOf(WorkflowStep.TrimVideo("trim", 0, 1_000_000)))

    @Test
    fun sqliteReopenRetainsAllUserRecordsAndNeverTouchesProjectFiles() = runBlocking {
        val name = name()
        val sentinel = File(context.filesDir, "unrelated-document-${UUID.randomUUID()}.json")
        sentinel.writeText("authoritative document remains outside library DB")
        var store: AndroidHearthStore? = null
        try {
            store = AndroidHearthStore.open(context, name, 100).getOrThrow()
            val repo = store.repositories
            assertTrue(repo.jobs.records.value.isEmpty())
            repo.projects.upsert(project).getOrThrow()
            repo.preferences.save(preferences).getOrThrow()
            repo.workflows.upsert(workflow).getOrThrow()
            val template =
                ProjectTemplate(
                    "t",
                    "Saved setup",
                    MediaProjectKind.VIDEO,
                    steps = workflow.steps,
                    createdAtEpochMs = 1,
                )
            val preset = ExportPreset("e", "PNG", ExportConfiguration(ExportFormat.PNG))
            repo.templates.upsert(template).getOrThrow()
            repo.presets.upsert(preset).getOrThrow()
            repo.proposals.create(AutomationProposal("a", "p", "rev1", workflow, 1)).getOrThrow()
            repo.proposals.review("a", ProposalDecision.ACCEPT, "rev1", 2).getOrThrow()
            repo.jobs.create(JobRecord("j", JobKind.EXPORT, "Active at shutdown", 1)).getOrThrow()
            repo.jobs
                .transition("j", JobState.QUEUED, JobState.RUNNING, 2, progress = .25)
                .getOrThrow()
            store.close().getOrThrow()

            store = AndroidHearthStore.open(context, name, 100).getOrThrow()
            val reopened = store.repositories
            assertEquals(project, reopened.projects.get("p").getOrThrow())
            assertEquals(preferences, reopened.preferences.state.value)
            assertEquals(workflow, reopened.workflows.get("w").getOrThrow())
            assertEquals(template, reopened.templates.get("t").getOrThrow())
            assertEquals(preset, reopened.presets.get("e").getOrThrow())
            assertEquals(ProposalStatus.ACCEPTED, reopened.proposals.get("a").getOrThrow().status)
            val interrupted = reopened.jobs.get("j").getOrThrow()
            assertEquals(JobState.INTERRUPTED, interrupted.state)
            assertEquals(.25, interrupted.progress)
            assertNull(interrupted.outputReference)
            assertEquals(
                listOf(JobState.QUEUED, JobState.RUNNING, JobState.INTERRUPTED),
                reopened.jobs.events.value.map { it.state },
            )
            reopened.projects.delete("p").getOrThrow()
            assertEquals("authoritative document remains outside library DB", sentinel.readText())
        } finally {
            store?.close()
            context.deleteDatabase(name)
            sentinel.delete()
        }
    }

    @Test
    fun migratesVersionOneWithoutLosingIndexOrPreferences() = runBlocking {
        val name = name()
        val file = context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE records(collection TEXT NOT NULL CHECK(collection IN ('projects','preferences')), " +
                    "id TEXT NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(collection,id))"
            )
            db.execSQL(
                "INSERT INTO records VALUES(?,?,?)",
                arrayOf("projects", "p", Json.encodeToString(project)),
            )
            db.execSQL(
                "INSERT INTO records VALUES(?,?,?)",
                arrayOf("preferences", "user", Json.encodeToString(preferences)),
            )
            db.version = 1
        }
        var store: AndroidHearthStore? = null
        try {
            store = AndroidHearthStore.open(context, name, 10).getOrThrow()
            assertEquals(project, store.repositories.projects.get("p").getOrThrow())
            assertEquals(preferences, store.repositories.preferences.state.value)
            store.repositories.workflows.upsert(workflow).getOrThrow()
            store.close().getOrThrow()
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals(AndroidHearthStore.SCHEMA_VERSION, db.version)
            }
            store = AndroidHearthStore.open(context, name, 20).getOrThrow()
            assertEquals(workflow, store.repositories.workflows.get("w").getOrThrow())
        } finally {
            store?.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun failedEventInsertRollsBackJobAndDoesNotEmitCommittedState() = runBlocking {
        val name = name()
        val store = AndroidHearthStore.open(context, name, 1).getOrThrow()
        try {
            val jobs = store.repositories.jobs
            val queued = JobRecord("j", JobKind.EXPORT, "Transactional export", 1)
            jobs.create(queued).getOrThrow()
            SQLiteDatabase.openDatabase(
                    context.getDatabasePath(name).path,
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                )
                .use { db ->
                    db.execSQL(
                        "CREATE TRIGGER reject_event BEFORE INSERT ON records WHEN NEW.collection='job_events' " +
                            "BEGIN SELECT RAISE(ABORT, 'injected event write failure'); END"
                    )
                }
            val failure =
                assertIs<DataResult.Failure>(
                    jobs.transition("j", JobState.QUEUED, JobState.RUNNING, 2)
                )
            assertEquals(DataErrorCode.STORAGE, failure.error.code)
            assertEquals(listOf(queued), jobs.records.value)
            assertEquals(1, jobs.events.value.size)
            store.close().getOrThrow()
            val reopened = AndroidHearthStore.open(context, name, 3).getOrThrow()
            try {
                assertEquals(queued, reopened.repositories.jobs.get("j").getOrThrow())
                assertEquals(1, reopened.repositories.jobs.events.value.size)
            } finally {
                reopened.close()
            }
        } finally {
            store.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun futureVersionAndCorruptPayloadFailWithoutResettingData() = runBlocking {
        val name = name()
        val file = context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                db.execSQL(
                    "CREATE TABLE records(collection TEXT NOT NULL,id TEXT NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(collection,id))"
                )
                db.execSQL("INSERT INTO records VALUES('projects','p','invalid json sentinel')")
                db.version = 99
            }
            assertIs<DataResult.Failure>(AndroidHearthStore.open(context, name, 1))
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                assertEquals(99, db.version)
                db.version = AndroidHearthStore.SCHEMA_VERSION
            }
            val corrupt = assertIs<DataResult.Failure>(AndroidHearthStore.open(context, name, 1))
            assertEquals(DataErrorCode.CORRUPT, corrupt.error.code)
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery(
                        "SELECT payload FROM records WHERE collection='projects' AND id='p'",
                        null,
                    )
                    .use {
                        assertTrue(it.moveToFirst())
                        assertEquals("invalid json sentinel", it.getString(0))
                    }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
