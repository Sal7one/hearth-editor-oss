package dev.hearth.core.ai.models

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PinnedModelInstallerTest {
    @Test
    fun truncatedInputNeverReplacesExistingFileAndCleansStaging() {
        val directory = Files.createTempDirectory("hearth-model-install").toFile()
        try {
            val installed = directory.resolve(EmbeddingGemma2Model.fileName)
            val original = byteArrayOf(9, 8, 7)
            installed.writeBytes(original)
            assertFailsWith<IllegalArgumentException> {
                EmbeddingGemma2Model.install(ByteArrayInputStream(byteArrayOf(1, 2)), directory)
            }
            assertContentEquals(original, installed.readBytes())
            assertEquals(
                listOf(EmbeddingGemma2Model.fileName),
                directory.listFiles()!!.map { it.name },
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun cancellationAndFailedProgressLeaveNoPublishedModel() {
        val directory = Files.createTempDirectory("hearth-model-cancel").toFile()
        try {
            assertFailsWith<CancellationException> {
                EmbeddingGemma2Model.install(
                    ByteArrayInputStream(byteArrayOf(1)),
                    directory,
                    cancelled = { true },
                )
            }
            assertTrue(directory.listFiles()!!.isEmpty())
            assertFailsWith<IllegalStateException> {
                EmbeddingGemma2Model.install(
                    ByteArrayInputStream(byteArrayOf(1)),
                    directory,
                    progress = { _, _ -> throw IllegalStateException("caller stopped") },
                )
            }
            assertTrue(directory.listFiles()!!.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun missingOrLinkedModelIsNotAReadyRuntime() {
        val directory = Files.createTempDirectory("hearth-model-verify").toFile()
        try {
            assertFailsWith<IllegalArgumentException> {
                EmbeddingGemma2Model.verify(directory.resolve("missing"))
            }
            val source = directory.resolve("data").apply { writeBytes(byteArrayOf(1)) }
            val link = directory.resolve("linked")
            Files.createSymbolicLink(link.toPath(), source.toPath())
            assertFailsWith<IllegalArgumentException> { EmbeddingGemma2Model.verify(link) }
        } finally {
            directory.deleteRecursively()
        }
    }
}
