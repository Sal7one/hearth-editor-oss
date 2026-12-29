package com.sal7one.heartheditor

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/** A deliberately narrow online adapter: an HTTPS URL serving one MP4 file, never a site page. */
internal class DirectMp4Source(
    private val connection: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
) {
    data class Probe(val url: String, val title: String, val estimatedBytes: Long?)

    data class Transfer(val file: File, val bytes: Long, val sha256: String)

    fun probe(rawUrl: String, cancelled: () -> Unit = {}): Probe {
        val url = acceptedUrl(rawUrl)
        val (resolved, stream) = open(url, probe = true, cancelled)
        try {
            val size =
                if (stream.responseCode == HttpURLConnection.HTTP_PARTIAL)
                    stream.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                else stream.contentLengthLong.takeIf { it >= 0 }
            check(size == null || size in 1..MAX_BYTES) {
                "Direct MP4 exceeds the 512 MiB download limit"
            }
            val name = resolved.path.substringAfterLast('/').ifBlank { "Direct video.mp4" }
            val title =
                java.net.URLDecoder.decode(name, Charsets.UTF_8.name())
                    .take(128)
                    .replace(Regex("[\\p{Cntrl}\\r\\n]"), " ")
                    .ifBlank { "Direct video.mp4" }
            return Probe(resolved.toExternalForm(), title, size)
        } finally {
            stream.disconnect()
        }
    }

    fun download(
        probe: Probe,
        destination: File,
        progress: (Long, Long?) -> Unit = { _, _ -> },
        cancelled: () -> Unit = {},
    ): Transfer {
        require(destination.parentFile?.isDirectory == true)
        check(destination.createNewFile()) { "Download staging file already exists" }
        val digest = MessageDigest.getInstance("SHA-256")
        var length = 0L
        try {
            val (_, stream) = open(acceptedUrl(probe.url), probe = false, cancelled)
            try {
                val declared = stream.contentLengthLong.takeIf { it >= 0 }
                check(declared == null || declared in 1..MAX_BYTES) {
                    "Direct MP4 exceeds the 512 MiB download limit"
                }
                check(
                    probe.estimatedBytes == null ||
                        declared == null ||
                        probe.estimatedBytes == declared
                ) {
                    "The direct MP4 changed since the link was checked"
                }
                stream.inputStream.use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            cancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            check(length <= MAX_BYTES - count) {
                                "Direct MP4 exceeds the 512 MiB download limit"
                            }
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            length += count
                            progress(length, declared)
                        }
                        output.fd.sync()
                    }
                }
                cancelled()
                check(length > 0 && (declared == null || length == declared)) {
                    "Direct MP4 transfer is empty or truncated"
                }
                return Transfer(
                    destination,
                    length,
                    digest.digest().joinToString("") { "%02x".format(it) },
                )
            } finally {
                stream.disconnect()
            }
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    private fun open(
        initial: URL,
        probe: Boolean,
        cancelled: () -> Unit,
    ): Pair<URL, HttpURLConnection> {
        var url = initial
        repeat(4) {
            cancelled()
            val stream = connection(url)
            stream.instanceFollowRedirects = false
            stream.connectTimeout = 10_000
            stream.readTimeout = 15_000
            stream.requestMethod = "GET"
            stream.setRequestProperty("Accept", "video/mp4")
            if (probe) stream.setRequestProperty("Range", "bytes=0-0")
            try {
                val status = stream.responseCode
                if (status in 300..399) {
                    val target =
                        stream.getHeaderField("Location")
                            ?: throw IOException("MP4 link redirected without a destination")
                    url = acceptedUrl(URL(url, target).toExternalForm())
                    stream.disconnect()
                    return@repeat
                }
                if (
                    status != HttpURLConnection.HTTP_OK &&
                        !(probe && status == HttpURLConnection.HTTP_PARTIAL)
                ) {
                    val body =
                        stream.errorStream
                            ?.use { input ->
                                val buffer = ByteArray(4096)
                                val length = input.read(buffer)
                                if (length <= 0) "" else String(buffer, 0, length, Charsets.UTF_8)
                            }
                            ?.trim()
                            .orEmpty()
                    throw IOException(
                        "Source returned HTTP $status" + if (body.isEmpty()) "" else ": $body"
                    )
                }
                val mime = stream.contentType?.substringBefore(';')?.trim()?.lowercase()
                val directMp4 = url.path.lowercase().endsWith(".mp4")
                check(
                    mime == "video/mp4" ||
                        mime == "application/mp4" ||
                        (directMp4 && mime == "application/octet-stream")
                ) {
                    "The link did not serve a direct MP4 file"
                }
                return url to stream
            } catch (error: Throwable) {
                stream.disconnect()
                throw error
            }
        }
        throw IOException("MP4 link redirected too many times")
    }

    private fun acceptedUrl(raw: String): URL {
        require(raw.length in 1..2048 && raw.none(Char::isISOControl)) {
            "Enter a direct HTTPS MP4 link"
        }
        val parsed = URI(raw.trim())
        require(
            parsed.scheme.equals("https", ignoreCase = true) &&
                !parsed.host.isNullOrBlank() &&
                parsed.userInfo == null &&
                parsed.fragment == null
        ) {
            "Enter a direct HTTPS MP4 link"
        }
        return parsed.toURL()
    }

    companion object {
        const val MAX_BYTES: Long = 512L * 1024 * 1024
    }
}
