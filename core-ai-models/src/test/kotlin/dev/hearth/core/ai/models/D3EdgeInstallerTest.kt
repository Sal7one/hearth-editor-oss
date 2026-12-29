package dev.hearth.core.ai.models

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.Test

class D3EdgeInstallerTest {
    private fun part(name: String, value: String): D3InstallPart {
        val bytes = value.toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        return D3InstallPart(name, bytes.size.toLong(), hash, ByteArrayInputStream(bytes))
    }

    @Test fun publishesOnlyAfterBothVerifiedAndPreservesOtherData() {
        val root = Files.createTempDirectory("d3-installer-test").toFile()
        val existing = root.resolve("existing").apply { writeText("keep") }
        val output = installD3Bundle(root, part("model.gguf", "model"), part("projector.gguf", "projector"), { false }, { _, _ -> })
        assertTrue(D3EdgeInstaller.isPublished(output))
        assertEquals("model", output.resolve("model.gguf").readText())
        assertEquals("projector", output.resolve("projector.gguf").readText())
        assertEquals("keep", existing.readText())
    }

    @Test fun mismatchAndCancellationNeverPublish() {
        val root = Files.createTempDirectory("d3-installer-fail").toFile()
        val bad = part("model.gguf", "model").copy(sha256 = "0".repeat(64))
        assertFails { installD3Bundle(root, bad, part("projector.gguf", "projector"), { false }, { _, _ -> }) }
        var calls = 0
        assertFailsWith<CancellationException> {
            installD3Bundle(root, part("model.gguf", "model"), part("projector.gguf", "projector"), { ++calls > 2 }, { _, _ -> })
        }
        assertTrue(root.listFiles().orEmpty().none { D3EdgeInstaller.isPublished(it) })
    }

    @Test fun aSourceThatNeverMakesProgressCannotPublish() {
        val root = Files.createTempDirectory("d3-installer-stalled").toFile()
        val stalledPart = part("model.gguf", "model").copy(source = object : java.io.InputStream() {
            override fun read(): Int = 0
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int = 0
        })
        assertFails { installD3Bundle(root, stalledPart, part("projector.gguf", "projector"), { false }, { _, _ -> }) }
        assertTrue(root.listFiles().orEmpty().none { D3EdgeInstaller.isPublished(it) })
    }

    @Test fun concurrentInstallsPublishIndependentDirectories() {
        val root = Files.createTempDirectory("d3-installer-concurrent").toFile()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val jobs = (0..1).map { index -> pool.submit<java.io.File> {
                check(start.await(5, TimeUnit.SECONDS))
                installD3Bundle(root, part("model.gguf", "model-$index"), part("projector.gguf", "projector-$index"),
                    { false }, { _, _ -> })
            } }
            start.countDown()
            val dirs = jobs.map { it.get(5, TimeUnit.SECONDS) }
            assertNotEquals(dirs[0], dirs[1])
            dirs.forEachIndexed { index, directory ->
                assertTrue(D3EdgeInstaller.isPublished(directory))
                assertEquals("model-$index", directory.resolve("model.gguf").readText())
                assertEquals("projector-$index", directory.resolve("projector.gguf").readText())
            }
        } finally {
            start.countDown()
            pool.shutdownNow()
            root.deleteRecursively()
        }
    }
}
