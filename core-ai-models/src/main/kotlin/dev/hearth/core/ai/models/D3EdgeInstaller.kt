package dev.hearth.core.ai.models

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Installs verified model DATA into a fresh app-private directory. No code is downloaded or loaded.
 * The caller owns both streams and must close a blocking source to interrupt its read. Only a
 * directory containing the completion marker and passing
 * [D3EdgeArtifacts.verify] may be offered to the runtime; an interrupted unmarked directory is
 * not an installation. This installer does not delete or replace existing bundles.
 */
object D3EdgeInstaller {
    const val READY_FILE = "READY"

    fun install(
        privateRoot: File,
        model: InputStream,
        projector: InputStream,
        cancelled: () -> Boolean = { false },
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): File = installD3Bundle(
        privateRoot,
        D3InstallPart(D3EdgeModel.modelName, D3EdgeModel.modelBytes, D3EdgeModel.modelSha256, model),
        D3InstallPart(D3EdgeModel.projectorName, D3EdgeModel.projectorBytes, D3EdgeModel.projectorSha256, projector),
        cancelled,
        progress,
    )

    /** Presence alone is not integrity: reverify both pinned files before use. */
    fun isPublished(directory: File): Boolean =
        !Files.isSymbolicLink(directory.toPath()) && Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(File(directory, READY_FILE).toPath()) &&
            Files.isRegularFile(File(directory, READY_FILE).toPath(), LinkOption.NOFOLLOW_LINKS)
}

internal data class D3InstallPart(val name: String, val bytes: Long, val sha256: String, val source: InputStream)

/** Internal generic entry point permits small integrity/cancellation fixtures in host tests. */
internal fun installD3Bundle(
    root: File,
    first: D3InstallPart,
    second: D3InstallPart,
    cancelled: () -> Boolean,
    progress: (Long, Long) -> Unit,
): File {
    val parts = listOf(first, second)
    require(parts.map { it.name }.distinct().size == 2)
    require(parts.all { it.name.matches(Regex("[A-Za-z0-9._-]{1,128}")) &&
        it.name !in setOf(".", "..", D3EdgeInstaller.READY_FILE, ".READY.pending") &&
        it.bytes in 1..2_000_000_000L && it.sha256.matches(Regex("[0-9a-f]{64}")) })
    val total = parts.sumOf { it.bytes }
    val rootPath = root.toPath()
    require(!Files.isSymbolicLink(rootPath) && Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) { "Invalid private model directory" }
    if (cancelled()) throw CancellationException("D3 installation cancelled")
    val directory = Files.createTempDirectory(rootPath, "d3-edge-")
    var completed = false
    try {
        var offset = 0L
        for (part in parts) {
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            var emptyReads = 0
            FileChannel.open(directory.resolve(part.name), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    if (cancelled()) throw CancellationException("D3 installation cancelled")
                    val read = part.source.read(buffer)
                    if (read < 0) break
                    if (read == 0) {
                        check(++emptyReads <= 32) { "D3 artifact source stopped making progress" }
                        continue
                    }
                    emptyReads = 0
                    count += read
                    require(count <= part.bytes) { "D3 artifact exceeds its pinned length" }
                    digest.update(buffer, 0, read)
                    val bytes = ByteBuffer.wrap(buffer, 0, read)
                    while (bytes.hasRemaining()) check(output.write(bytes) > 0) { "D3 artifact write stopped" }
                    progress(offset + count, total)
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                require(count == part.bytes && actual == part.sha256) { "D3 artifact failed integrity verification" }
                output.force(true)
            }
            offset += count
        }
        if (cancelled()) throw CancellationException("D3 installation cancelled")
        // Publish last. The future installer UI must require this marker and reverify both files.
        val pendingMarker = directory.resolve(".READY.pending")
        FileChannel.open(pendingMarker, StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { marker ->
            val data = ByteBuffer.wrap("hearth-d3-edge-v1\n".toByteArray(Charsets.UTF_8))
            while (data.hasRemaining()) check(marker.write(data) > 0)
            marker.force(true)
        }
        if (cancelled()) throw CancellationException("D3 installation cancelled")
        // The directory is newly created under a trusted private root and owned by this install.
        // Do not expose READY until its full contents have been forced to disk.
        Files.move(pendingMarker, directory.resolve(D3EdgeInstaller.READY_FILE), StandardCopyOption.ATOMIC_MOVE)
        completed = true
        return directory.toFile()
    } finally {
        if (!completed) {
            // Delete only paths this installer created; never recurse into other user data.
            parts.forEach { runCatching { Files.deleteIfExists(directory.resolve(it.name)) } }
            runCatching { Files.deleteIfExists(directory.resolve(D3EdgeInstaller.READY_FILE)) }
            runCatching { Files.deleteIfExists(directory.resolve(".READY.pending")) }
            runCatching { Files.deleteIfExists(directory) }
        }
    }
}
