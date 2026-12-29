package dev.hearth.core.ai.models

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Verifies a published model bundle only; it does not load native code or start inference. */
object D3EdgeArtifacts {
    fun verify(directory: File, cancelled: () -> Boolean = { false }) {
        if (cancelled()) throw CancellationException("D3 verification cancelled")
        // Discovery must hash the same opened files it inspected, rather than checking a pathname
        // and later reopening it. The lease also requires the published READY marker.
        D3OpenedArtifacts.open(directory).use { artifacts ->
            artifacts.verify(cancelled)
        }
    }
}

/** Legacy path verifier retained for small JVM fixtures; production discovery uses descriptor leases. */
internal fun verifyD3File(file: File, expectedSize: Long, expectedSha256: String, cancelled: () -> Boolean = { false }) {
    require(expectedSize >= 0 && expectedSha256.matches(Regex("[0-9a-f]{64}")))
    require(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() == expectedSize) { "Invalid D3 artifact" }
    val hash = MessageDigest.getInstance("SHA-256")
    var read = 0L
    file.inputStream().use { source ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            if (cancelled()) throw CancellationException("D3 verification cancelled")
            val count = source.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            read += count
            require(read <= expectedSize) { "D3 artifact changed while verifying" }
            hash.update(buffer, 0, count)
        }
    }
    require(read == expectedSize && hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expectedSha256) {
        "D3 artifact does not match the pinned SHA-256"
    }
}
