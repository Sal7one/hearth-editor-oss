package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftTraceOrigin
import dev.hearth.core.automation.CraftTracePhase
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CraftTraceRecorderTest {
    @Test
    fun commandCatalogIsScopedToWriterProjectAndSession() = runBlocking {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        fun writer() = CraftProjectTraceWriter.withSinkForTest(8, {
            object : CraftTraceSink {
                override fun append(line: String) { lines.add(line) }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }, { error(it) })
        val current = writer()
        val stale = writer()
        val recorder = CraftTraceRecorder(onFailure = { error(it) })
        val project = CraftProject("project-a", "Photo", true, 0)
        recorder.start()
        recorder.attach(project.id, current)
        val oldSession = requireNotNull(recorder.catalogSession(project.id, current))
        assertFalse(recorder.setTrustedCommands("project-b", current, oldSession, listOf("image.crop")))
        assertFalse(recorder.setTrustedCommands(project.id, stale, oldSession, listOf("image.crop")))
        recorder.start()
        assertFalse(recorder.setTrustedCommands(project.id, current, oldSession, listOf("image.crop")))
        val session = requireNotNull(recorder.catalogSession(project.id, current))
        assertTrue(recorder.setTrustedCommands(project.id, current, session, listOf("image.crop")))
        recorder.record(project, "1", CraftTracePhase.SELECTED, "image.crop")
        recorder.record(project, "1", CraftTracePhase.SELECTED, "Private_Project_Secret")
        assertTrue(recorder.detach(project.id, current))
        assertFalse(recorder.setTrustedCommands(project.id, current, session, listOf("type.create")))
        withTimeout(5_000) { current.retire().await(); stale.retire().await() }
        assertEquals(2, lines.size)
        val known = Json.parseToJsonElement(lines[0]).jsonObject
        val unknown = Json.parseToJsonElement(lines[1]).jsonObject
        assertEquals("image.crop", known.getValue("commandId").jsonPrimitive.content)
        assertTrue(unknown["commandId"] == null || unknown["commandId"] is JsonNull)
        assertTrue(unknown.getValue("details").jsonObject.getValue("redacted").jsonPrimitive.boolean)
        assertFalse(lines[1].contains("Private_Project_Secret"))
    }

    @Test
    fun attachmentRequiresMatchingProjectAndCannotBeDetachedByAnOldOwner() = runBlocking {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        fun writer() = CraftProjectTraceWriter.withSinkForTest(8, {
            object : CraftTraceSink {
                override fun append(line: String) { lines.add(line) }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }, { errors.add(it) })
        val current = writer()
        val stale = writer()
        val recorder = CraftTraceRecorder(onFailure = { errors.add(it) })
        val photo = CraftProject("project-a", "Photo", true, 0)
        val other = photo.copy(id = "project-b")
        recorder.start()
        recorder.record(photo, "1", CraftTracePhase.OPENED)
        recorder.attach(photo.id, current)
        recorder.record(other, "1", CraftTracePhase.SELECTED)
        assertFalse(recorder.detach(other.id, current))
        assertFalse(recorder.detach(photo.id, stale))
        recorder.record(photo, "1", CraftTracePhase.APPLIED, origin = CraftTraceOrigin.ASSISTANT)
        assertTrue(recorder.detach(photo.id, current))
        recorder.record(photo, "2", CraftTracePhase.SELECTED)
        withTimeout(5_000) { current.retire().await(); stale.retire().await() }
        assertEquals(1, lines.size)
        val event = Json.parseToJsonElement(lines.single()).jsonObject
        assertEquals("project-a", event.getValue("projectId").jsonPrimitive.content)
        assertEquals("ASSISTANT", event.getValue("origin").jsonPrimitive.content)
        assertEquals(0L, event.getValue("sequence").jsonPrimitive.long)
        assertEquals(3, errors.size)
    }

    @Test
    fun saturatedWriterReportsTheLostRecordAndDoesNotReuseItsSequence() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val acceptedWritten = CountDownLatch(2)
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val writer = CraftProjectTraceWriter.withSinkForTest(1, {
            object : CraftTraceSink {
                override fun append(line: String) {
                    if (lines.isEmpty()) {
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    lines.add(line)
                    acceptedWritten.countDown()
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }, { errors.add(it) })
        val recorder = CraftTraceRecorder(onFailure = { errors.add(it) })
        val project = CraftProject("project", "Video", false, 0)
        recorder.start()
        recorder.attach(project.id, writer)
        recorder.record(project, "1", CraftTracePhase.OPENED)
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        recorder.record(project, "1", CraftTracePhase.SELECTED)
        recorder.record(project, "1", CraftTracePhase.SELECTED)
        assertTrue(errors.isNotEmpty())
        release.countDown()
        assertTrue(acceptedWritten.await(5, TimeUnit.SECONDS))
        recorder.record(project, "1", CraftTracePhase.SELECTED)
        withTimeout(5_000) { writer.retire().await() }
        val numbers = lines.map { Json.parseToJsonElement(it).jsonObject.getValue("sequence").jsonPrimitive.long }
        assertEquals(listOf(0L, 1L, 3L), numbers)
    }
}
