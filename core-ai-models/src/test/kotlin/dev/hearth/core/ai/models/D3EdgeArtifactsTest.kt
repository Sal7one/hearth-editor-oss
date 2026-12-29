package dev.hearth.core.ai.models

import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.test.*
import org.junit.Test

class D3EdgeArtifactsTest {
    @Test fun verifierRejectsAlteredOrTruncatedDataAndCancellation() {
        val directory = Files.createTempDirectory("d3-fixture").toFile()
        try {
            val file = directory.resolve("data")
            val bytes = "fixture model bytes".toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            file.writeBytes(bytes)
            verifyD3File(file, bytes.size.toLong(), hash)
            assertFailsWith<CancellationException> { verifyD3File(file, bytes.size.toLong(), hash) { true } }
            file.writeBytes("fixture model byteS".toByteArray())
            assertFailsWith<IllegalArgumentException> { verifyD3File(file, bytes.size.toLong(), hash) }
            file.writeBytes(byteArrayOf(1))
            assertFailsWith<IllegalArgumentException> { verifyD3File(file, bytes.size.toLong(), hash) }
        } finally { directory.deleteRecursively() }
    }
}
