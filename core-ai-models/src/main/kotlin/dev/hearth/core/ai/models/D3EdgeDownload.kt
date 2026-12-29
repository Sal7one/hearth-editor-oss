package dev.hearth.core.ai.models

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

/** Cancellation is immediate; disconnect runs off the caller thread and reads have timeouts. */
class D3DownloadCancellation {
    private val lock = Any()
    @Volatile private var cancelled = false
    private var active: HttpURLConnection? = null

    fun cancel() {
        val connection = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            active
        }
        // Some providers block in disconnect(). Never run that call on the UI thread. A token
        // starts at most one daemon closer; a failed start still leaves the token cancelled and
        // the request's read/connect timeouts remain in effect.
        if (connection != null) runCatching {
            Thread({ runCatching { connection.disconnect() } }, "hearth-d3-disconnect").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun isCancelled(): Boolean = cancelled
    internal fun check() { if (cancelled) throw CancellationException("D3 model download cancelled") }
    internal fun attach(connection: HttpURLConnection) = synchronized(lock) {
        check()
        check(active == null) { "Only one D3 artifact may download at a time" }
        active = connection
    }
    internal fun detach(connection: HttpURLConnection) = synchronized(lock) {
        if (active === connection) active = null
    }
}

/** Explicit opt-in resumable DATA download. This does not register or execute the D3 runtime. */
object D3EdgeDownload {
    private const val BASE = "https://huggingface.co/${D3EdgeModel.repository}/resolve/${D3EdgeModel.revision}/"
    private const val RESUME_DIR = ".resume-d3-edge"

    /** Returns how many resumable partial bytes are currently saved on disk (0 if none). */
    fun partialBytes(privateRoot: File): Long {
        val dir = File(privateRoot, RESUME_DIR)
        if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return 0L
        val m = File(dir, "${D3EdgeModel.modelName}.part")
        val p = File(dir, "${D3EdgeModel.projectorName}.part")
        val mb = if (m.isFile) m.length().coerceIn(0L, D3EdgeModel.modelBytes) else 0L
        val pb = if (p.isFile) p.length().coerceIn(0L, D3EdgeModel.projectorBytes) else 0L
        return mb + pb
    }

    fun discardPartial(privateRoot: File) {
        val dir = File(privateRoot, RESUME_DIR)
        if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return
        dir.listFiles()?.forEach { runCatching { Files.deleteIfExists(it.toPath()) } }
        runCatching { Files.deleteIfExists(dir.toPath()) }
    }

