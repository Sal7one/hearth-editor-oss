package com.sal7one.heartheditor

import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class DirectMp4SourceTest {
    private class Response(
        url: URL,
        private val status: Int,
        private val mime: String = "video/mp4",
        private val body: ByteArray = byteArrayOf(1, 2, 3),
        private val declared: Long = body.size.toLong(),
        private val location: String? = null,
    ) : HttpURLConnection(url) {
        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getResponseCode() = status

        override fun getContentType() = mime

        override fun getContentLengthLong() = declared

        override fun getHeaderField(name: String?): String? =
            when (name?.lowercase()) {
                "location" -> location
                "content-range" -> if (status == HTTP_PARTIAL) "bytes 0-0/${body.size}" else null
                else -> null
            }

        override fun getInputStream() = ByteArrayInputStream(body)
    }

    @Test
    fun probeAndTransferOneExplicitMp4() {
        val bytes = ByteArray(600) { it.toByte() }
        val source = DirectMp4Source { url ->
            Response(
                url,
                if (url.toExternalForm().contains("signed")) 200 else 206,
                body = bytes,
                declared = bytes.size.toLong(),
            )
        }
        val probe = source.probe("https://media.example/clip.mp4?token=signed")
        assertEquals("clip.mp4", probe.title)
        assertEquals(600L, probe.estimatedBytes)
        val folder = Files.createTempDirectory("direct-mp4").toFile()
        try {
            val result = source.download(probe, File(folder, "media.mp4"))
            assertArrayEquals(bytes, result.file.readBytes())
            assertEquals(600L, result.bytes)
            assertEquals(64, result.sha256.length)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun truncatedTransferLeavesNoFile() {
        val source = DirectMp4Source { Response(it, 200, declared = 50) }
        val folder = Files.createTempDirectory("direct-mp4").toFile()
        try {
            val file = File(folder, "media.mp4")
            assertThrows(IllegalStateException::class.java) {
                source.download(DirectMp4Source.Probe("https://media.example/a.mp4", "a", 50), file)
            }
            assertFalse(file.exists())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun cancellationAndBadMimeNeverPublish() {
        val source = DirectMp4Source { Response(it, 200, body = ByteArray(65_537)) }
        val folder = Files.createTempDirectory("direct-mp4").toFile()
        try {
            val file = File(folder, "media.mp4")
            assertThrows(IllegalArgumentException::class.java) {
                source.download(
                    DirectMp4Source.Probe("https://media.example/a.mp4", "a", null),
                    file,
                    cancelled = { throw IllegalArgumentException("cancelled") },
                )
            }
            assertFalse(file.exists())
            val html = DirectMp4Source { Response(it, 200, mime = "text/html") }
            assertThrows(IllegalStateException::class.java) {
                html.probe("https://media.example/watch")
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun refusesDowngradeAndUserInfo() {
        val redirect = DirectMp4Source {
            Response(it, 302, location = "http://media.example/a.mp4")
        }
        assertThrows(IllegalArgumentException::class.java) {
            redirect.probe("https://media.example/a.mp4")
        }
        assertThrows(IllegalArgumentException::class.java) {
            redirect.probe("https://user:secret@media.example/a.mp4")
        }
    }

    @Test
    fun refusesChangedFileAfterFormatChoice() {
        val source = DirectMp4Source { Response(it, 200, declared = 3) }
        val folder = Files.createTempDirectory("direct-mp4").toFile()
        try {
            val file = File(folder, "media.mp4")
            assertThrows(IllegalStateException::class.java) {
                source.download(
                    DirectMp4Source.Probe("https://media.example/a.mp4", "a", 5),
                    file,
                )
            }
            assertFalse(file.exists())
        } finally {
            folder.deleteRecursively()
        }
    }
}
