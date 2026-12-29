package com.sal7one.heartheditor

import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftTraceIncidentStoreTest {
    @get:Rule val root = TemporaryFolder()

    @Test
    fun capPreservesExistingRecordsAndCountsUnsafeEntries() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val store = CraftTraceIncidentStore(maxIncidentFiles = 2)
        val first = store.record(id, project, "first") as CraftTraceIncidentWrite.Persisted
        val folder = project.resolve("trace-incidents").toPath()
        val unsafe = folder.resolve("unsafe.json")
        Files.write(unsafe, "preserve me".toByteArray(Charsets.UTF_8))
        val result = store.record(id, project, "overflow") as CraftTraceIncidentWrite.Unrecorded
        assertTrue(result.reason.contains("limit"))
        assertEquals("preserve me", String(Files.readAllBytes(unsafe), Charsets.UTF_8))
        assertTrue(Files.exists(folder.resolve("${first.incident.id}.json")))
        Files.newDirectoryStream(folder, "*.json").use { assertEquals(2, it.count()) }
    }

    @Test
    fun simultaneousStoreInstancesCannotExceedProjectCap() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val stores = List(4) { CraftTraceIncidentStore(maxIncidentFiles = 8) }
        val pool = Executors.newFixedThreadPool(12)
        val start = CountDownLatch(1)
        try {
            val futures = (0 until 24).map { index ->
                pool.submit<CraftTraceIncidentWrite> {
                    check(start.await(5, TimeUnit.SECONDS))
                    stores[index % stores.size].record(id, project, "failure $index")
                }
            }
            start.countDown()
            val results = futures.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(8, results.count { it is CraftTraceIncidentWrite.Persisted })
            assertEquals(16, results.count { it is CraftTraceIncidentWrite.Unrecorded })
            Files.newDirectoryStream(project.resolve("trace-incidents").toPath(), "*.json").use { assertEquals(8, it.count()) }
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun writesIndependentBoundedIncidentsAndNeverConsumesThem() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val store = CraftTraceIncidentStore()
        val first = store.record(id, project, "disk\nfailed") as CraftTraceIncidentWrite.Persisted
        val second = store.record(id, project, "x".repeat(500)) as CraftTraceIncidentWrite.Persisted
        assertNotEquals(first.incident.id, second.incident.id)
        assertEquals("disk failed", first.incident.message)
        assertEquals(256, second.incident.message.length)
        val initial = store.inspect(id, project)
        assertEquals(setOf(first.incident.id, second.incident.id), initial.incidents.map { it.id }.toSet())
        assertTrue(initial.problems.isEmpty())
        assertFalse(initial.moreOnDisk)
        assertEquals(initial, store.inspect(id, project))
    }

    @Test
    fun writeFailureRetainsBoundedProcessFallbackAndReportsOverflow() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val store = CraftTraceIncidentStore(CraftTraceIncidentAtomicWriter { _, _, _ -> error("disk failed") })
        repeat(64) { index ->
            val result = store.record(id, project, "failure $index")
            assertTrue(result is CraftTraceIncidentWrite.InMemory)
            assertEquals("disk failed", (result as CraftTraceIncidentWrite.InMemory).reason)
        }
        assertTrue(store.record(id, project, "overflow") is CraftTraceIncidentWrite.Unrecorded)
        val report = store.inspect(id, project)
        assertEquals(64, report.incidents.size)
        assertEquals(report, store.inspect(id, project))
    }

    @Test
    fun rejectsSymlinkedDirectoryAndPreservesExternalFiles() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val outside = root.newFolder("outside")
        val sentinel = outside.resolve("keep")
        sentinel.writeText("safe")
        Files.createSymbolicLink(project.toPath().resolve("trace-incidents"), outside.toPath())
        val store = CraftTraceIncidentStore()
        assertTrue(store.record(id, project, "failed") is CraftTraceIncidentWrite.InMemory)
        val report = store.inspect(id, project)
        assertEquals(1, report.incidents.size)
        assertTrue(report.problems.isNotEmpty())
        assertEquals("safe", sentinel.readText())
    }

    @Test
    fun malformedAndSymlinkedRecordsAreReportedWithoutRemoval() {
        val id = UUID.randomUUID().toString()
        val project = root.newFolder(id)
        val store = CraftTraceIncidentStore()
        assertTrue(store.record(id, project, "real failure") is CraftTraceIncidentWrite.Persisted)
        val folder = project.resolve("trace-incidents").toPath()
        val malformed = folder.resolve("${UUID.randomUUID()}.json")
        val linked = folder.resolve("${UUID.randomUUID()}.json")
        val outside = root.newFile("external")
        outside.writeText("external")
        Files.write(malformed, "{broken".toByteArray(Charsets.UTF_8))
        Files.createSymbolicLink(linked, outside.toPath())
        val report = store.inspect(id, project)
        assertEquals(1, report.incidents.size)
        assertTrue(report.problems.isNotEmpty())
        assertTrue(Files.exists(malformed))
        assertTrue(Files.isSymbolicLink(linked))
        assertEquals("external", outside.readText())
    }
}
