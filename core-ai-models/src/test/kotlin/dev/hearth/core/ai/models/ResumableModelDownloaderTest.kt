package dev.hearth.core.ai.models

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumableModelDownloaderTest {
    @get:Rule val temp = TemporaryFolder()

    private fun makeGgufFixture(size: Int): Pair<ByteArray, String> {
        val data = ByteArray(size) { i -> ((i * 31 + 7) and 0xff).toByte() }
        data[0] = 'G'.code.toByte()
        data[1] = 'G'.code.toByte()
        data[2] = 'U'.code.toByte()
        data[3] = 'F'.code.toByte()
        val sha =
            MessageDigest.getInstance("SHA-256")
                .digest(data)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return data to sha
    }

    private class FakeRangeConnection(
        url: URL,
        private val onOpen: (rangeHeader: String?) -> ResponseSpec,
    ) : HttpURLConnection(url) {
        data class ResponseSpec(
            val status: Int,
            val headers: Map<String, String> = emptyMap(),
            val contentLength: Long = -1L,
            val stream: InputStream = ByteArrayInputStream(ByteArray(0)),
        )

        private var rangeHeader: String? = null
        private var resolved: ResponseSpec? = null

        private fun ensureResolved(): ResponseSpec =
            resolved ?: onOpen(rangeHeader).also { resolved = it }

        override fun setRequestProperty(key: String?, value: String?) {
            if (key.equals("Range", ignoreCase = true)) rangeHeader = value
            super.setRequestProperty(key, value)
        }

        override fun connect() {
            ensureResolved()
        }

        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode(): Int = ensureResolved().status
        override fun getContentLengthLong(): Long = ensureResolved().contentLength
        override fun getHeaderField(name: String?): String? =
            ensureResolved().headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override fun getInputStream(): InputStream = ensureResolved().stream
    }

    private fun droppingStream(slice: ByteArray, cutAfter: Int): InputStream =
        object : InputStream() {
            private var pos = 0
            override fun read(): Int {
                val b = ByteArray(1)
                return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= cutAfter) throw IOException("simulated mid-stream TCP reset")
                val take = minOf(len, cutAfter - pos, slice.size - pos)
                if (take <= 0) return -1
                System.arraycopy(slice, pos, b, off, take)
                pos += take
                return take
            }
        }

    @Test
    fun recoversFromMidStreamDropsAndHttp503WithExactRangeResume() {
        val (payload, sha) = makeGgufFixture(2048)
        val part = temp.newFolder("stage").resolve("model.gguf.part")
        val seenRanges = mutableListOf<String?>()
        val attempt = AtomicInteger(0)

        val result =
            ResumableModelDownloader.downloadToPart(
                url = URL("https://huggingface.co/test/resolve/rev/model.gguf"),
                partFile = part,
                expectedBytes = payload.size.toLong(),
                expectedSha256 = sha,
                label = "Test GGUF",
                requireGgufMagic = true,
                backoffScaleMs = 1L,
                connect = { url ->
                    FakeRangeConnection(url) { range ->
                        seenRanges += range
                        when (attempt.incrementAndGet()) {
                            1 -> FakeRangeConnection.ResponseSpec(
                                status = 200,
                                contentLength = payload.size.toLong(),
                                stream = droppingStream(payload, cutAfter = 700),
                            )
                            2 -> FakeRangeConnection.ResponseSpec(
                                status = 503,
                            )
                            3 -> {
                                assertEquals("bytes=700-", range)
                                val slice = payload.copyOfRange(700, payload.size)
                                FakeRangeConnection.ResponseSpec(
                                    status = 206,
                                    headers = mapOf("Content-Range" to "bytes 700-${payload.size - 1}/${payload.size}"),
                                    contentLength = slice.size.toLong(),
                                    stream = droppingStream(slice, cutAfter = 600),
                                )
                            }
                            else -> {
                                assertEquals("bytes=1300-", range)
                                val slice = payload.copyOfRange(1300, payload.size)
                                FakeRangeConnection.ResponseSpec(
                                    status = 206,
                                    headers = mapOf("Content-Range" to "bytes 1300-${payload.size - 1}/${payload.size}"),
                                    contentLength = slice.size.toLong(),
                                    stream = ByteArrayInputStream(slice),
                                )
                            }
                        }
                    }
                },
            )

        assertEquals(part, result)
        assertArrayEquals(payload, result.readBytes())
        assertEquals(listOf(null, "bytes=700-", "bytes=700-", "bytes=1300-"), seenRanges)
    }

    @Test
    fun pausePreservesPartBytesAndSecondCallResumesByteExact() {
        val (payload, sha) = makeGgufFixture(2048)
        val part = temp.newFolder("pause").resolve("model.gguf.part")
        val cancel1 = D3DownloadCancellation()

        // First call cancels cleanly after 900 bytes written.
        val paused = runCatching {
            ResumableModelDownloader.downloadToPart(
                url = URL("https://huggingface.co/test/resolve/rev/model.gguf"),
                partFile = part,
                expectedBytes = payload.size.toLong(),
                expectedSha256 = sha,
                label = "Test GGUF",
                requireGgufMagic = true,
                cancellation = cancel1,
                backoffScaleMs = 1L,
                connect = { url ->
                    FakeRangeConnection(url) { _ ->
                        FakeRangeConnection.ResponseSpec(
                            status = 200,
                            contentLength = payload.size.toLong(),
                            stream = object : InputStream() {
                                var pos = 0
                                override fun read(): Int = -1
                                override fun read(b: ByteArray, off: Int, len: Int): Int {
                                    if (pos >= 900) {
                                        cancel1.cancel()
                                        throw IOException("paused")
                                    }
                                    val take = minOf(len, 900 - pos)
                                    System.arraycopy(payload, pos, b, off, take)
                                    pos += take
                                    return take
                                }
                            },
                        )
                    }
                },
            )
        }.exceptionOrNull()

        assertTrue(paused is CancellationException)
        assertTrue(part.isFile)
        assertEquals(900L, part.length())

        // Second call resumes from 900 -> 2048 without re-downloading first 900 bytes!
        var resumedRange: String? = null
        ResumableModelDownloader.downloadToPart(
            url = URL("https://huggingface.co/test/resolve/rev/model.gguf"),
            partFile = part,
            expectedBytes = payload.size.toLong(),
            expectedSha256 = sha,
            label = "Test GGUF",
            requireGgufMagic = true,
            backoffScaleMs = 1L,
            connect = { url ->
                FakeRangeConnection(url) { range ->
                    resumedRange = range
                    val slice = payload.copyOfRange(900, payload.size)
                    FakeRangeConnection.ResponseSpec(
                        status = 206,
                        headers = mapOf("Content-Range" to "bytes 900-${payload.size - 1}/${payload.size}"),
                        contentLength = slice.size.toLong(),
                        stream = ByteArrayInputStream(slice),
                    )
                }
            },
        )
        assertEquals("bytes=900-", resumedRange)
        assertArrayEquals(payload, part.readBytes())
    }

    @Test
    fun handles200FallbackWhenProxyIgnoresRangeAndRecoversCorruptPartial() {
        val (payload, sha) = makeGgufFixture(1024)
        val part = temp.newFolder("fallback").resolve("model.gguf.part")
        // Seed a corrupt partial file that starts with valid GGUF magic but wrong body bytes!
        val corrupt = payload.copyOfRange(0, 512)
        corrupt[100] = (corrupt[100].toInt() xor 0x55).toByte()
        part.writeBytes(corrupt)

        val calls = AtomicInteger(0)
        ResumableModelDownloader.downloadToPart(
            url = URL("https://huggingface.co/test/resolve/rev/model.gguf"),
            partFile = part,
            expectedBytes = payload.size.toLong(),
            expectedSha256 = sha,
            label = "Test GGUF",
            requireGgufMagic = true,
            backoffScaleMs = 1L,
            connect = { url ->
                FakeRangeConnection(url) { range ->
                    when (calls.incrementAndGet()) {
                        1 -> {
                            // First attempt sends 206 for bytes 512..1023 -> combined file will fail SHA-256!
                            assertEquals("bytes=512-", range)
                            val slice = payload.copyOfRange(512, payload.size)
                            FakeRangeConnection.ResponseSpec(
                                status = 206,
                                headers = mapOf("Content-Range" to "bytes 512-${payload.size - 1}/${payload.size}"),
                                contentLength = slice.size.toLong(),
                                stream = ByteArrayInputStream(slice),
                            )
                        }
                        else -> {
                            // Automatic clean restart from byte 0 (200 OK) passes SHA-256!
                            assertNull(range)
                            FakeRangeConnection.ResponseSpec(
                                status = 200,
                                contentLength = payload.size.toLong(),
                                stream = ByteArrayInputStream(payload),
                            )
                        }
                    }
                }
            },
        )
        assertEquals(2, calls.get())
        assertArrayEquals(payload, part.readBytes())
    }

    @Test
    fun waitsForNetworkRecoveryAndReResolvesRedirectsOverHttps() {
        val (payload, sha) = makeGgufFixture(1024)
        val part = temp.newFolder("net").resolve("model.gguf.part")
        val waitCalls = AtomicInteger(0)
        val attempts = AtomicInteger(0)

        ResumableModelDownloader.downloadToPart(
            url = URL("https://huggingface.co/test/resolve/rev/model.gguf"),
            partFile = part,
            expectedBytes = payload.size.toLong(),
            expectedSha256 = sha,
            label = "Test GGUF",
            requireGgufMagic = true,
            backoffScaleMs = 1L,
            waitForNetwork = { onStatus ->
                waitCalls.incrementAndGet()
                onStatus("Waiting for internet…")
                true
            },
            connect = { url ->
                FakeRangeConnection(url) { _ ->
                    when (url.host) {
                        "huggingface.co" -> FakeRangeConnection.ResponseSpec(
                            status = 302,
                            headers = mapOf("Location" to "https://cdn-lfs.hf.co/signed-token/model.gguf"),
                        )
                        else -> {
                            if (attempts.incrementAndGet() == 1) {
                                throw IOException("Network unreachable during Wi-Fi -> 5G switch")
                            }
                            FakeRangeConnection.ResponseSpec(
                                status = 200,
                                contentLength = payload.size.toLong(),
                                stream = ByteArrayInputStream(payload),
                            )
                        }
                    }
                }
            },
        )
        assertEquals(1, waitCalls.get())
        assertArrayEquals(payload, part.readBytes())
    }
}
