package dev.hearth.core.ai.models

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

/** Live telemetry snapshot emitted during resumable model downloads & verification. */
data class ResumableDownloadProgress(
    val doneBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long = 0L,
    val statusNote: String? = null,
)

/**
 * Production-grade resumable HTTPS artifact downloader shared by Unlimited-SVG, D3 Edge, and
 * EmbeddingGemma 2:
 * - Persists partial bytes to a deterministic `.part` file on disk (NEVER discards valid partial
 *   bytes on pause, cancel, network switch, or Android OS kill).
 * - Resumes via HTTP `Range: bytes=<offset>-`, re-resolving the original pinned URL on every
 *   reconnect so expiring HuggingFace Xet/CDN signed redirect URLs refresh cleanly.
 * - Strictly validates `206 Partial Content` (`Content-Range: bytes <start>-<end>/<total>`),
 *   safely resets on `200 OK` if a proxy ignores `Range`, and handles `416` cleanly.
 * - Survives Wi-Fi ↔ 5G switches, transient `408`/`429`/`5xx`, TLS/EOF/socket drops with
 *   exponential backoff (`1s -> 15s`), progress-based retry counter resets, and optional Android
 *   `ConnectivityManager` network-wait integration.
 * - Verifies free storage upfront, validates optional GGUF magic header at offset 0, and verifies
 *   exact byte length + streaming SHA-256 on disk before returning.
 */
object ResumableModelDownloader {
    private const val MAX_REDIRECTS = 8
    private const val MAX_CONSECUTIVE_RETRIES = 12
    private const val PROGRESS_RESET_THRESHOLD_BYTES = 256L * 1024L
    private const val CONNECT_TIMEOUT_MS = 25_000
    private const val READ_TIMEOUT_MS = 45_000
    private const val BUFFER_BYTES = 256 * 1024
    private const val FREE_SPACE_HEADROOM_BYTES = 128L * 1024L * 1024L

    private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
    private val CONTENT_RANGE_UNSAT_REGEX = Regex("""^bytes\s+\*/(\d+)$""", RegexOption.IGNORE_CASE)

