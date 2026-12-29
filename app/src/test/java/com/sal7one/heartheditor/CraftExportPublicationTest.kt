package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftExportPublicationTest {
    @get:Rule val temp = TemporaryFolder()
    private val project = UUID.randomUUID().toString()
    private val fileName = "${UUID.randomUUID()}.mp4"
    private val file by lazy {
        File(temp.newFolder(project, "exports"), fileName).apply {
            writeBytes(ByteArray(550_000) { (it % 251).toByte() })
        }
    }
    private val ready = CraftPublicationRecord(project, fileName, "video/mp4", "film.mp4", CraftPublicationPhase.READY)
    private fun journal() = CraftPublicationJournal(file.parentFile!!) { manifest, data -> manifest.writeBytes(data) }

    @Test
    fun reportsBoundedProgressAndCommitsOnlyAfterProviderClose() = runBlocking {
        val journal = journal()
        journal.prepare(ready)
        val bytes = file.readBytes()
        var closed = false
        val destination = object : ByteArrayOutputStream() {
            override fun close() {
                assertTrue(file.exists())
                assertTrue(journal.inspect() is CraftPublicationRecovery.Copying)
                closed = true
                super.close()
            }
        }
        val progress = mutableListOf<Float>()
        journal.publishExport(ready, file, { CraftExportDestination(destination) { destination.size().toLong() } }) {
            progress += it
        }
        assertTrue(closed)
        assertArrayEquals(bytes, destination.toByteArray())
        assertTrue(progress.isNotEmpty())
        assertTrue(progress.all { it > 0f && it < 1f })
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
        assertFalse(file.exists())
        assertEquals(CraftPublicationRecovery.None, journal.inspect())
    }

    @Test
    fun cancelDuringCopyClosesProviderAndAllowsRetryWithoutRendering() = runBlocking {
        journal().prepare(ready)
        val bytes = file.readBytes()
        var closed = false
        val partial = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        val job = launch {
            journal().publishExport(ready, file, { CraftExportDestination(partial) }) {
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(closed)
        assertTrue(partial.size() in 1 until bytes.size)
        assertArrayEquals(bytes, file.readBytes())
        val record = (journal().inspect() as CraftPublicationRecovery.Copying).record
        val retry = journal().retryUncertain(record)
        val remote = ByteArrayOutputStream()
        journal().publishExport(retry, file, { CraftExportDestination(remote) })
        assertArrayEquals(bytes, remote.toByteArray())
        assertEquals(CraftPublicationRecovery.None, journal().inspect())
    }

    @Test
    fun failedOpenWriteFlushCloseOrShortDestinationPreservesJournalAndSource() {
        journal().prepare(ready)
        val bytes = file.readBytes()
        for (phase in listOf("open", "write", "flush", "close", "size")) {
            val output = object : ByteArrayOutputStream() {
                override fun write(buffer: ByteArray, offset: Int, count: Int) {
                    if (phase == "write") throw IOException("write")
                    super.write(buffer, offset, count)
                }
                override fun flush() { if (phase == "flush") throw IOException("flush") }
                override fun close() { if (phase == "close") throw IOException("close") }
            }
            val failure = assertThrows(Exception::class.java) {
                runBlocking {
                    journal().publishExport(ready, file, {
                        if (phase == "open") throw IOException("open")
                        CraftExportDestination(output) { if (phase == "size") 2L else -1L }
                    })
                }
            }
            if (phase == "size") assertTrue(failure.message.orEmpty().contains("expected"))
            else assertEquals(phase, failure.message)
            assertArrayEquals(bytes, file.readBytes())
            val previous = journal().inspect() as CraftPublicationRecovery.Copying
            journal().retryUncertain(previous.record)
        }
    }

    @Test
    fun lateCancellationDuringProviderCloseCannotLoseTheStagedFile() {
        journal().prepare(ready)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                val sink = object : ByteArrayOutputStream() {
                    override fun close() { cancel() }
                }
                journal().publishExport(ready, file, { CraftExportDestination(sink) })
            }
        }
        assertTrue(file.exists())
        assertTrue(journal().inspect() is CraftPublicationRecovery.Copying)
    }

    @Test
    fun stalePublicationOrMismatchedFileNeverOpensDestination() {
        journal().prepare(ready)
        for ((record, source) in listOf(ready.copy(displayName = "new.mp4") to file, ready to temp.newFile())) {
            assertThrows(IllegalStateException::class.java) {
                runBlocking { journal().publishExport(record, source, { throw AssertionError("unexpected open") }) }
            }
            assertEquals(CraftPublicationRecovery.Ready(ready, file), journal().inspect())
        }
    }
}
