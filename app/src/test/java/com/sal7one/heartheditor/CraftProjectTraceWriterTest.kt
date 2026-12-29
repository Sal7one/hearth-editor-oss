package com.sal7one.heartheditor

import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CraftProjectTraceWriterTest {
    @Test
    fun retirementDrainsAcceptedRecordsAndClosesAdmission() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val writer = CraftProjectTraceWriter.withSinkForTest(4, {
            object : CraftTraceSink {
                override fun append(line: String) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    events.add(line)
                }
                override fun flush() { events.add("flush") }
                override fun close() { events.add("close") }
            }
        }, { errors.add(it) })
        assertTrue(writer.offer("first"))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertTrue(writer.offer("second"))
        val done = writer.retire()
        assertFalse(done.isCompleted)
        assertFalse(writer.offer("too-late"))
        assertSame(done, writer.retire())
        release.countDown()
        withTimeout(5_000) { done.await() }
        assertEquals(listOf("first", "second", "flush", "close"), events.toList())
        assertTrue(errors.isNotEmpty())
    }

    @Test
    fun boundedQueueReportsRejectionAndFlushIsAnOrderedBarrier() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val writer = CraftProjectTraceWriter.withSinkForTest(1, {
            object : CraftTraceSink {
                override fun append(line: String) {
                    if (line == "first") {
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    events.add(line)
                }
                override fun flush() { events.add("flush") }
                override fun close() { events.add("close") }
            }
        }, { errors.add(it) })
        assertTrue(writer.offer("first"))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertTrue(writer.offer("second"))
        assertFalse(writer.offer("overflow"))
        assertTrue(errors.isNotEmpty())
        release.countDown()
        withTimeout(5_000) { writer.retire().await() }
        assertEquals(listOf("first", "second", "flush", "close"), events.toList())

        val ordered = Collections.synchronizedList(mutableListOf<String>())
        val second = CraftProjectTraceWriter.withSinkForTest(8, {
            object : CraftTraceSink {
                override fun append(line: String) { ordered.add(line) }
                override fun flush() { ordered.add("flush") }
                override fun close() { ordered.add("close") }
            }
        }, {})
        assertTrue(second.offer("before"))
        withTimeout(5_000) { second.flush().await() }
        assertEquals(listOf("before", "flush"), ordered.toList())
        assertTrue(second.offer("after"))
        withTimeout(5_000) { second.retire().await() }
        assertEquals(listOf("before", "flush", "after", "flush", "close"), ordered.toList())
    }

    @Test
    fun ioFailureFailsPendingBarrierAndRetirement() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val writer = CraftProjectTraceWriter.withSinkForTest(4, {
            object : CraftTraceSink {
                override fun append(line: String) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    error("disk failed at /private/secret/user-title.jpg")
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }, { errors.add(it) })
        assertTrue(writer.offer("record"))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val barrier = writer.flush()
        release.countDown()
        val barrierFailure = runCatching { withTimeout(5_000) { barrier.await() } }.exceptionOrNull()
        val finalFailure = runCatching { withTimeout(5_000) { writer.retire().await() } }.exceptionOrNull()
        assertNotNull(barrierFailure)
        assertNotNull(finalFailure)
        assertFalse(writer.offer("lost"))
        assertTrue(errors.any { it.contains("I/O failure") })
        assertTrue(errors.none { it.contains("/private/") || it.contains("user-title") })
    }

    @Test
    fun fileSinkRefusesSymlinkWithoutTouchingTarget() = runBlocking {
        val root = Files.createTempDirectory("hearth-trace-test")
        val outside = root.resolve("outside")
        val project = Files.createDirectory(root.resolve("project"))
        try {
            Files.write(outside, "untouched".toByteArray(Charsets.UTF_8))
            Files.createSymbolicLink(project.resolve("interactions.jsonl"), outside)
            val errors = Collections.synchronizedList(mutableListOf<String>())
            val writer = CraftProjectTraceWriter.open(project.toFile()) { errors.add(it) }
            writer.offer("record")
            val result = runCatching { withTimeout(5_000) { writer.retire().await() } }
            assertTrue(result.isFailure)
            assertEquals("untouched", String(Files.readAllBytes(outside), Charsets.UTF_8))
            assertTrue(errors.isNotEmpty())
        } finally {
            Files.deleteIfExists(project.resolve("interactions.jsonl"))
            Files.deleteIfExists(project)
            Files.deleteIfExists(outside)
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun incompleteFinalTraceLineIsPreservedAndNoNewRecordIsAppended() = runBlocking {
        val project = Files.createTempDirectory("hearth-incomplete-trace")
        val trace = project.resolve("interactions.jsonl")
        val original = "{\"sequence\":0}\n{\"sequence\":".toByteArray(Charsets.UTF_8)
        try {
            Files.write(trace, original)
            val errors = Collections.synchronizedList(mutableListOf<String>())
            val writer = CraftProjectTraceWriter.open(project.toFile()) { errors.add(it) }
            // The offer may race asynchronous sink initialization; retirement is authoritative.
            writer.offer("{\"sequence\":1}")
            val failure = runCatching { withTimeout(5_000) { writer.retire().await() } }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(errors.any { it.contains("incomplete final line") })
            assertArrayEquals(original, Files.readAllBytes(trace))
        } finally {
            Files.deleteIfExists(trace)
            Files.deleteIfExists(project)
        }
    }
}