    fun install(
        privateRoot: File,
        cancellation: D3DownloadCancellation = D3DownloadCancellation(),
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
        onStatus: (ResumableDownloadProgress) -> Unit = {},
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): File {
        val rootPath = privateRoot.toPath()
        require(!Files.isSymbolicLink(rootPath) && Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            "Invalid private model directory"
        }
        cancellation.check()

        val stageDir = File(privateRoot, RESUME_DIR)
        check((!Files.isSymbolicLink(stageDir.toPath()) && stageDir.isDirectory) || stageDir.mkdirs()) {
            "Cannot create D3 download staging directory"
        }
        val modelPart = File(stageDir, "${D3EdgeModel.modelName}.part")
        val projPart = File(stageDir, "${D3EdgeModel.projectorName}.part")
        val total = D3EdgeModel.modelBytes + D3EdgeModel.projectorBytes
        val existingProj = if (projPart.isFile) projPart.length().coerceIn(0L, D3EdgeModel.projectorBytes) else 0L

        ResumableModelDownloader.downloadToPart(
            url = URL(BASE + D3EdgeModel.modelName),
            partFile = modelPart,
            expectedBytes = D3EdgeModel.modelBytes,
            expectedSha256 = D3EdgeModel.modelSha256,
            label = "D3 Edge model",
            requireGgufMagic = true,
            cancellation = cancellation,
            waitForNetwork = waitForNetwork,
        ) { p ->
            val done = (p.doneBytes + existingProj).coerceAtMost(total)
            progress(done, total)
            onStatus(ResumableDownloadProgress(done, total, p.speedBytesPerSec, p.statusNote))
        }
        cancellation.check()

        ResumableModelDownloader.downloadToPart(
            url = URL(BASE + D3EdgeModel.projectorName),
            partFile = projPart,
            expectedBytes = D3EdgeModel.projectorBytes,
            expectedSha256 = D3EdgeModel.projectorSha256,
            label = "D3 Edge vision projector",
            requireGgufMagic = true,
            cancellation = cancellation,
            waitForNetwork = waitForNetwork,
        ) { p ->
            val done = (D3EdgeModel.modelBytes + p.doneBytes).coerceAtMost(total)
            progress(done, total)
            onStatus(ResumableDownloadProgress(done, total, p.speedBytesPerSec, p.statusNote))
        }
        cancellation.check()

        onStatus(ResumableDownloadProgress(total, total, 0L, "Publishing verified D3 Edge…"))
        val directory = Files.createTempDirectory(rootPath, "d3-edge-")
        val modelTarget = directory.resolve(D3EdgeModel.modelName)
        val projTarget = directory.resolve(D3EdgeModel.projectorName)
        val pendingMarker = directory.resolve(".READY.pending")
        val readyTarget = directory.resolve(D3EdgeInstaller.READY_FILE)
        var completed = false
        try {
            Files.move(modelPart.toPath(), modelTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Files.move(projPart.toPath(), projTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            FileChannel.open(
                pendingMarker,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS,
            ).use { marker ->
                val data = ByteBuffer.wrap("hearth-d3-edge-v1\n".toByteArray(Charsets.UTF_8))
                while (data.hasRemaining()) check(marker.write(data) > 0)
                marker.force(true)
            }
            Files.move(pendingMarker, readyTarget, StandardCopyOption.ATOMIC_MOVE)
            completed = true
            discardPartial(privateRoot)
            return directory.toFile()
        } finally {
            if (!completed) {
                if (Files.isRegularFile(modelTarget, LinkOption.NOFOLLOW_LINKS) && !modelPart.exists()) {
                    runCatching { Files.move(modelTarget, modelPart.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                }
                if (Files.isRegularFile(projTarget, LinkOption.NOFOLLOW_LINKS) && !projPart.exists()) {
                    runCatching { Files.move(projTarget, projPart.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                }
                runCatching { Files.deleteIfExists(readyTarget) }
                runCatching { Files.deleteIfExists(pendingMarker) }
                runCatching { Files.deleteIfExists(directory) }
            }
        }
    }
}

/** Kept injectable so host fixtures can exercise redirects, cleanup and stream order without network. */
internal fun <T> downloadD3Parts(
    modelUrl: URL,
    modelBytes: Long,
    projectorUrl: URL,
    projectorBytes: Long,
    cancellation: D3DownloadCancellation,
    connect: (URL) -> HttpURLConnection,
    install: (InputStream, InputStream) -> T,
): T {
    cancellation.check()
    return D3ArtifactStream(modelUrl, modelBytes, cancellation, connect).use { model ->
        D3ArtifactStream(projectorUrl, projectorBytes, cancellation, connect).use { projector ->
            install(model, projector)
        }
    }
}

private class D3ArtifactStream(
    private val original: URL,
    private val expectedBytes: Long,
    private val cancellation: D3DownloadCancellation,
    private val connect: (URL) -> HttpURLConnection,
) : InputStream() {
    private var connection: HttpURLConnection? = null
    private var source: InputStream? = null
    private var ended = false
    private var closed = false

    init { require(expectedBytes > 0) }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        check(!closed) { "D3 artifact stream is closed" }
        cancellation.check()
        if (length == 0) return 0
        if (ended) return -1
        try {
            val input = source ?: open()
            val count = input.read(buffer, offset, length)
            cancellation.check()
            if (count < 0) { ended = true; release() }
            return count
        } catch (failure: Exception) {
            // Some providers throw an unchecked exception instead of IOException when a
            // concurrent disconnect interrupts their stream. Preserve cancellation semantics.
            cancellation.check()
            throw failure
        }
    }

    private fun open(): InputStream {
        var url = original
        repeat(6) {
            cancellation.check()
            require(url.protocol == "https" && url.userInfo == null && url.host.isNotBlank() && url.port in setOf(-1, 443)) {
                "D3 model downloads require HTTPS"
            }
            val next = connect(url)
            try {
                cancellation.attach(next)
                connection = next
                next.connectTimeout = 15_000
                next.readTimeout = 15_000
                next.instanceFollowRedirects = false
                next.setRequestProperty("User-Agent", "HearthEditorLocalModels/1.0")
                next.setRequestProperty("Accept-Encoding", "identity")
                when (val status = next.responseCode) {
                    in setOf(301, 302, 303, 307, 308) -> {
                        val location = next.getHeaderField("Location") ?: throw IOException("D3 redirect lacks a location")
                        url = URL(url, location)
                        release()
                    }
                    200 -> {
                        val length = next.contentLengthLong
                        require(length == -1L || length == expectedBytes) { "D3 provider returned an unexpected file length" }
                        return next.inputStream.also { source = it }
                    }
                    else -> throw IOException("D3 provider returned HTTP $status")
                }
            } catch (failure: Throwable) {
                // attach may fail before [connection] is assigned.
                if (connection === next) release() else next.disconnect()
                cancellation.check()
                throw failure
            }
        }
        throw IOException("D3 provider returned too many redirects")
    }

    private fun release() {
        val input = source
        val current = connection
        source = null
        connection = null
        try { input?.close() } finally {
            if (current != null) {
                cancellation.detach(current)
                current.disconnect()
            }
        }
    }

    override fun close() {
        if (!closed) { closed = true; release() }
    }
}
