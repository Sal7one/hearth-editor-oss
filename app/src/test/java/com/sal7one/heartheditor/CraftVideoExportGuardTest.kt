package com.sal7one.heartheditor

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CraftVideoExportGuardTest {
    @Test
    fun nativeProgressUsesKnownWorkAndDoesNotSignalPrematureCompletion() {
        fun progress(json: String) = craftVideoExportProgress(
            kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject
        )
        assertEquals(0.5f, progress("""{"done":5,"total":10}"""))
        assertEquals(0.25f, progress("""{"progress":0.25}"""))
        assertEquals(0.99f, progress("""{"done":9,"total":9,"progress":1.0}"""))
        assertNull(progress("""{"done":0,"total":0,"progress":0}"""))
        assertNull(progress("""{"progress":"0.5"}"""))
        assertNull(progress("""{"progress":-2}"""))
        assertNull(progress("""{"progress":99}"""))
    }

    @Test
    fun progressRecoversFromUnknownStateAndRetriesCancellation() = runBlocking {
        val cancels = AtomicInteger()
        val polls = AtomicInteger()
        val port = object : CraftVideoExportPort {
            override suspend fun start() = """{"version":1,"state":"started","job":6}"""
            override suspend fun cancel(job: Long) {
                if (cancels.incrementAndGet() == 1) error("Temporary cancellation failure")
            }
            override suspend fun jobs() = when {
                polls.incrementAndGet() == 1 -> "[]"
                cancels.get() < 2 -> """[{"id":6,"finished":false,"progress":0.75}]"""
                else -> """[{"id":6,"finished":true,"result":{"error":"cancelled"}}]"""
            }
        }
        val guard = CraftVideoExportGuard.start(port)
        val running = withTimeout(5_000) { guard.status.first { it is CraftVideoExportStatus.Running } }
        assertEquals(0.75f, (running as CraftVideoExportStatus.Running).progress)
        guard.requestCancel()
        withTimeout(5_000) { guard.awaitQuiescent() }
        assertEquals(2, cancels.get())
        assertTrue(guard.status.value is CraftVideoExportStatus.Finished)
    }

    @Test
    fun cancelWaitsForObservedTerminalJobBeforeQuiescence() = runBlocking {
        val finish = CompletableDeferred<Unit>()
        val cancelSent = CompletableDeferred<Unit>()
        val port = object : CraftVideoExportPort {
            override suspend fun start() = """{"version":1,"state":"started","job":7}"""
            override suspend fun cancel(job: Long) { assertEquals(7L, job); cancelSent.complete(Unit) }
            override suspend fun jobs(): String = if (finish.isCompleted)
                """[{"id":7,"finished":true,"result":{"error":"cancelled"}}]"""
            else """[{"id":7,"finished":false,"result":null}]"""
        }
        val guard = CraftVideoExportGuard.start(port)
        withTimeout(5_000) { guard.status.first { it is CraftVideoExportStatus.Running } }
        guard.requestCancel()
        withTimeout(5_000) { cancelSent.await() }
        val settled = async { guard.awaitQuiescent() }
        assertFalse(settled.isCompleted)
        finish.complete(Unit)
        withTimeout(5_000) { settled.await() }
        assertTrue(guard.status.value is CraftVideoExportStatus.Finished)
    }

    @Test
    fun transientMissingJobDoesNotCountAsCompletion() = runBlocking {
        val allowTerminal = CompletableDeferred<Unit>()
        val polls = AtomicInteger()
        val port = object : CraftVideoExportPort {
            override suspend fun start() = """{"version":1,"state":"started","job":4}"""
            override suspend fun cancel(job: Long) = Unit
            override suspend fun jobs(): String {
                polls.incrementAndGet()
                return if (allowTerminal.isCompleted) """[{"id":4,"finished":true,"result":{}}]""" else "[]"
            }
        }
        val guard = CraftVideoExportGuard.start(port)
        withTimeout(5_000) { guard.status.first { it is CraftVideoExportStatus.Waiting } }
        val settled = async { guard.awaitQuiescent() }
        assertFalse(settled.isCompleted)
        allowTerminal.complete(Unit)
        withTimeout(5_000) { settled.await() }
        assertTrue(polls.get() >= 2)
    }

    @Test
    fun unknownStartResultCannotBeMistakenForSafeTeardown() = runBlocking {
        val port = object : CraftVideoExportPort {
            override suspend fun start() = "{}"
            override suspend fun cancel(job: Long) = Unit
            override suspend fun jobs() = "[]"
        }
        val guard = CraftVideoExportGuard.start(port)
        val status = withTimeout(5_000) { guard.status.first { it is CraftVideoExportStatus.Waiting } }
        assertNull((status as CraftVideoExportStatus.Waiting).job)
        val settled = async { guard.awaitQuiescent() }
        assertFalse(settled.isCompleted)
        settled.cancel()
    }

    @Test
    fun provenStartRejectionIsQuiescentAndKeepsNativeReason() = runBlocking {
        val port = object : CraftVideoExportPort {
            override suspend fun start() = """{"version":1,"state":"rejected","message":"Encoder unavailable"}"""
            override suspend fun cancel(job: Long) { fail("No job exists") }
            override suspend fun jobs(): String { fail("No job exists"); return "[]" }
        }
        val guard = CraftVideoExportGuard.start(port)
        withTimeout(5_000) { guard.awaitQuiescent() }
        assertEquals("Encoder unavailable", (guard.status.value as CraftVideoExportStatus.Rejected).message)
    }

    @Test
    fun malformedRejectionDoesNotProveQuiescence() = runBlocking {
        val port = object : CraftVideoExportPort {
            override suspend fun start() = """{"version":1,"state":"rejected"}"""
            override suspend fun cancel(job: Long) = Unit
            override suspend fun jobs() = "[]"
        }
        val guard = CraftVideoExportGuard.start(port)
        val status = withTimeout(5_000) { guard.status.first { it is CraftVideoExportStatus.Waiting } }
        assertNull((status as CraftVideoExportStatus.Waiting).job)
        val settled = async { guard.awaitQuiescent() }
        assertFalse(settled.isCompleted)
        settled.cancel()
    }

    @Test
    fun ambiguousTerminalRecordsRetainStagingUntilStrictConfirmation() = runBlocking {
        for (malformed in listOf(
            """{"id":"4","finished":true,"result":{}}""",
            """{"id":4,"job":5,"finished":true,"result":{}}""",
            """{"id":4,"finished":"true","result":{}}""",
            """{"id":4,"finished":true,"result":{}},{"job":4,"finished":false}""",
        )) {
            val confirm = CompletableDeferred<Unit>()
            val port = object : CraftVideoExportPort {
                override suspend fun start() = """{"version":1,"state":"started","job":4}"""
                override suspend fun cancel(job: Long) = Unit
                override suspend fun jobs() = if (confirm.isCompleted)
                    """{"jobs":[{"id":"17"},{"job":4,"finished":true,"result":{}}]}"""
                else "[$malformed]"
            }
            val guard = CraftVideoExportGuard.start(port)
            val status = withTimeout(5_000) { guard.status.first { it !is CraftVideoExportStatus.Starting } }
            assertTrue(status is CraftVideoExportStatus.Waiting)
            confirm.complete(Unit)
            withTimeout(5_000) { guard.awaitQuiescent() }
            assertTrue(guard.status.value is CraftVideoExportStatus.Finished)
        }
    }
}