    fun downloadToPart(
        url: URL,
        partFile: File,
        expectedBytes: Long,
        expectedSha256: String,
        label: String,
        requireGgufMagic: Boolean = false,
        cancellation: D3DownloadCancellation = D3DownloadCancellation(),
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
        connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection },
        backoffScaleMs: Long = 1_000L,
        onProgress: (ResumableDownloadProgress) -> Unit = {},
    ): File {
        require(expectedBytes > 0) { "Invalid expected size for $label" }
        require(expectedSha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid pinned SHA-256 for $label" }
        cancellation.check()

        val parent = requireNotNull(partFile.parentFile) { "Missing staging parent directory for $label" }
        check((!Files.isSymbolicLink(parent.toPath()) && parent.isDirectory) || parent.mkdirs()) {
            "Cannot create staging directory for $label"
        }
        require(!Files.isSymbolicLink(partFile.toPath())) { "Refusing symlink staging file for $label" }

        var corruptedResumedAttempted = false
        while (true) {
            cancellation.check()
            var offset = sanitizeExistingPart(partFile, expectedBytes, requireGgufMagic)

            // Upfront storage check before spending network bandwidth.
            val remaining = (expectedBytes - offset).coerceAtLeast(0L)
            val usable = parent.usableSpace
            if (usable > 0L && remaining > 0L && usable < remaining + FREE_SPACE_HEADROOM_BYTES) {
                val needGb = String.format("%.2f", (remaining + FREE_SPACE_HEADROOM_BYTES) / 1_000_000_000.0)
                val availGb = String.format("%.2f", usable / 1_000_000_000.0)
                throw IOException("Not enough storage for $label (need ~$needGb GB free, only $availGb GB available).")
            }

            if (offset < expectedBytes) {
                offset =
                    fetchUntilComplete(
                        originalUrl = url,
                        partFile = partFile,
                        initialOffset = offset,
                        expectedBytes = expectedBytes,
                        label = label,
                        requireGgufMagic = requireGgufMagic,
                        cancellation = cancellation,
                        waitForNetwork = waitForNetwork,
                        connect = connect,
                        backoffScaleMs = backoffScaleMs,
                        onProgress = onProgress,
                    )
            }

            cancellation.check()
            onProgress(ResumableDownloadProgress(expectedBytes, expectedBytes, 0L, "Verifying SHA-256…"))

            val verified =
                verifyDiskArtifact(
                    file = partFile,
                    expectedBytes = expectedBytes,
                    expectedSha256 = expectedSha256,
                    requireGgufMagic = requireGgufMagic,
                    cancellation = cancellation,
                )
            if (verified) {
                return partFile
            }

            // If a resumed file ever fails integrity check (e.g., broken proxy or partial disk write),
            // discard the bad .part and automatically retry cleanly once before failing.
            runCatching { Files.deleteIfExists(partFile.toPath()) }
            if (corruptedResumedAttempted) {
                throw IOException("$label failed SHA-256 verification after clean re-download.")
            }
            corruptedResumedAttempted = true
            onProgress(ResumableDownloadProgress(0L, expectedBytes, 0L, "Integrity mismatch; restarting cleanly…"))
        }
    }

    private fun sanitizeExistingPart(file: File, expectedBytes: Long, requireGgufMagic: Boolean): Long {
        if (!file.exists()) return 0L
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) {
            runCatching { Files.deleteIfExists(file.toPath()) }
            return 0L
        }
        val len = file.length()
        if (len <= 0L) return 0L
        if (len > expectedBytes) {
            runCatching { Files.deleteIfExists(file.toPath()) }
            return 0L
        }
        if (requireGgufMagic && len >= 4L) {
            val magic = ByteArray(4)
            val ok =
                runCatching {
                    file.inputStream().use { it.read(magic) == 4 } && isGgufMagic(magic)
                }.getOrDefault(false)
            if (!ok) {
                runCatching { Files.deleteIfExists(file.toPath()) }
                return 0L
            }
        }
        return len
    }

    private fun fetchUntilComplete(
        originalUrl: URL,
        partFile: File,
        initialOffset: Long,
        expectedBytes: Long,
        label: String,
        requireGgufMagic: Boolean,
        cancellation: D3DownloadCancellation,
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)?,
        connect: (URL) -> HttpURLConnection,
        backoffScaleMs: Long,
        onProgress: (ResumableDownloadProgress) -> Unit,
    ): Long {
        var offset = initialOffset
        var consecutiveFailures = 0
        var lastError: Throwable? = null
        var smoothedSpeed = 0.0

        while (offset < expectedBytes) {
            cancellation.check()
            val bytesAtAttemptStart = offset
            var retryAfterSec: Long? = null

            try {
                val opened = openResumableConnection(originalUrl, offset, expectedBytes, label, cancellation, connect)
                try {
                    if (opened.alreadyComplete) {
                        return expectedBytes
                    }
                    if (opened.resetToZero) {
                        offset = 0L
                    }
                    offset =
                        streamToDisk(
                            conn = opened.connection,
                            partFile = partFile,
                            startOffset = offset,
                            expectedBytes = expectedBytes,
                            label = label,
                            requireGgufMagic = requireGgufMagic,
                            cancellation = cancellation,
                            initialSpeed = smoothedSpeed,
                            onProgress = { done, spd ->
                                smoothedSpeed = spd
                                onProgress(ResumableDownloadProgress(done, expectedBytes, spd.toLong(), null))
                            },
                        )
                    if (offset >= expectedBytes) {
                        return offset
                    }
                    // Server closed stream cleanly before EOF -> treat as retryable drop.
                    throw IOException("Connection closed early at ${offset / (1024 * 1024)} MB")
                } finally {
                    cancellation.detach(opened.connection)
                    runCatching { opened.connection.disconnect() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RetryableHttpException) {
                cancellation.check()
                offset = sanitizeExistingPart(partFile, expectedBytes, requireGgufMagic)
                lastError = e
                retryAfterSec = e.retryAfterSeconds
            } catch (e: NonRetryableDownloadException) {
                cancellation.check()
                throw e
            } catch (e: Exception) {
                cancellation.check()
                offset = sanitizeExistingPart(partFile, expectedBytes, requireGgufMagic)
                lastError = e
            }

            // If meaningful forward progress was made before the drop, reset failure budget!
            val gained = offset - bytesAtAttemptStart
            if (gained >= PROGRESS_RESET_THRESHOLD_BYTES) {
                consecutiveFailures = 0
            } else {
                consecutiveFailures += 1
            }

            if (consecutiveFailures > MAX_CONSECUTIVE_RETRIES) {
                val savedMb = offset / 1_000_000L
                val reason = lastError?.message?.take(140) ?: "network interrupted"
                throw IOException(
                    "$label paused at $savedMb MB after $MAX_CONSECUTIVE_RETRIES retries ($reason). Tap Resume to continue."
                )
            }

            // Wait patiently if Android reports no active internet (Wi-Fi <-> 5G handover / signal loss).
            if (waitForNetwork != null) {
                val connected =
                    waitForNetwork { status ->
                        onProgress(ResumableDownloadProgress(offset, expectedBytes, 0L, status))
                    }
                cancellation.check()
                if (!connected) {
                    val savedMb = offset / 1_000_000L
                    throw IOException(
                        "No internet connection ($savedMb MB saved). Reconnect and tap Resume to continue."
                    )
                }
            }

            val backoffMs =
                if (retryAfterSec != null && retryAfterSec > 0L) {
                    (retryAfterSec.coerceAtMost(30L)) * 1_000L
                } else {
                    val mult = when (consecutiveFailures) {
                        0, 1 -> 1L
                        2 -> 2L
                        3 -> 4L
                        4 -> 6L
                        5 -> 10L
                        else -> 15L
                    }
                    mult * backoffScaleMs
                }
            onProgress(
                ResumableDownloadProgress(
                    doneBytes = offset,
                    totalBytes = expectedBytes,
                    speedBytesPerSec = 0L,
                    statusNote = "Reconnecting ($consecutiveFailures/$MAX_CONSECUTIVE_RETRIES)…",
                )
            )
            sleepInterruptibly(backoffMs, cancellation)
        }
        return offset
    }

    private data class OpenedStream(
        val connection: HttpURLConnection,
        val resetToZero: Boolean = false,
        val alreadyComplete: Boolean = false,
    )

    private fun openResumableConnection(
        originalUrl: URL,
        offset: Long,
        expectedBytes: Long,
        label: String,
        cancellation: D3DownloadCancellation,
        connect: (URL) -> HttpURLConnection,
    ): OpenedStream {
        var currentUrl = originalUrl
        repeat(MAX_REDIRECTS) {
            cancellation.check()
            if (currentUrl.protocol != "https" ||
                currentUrl.userInfo != null ||
                currentUrl.host.isBlank() ||
                currentUrl.port !in setOf(-1, 443)
            ) {
                throw NonRetryableDownloadException("$label download requires HTTPS")
            }

            val conn = connect(currentUrl)
            var handedOff = false
            try {
                cancellation.attach(conn)
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "HearthEditorLocalModels/1.0")
                conn.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0L) {
                    conn.setRequestProperty("Range", "bytes=$offset-")
                }

                when (val status = conn.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val location =
                            conn.getHeaderField("Location")
                                ?: throw RetryableHttpException("Redirect missing Location header")
                        currentUrl = URL(currentUrl, location)
                    }
                    206 -> {
                        if (offset <= 0L) {
                            // Server sent 206 even though we asked from 0; verify start == 0.
                            val cr = conn.getHeaderField("Content-Range")
                            val parsed = parseContentRange(cr)
                                ?: throw RetryableHttpException("Invalid Content-Range header: $cr")
                            if (parsed.first != 0L || (parsed.third != null && parsed.third != expectedBytes)) {
                                throw NonRetryableDownloadException("$label host returned unexpected Content-Range ($cr)")
                            }
                            handedOff = true
                            return OpenedStream(conn, resetToZero = true)
                        }
                        val cr = conn.getHeaderField("Content-Range")
                        val parsed = parseContentRange(cr)
                            ?: throw RetryableHttpException("Missing or invalid Content-Range on HTTP 206: $cr")
                        if (parsed.first != offset) {
                            throw RetryableHttpException("Content-Range start ${parsed.first} != requested $offset")
                        }
                        if (parsed.third != null && parsed.third != expectedBytes) {
                            throw NonRetryableDownloadException(
                                "$label host size changed (${parsed.third} vs expected $expectedBytes)"
                            )
                        }
                        handedOff = true
                        return OpenedStream(conn, resetToZero = false)
                    }
                    200 -> {
                        val contentLen = conn.contentLengthLong
                        if (contentLen != -1L && contentLen != expectedBytes) {
                            throw NonRetryableDownloadException(
                                "$label host returned unexpected file size ($contentLen vs $expectedBytes)"
                            )
                        }
                        handedOff = true
                        // If we asked for offset > 0 and server ignored Range (sent 200), cleanly reset to 0.
                        return OpenedStream(conn, resetToZero = offset > 0L)
                    }
                    416 -> {
                        val cr = conn.getHeaderField("Content-Range")
                        val total = cr?.let { CONTENT_RANGE_UNSAT_REGEX.matchEntire(it.trim())?.groupValues?.get(1)?.toLongOrNull() }
                        if (total == expectedBytes && offset == expectedBytes) {
                            handedOff = true
                            return OpenedStream(conn, alreadyComplete = true)
                        }
                        // Stale offset -> reset to 0 cleanly on next attempt.
                        throw RetryableHttpException("HTTP 416 Range Not Satisfiable")
                    }
                    408, 429, 500, 502, 503, 504 -> {
                        val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                        throw RetryableHttpException("Model host temporarily returned HTTP $status", retryAfter)
                    }
                    else -> {
                        throw NonRetryableDownloadException("Model host returned HTTP $status")
                    }
                }
            } finally {
                if (!handedOff) {
                    cancellation.detach(conn)
                    runCatching { conn.disconnect() }
                }
            }
        }
        throw RetryableHttpException("$label exceeded redirect limit")
    }

    private fun streamToDisk(
        conn: HttpURLConnection,
        partFile: File,
        startOffset: Long,
        expectedBytes: Long,
        label: String,
        requireGgufMagic: Boolean,
        cancellation: D3DownloadCancellation,
        initialSpeed: Double,
        onProgress: (doneBytes: Long, speedBps: Double) -> Unit,
    ): Long {
        var offset = startOffset
        var speed = initialSpeed
        var lastTickNs = System.nanoTime()
        var bytesSinceTick = 0L
        var emptyReads = 0
        val magicBuf = ByteArray(4)
        var magicChecked = offset >= 4L || !requireGgufMagic

        FileChannel.open(
            partFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            NOFOLLOW_LINKS,
        ).use { channel ->
            if (offset == 0L) {
                channel.truncate(0L)
            }
            channel.position(offset)

            try {
                conn.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (offset < expectedBytes) {
                        cancellation.check()
                        val read =
                            try {
                                input.read(buffer)
                            } catch (e: Exception) {
                                cancellation.check()
                                throw e
                            }
                        if (read < 0) break
                        if (read == 0) {
                            if (++emptyReads > 32) {
                                throw IOException("$label stream stalled")
                            }
                            continue
                        }
                        emptyReads = 0

                        if (!magicChecked) {
                            val start = offset.toInt()
                            val take = minOf(4 - start, read)
                            System.arraycopy(buffer, 0, magicBuf, start, take)
                            if (start + take >= 4) {
                                if (!isGgufMagic(magicBuf)) {
                                    throw NonRetryableDownloadException(
                                        "$label response is not a valid GGUF file (bad header)"
                                    )
                                }
                                magicChecked = true
                            }
                        }

                        val nextOffset = offset + read
                        if (nextOffset > expectedBytes) {
                            throw NonRetryableDownloadException("$label exceeded expected byte size")
                        }

                        val bb = ByteBuffer.wrap(buffer, 0, read)
                        while (bb.hasRemaining()) {
                            val written = channel.write(bb)
                            if (written <= 0) throw IOException("Failed writing $label to storage")
                        }
                        offset = nextOffset
                        bytesSinceTick += read

                        val nowNs = System.nanoTime()
                        val elapsedNs = nowNs - lastTickNs
                        if (elapsedNs >= 250_000_000L || offset == expectedBytes) {
                            if (elapsedNs > 0L) {
                                val instant = bytesSinceTick * 1_000_000_000.0 / elapsedNs
                                speed = if (speed <= 0.0) instant else (speed * 0.72 + instant * 0.28)
                            }
                            lastTickNs = nowNs
                            bytesSinceTick = 0L
                            onProgress(offset, speed)
                        }
                    }
                }
            } finally {
                // Always flush written bytes to OS page cache/disk so pausing or interruption never loses progress.
                runCatching { channel.force(false) }
            }
        }
        return offset
    }

    private fun verifyDiskArtifact(
        file: File,
        expectedBytes: Long,
        expectedSha256: String,
        requireGgufMagic: Boolean,
        cancellation: D3DownloadCancellation,
    ): Boolean {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() != expectedBytes) {
            return false
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            var checkedMagic = !requireGgufMagic
            while (true) {
                cancellation.check()
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                if (!checkedMagic && total == 0L && n >= 4) {
                    if (!isGgufMagic(buf)) return false
                    checkedMagic = true
                }
                total += n
                if (total > expectedBytes) return false
                digest.update(buf, 0, n)
            }
        }
        if (total != expectedBytes) return false
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return actual == expectedSha256
    }

    private fun parseContentRange(raw: String?): Triple<Long, Long, Long?>? {
        if (raw.isNullOrBlank()) return null
        val m = CONTENT_RANGE_REGEX.matchEntire(raw.trim()) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        val end = m.groupValues[2].toLongOrNull() ?: return null
        val total = if (m.groupValues[3] == "*") null else m.groupValues[3].toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        return Triple(start, end, total)
    }

    private fun isGgufMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'G'.code.toByte() &&
            bytes[2] == 'U'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()

    private fun sleepInterruptibly(totalMs: Long, cancellation: D3DownloadCancellation) {
        var remaining = totalMs
        while (remaining > 0L) {
            cancellation.check()
            val step = minOf(200L, remaining)
            try {
                Thread.sleep(step)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                cancellation.check()
                return
            }
            remaining -= step
        }
    }

    private class RetryableHttpException(
        message: String,
        val retryAfterSeconds: Long? = null,
    ) : IOException(message)

    private class NonRetryableDownloadException(message: String) : IOException(message)
}
