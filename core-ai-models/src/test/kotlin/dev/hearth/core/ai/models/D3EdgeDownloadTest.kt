package dev.hearth.core.ai.models

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class D3EdgeDownloadTest {
    @get:Rule val root = TemporaryFolder()
    private class FakeConnection(
        url: URL,
        private val status: Int = 200,
        private val bytes: ByteArray = byteArrayOf(1, 2, 3),
        private val location: String? = null,
        private val declaredLength: Long = bytes.size.toLong(),
        private val body: (() -> InputStream)? = null,
        private val onDisconnect: () -> Unit = {},
    ) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() { disconnected = true; onDisconnect() }
        override fun getResponseCode() = status
        override fun getContentLengthLong() = declaredLength
        override fun getHeaderField(name: String?) = if (name == "Location") location else null
        override fun getInputStream(): InputStream = body?.invoke() ?: ByteArrayInputStream(bytes)
    }

    @Test fun opensStreamsSequentiallyAndDisconnectsAtEof() {
        val calls = mutableListOf<FakeConnection>()
        val token = D3DownloadCancellation()
        val result = downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
            token, { url -> FakeConnection(url).also { calls += it } }) { model, projector ->
            assertTrue(calls.isEmpty())
            assertArrayEquals(byteArrayOf(1, 2, 3), model.readBytes())
            assertEquals(1, calls.size)
            assertTrue(calls.single().disconnected)
            assertArrayEquals(byteArrayOf(1, 2, 3), projector.readBytes())
            "done"
        }
        assertEquals("done", result)
        assertEquals(2, calls.size)
        assertTrue(calls.all { it.disconnected })
    }

    @Test fun redirectsStayHttpsAndWrongLengthsFailBeforeBody() {
        val calls = mutableListOf<FakeConnection>()
        val redirect = runCatching {
            downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                D3DownloadCancellation(), { url -> FakeConnection(url, status = 302, location = "http://bad.test/file").also { calls += it } }) { model, _ -> model.readBytes() }
        }
        assertTrue(redirect.isFailure)
        assertEquals(1, calls.size)
        assertTrue(calls.single().disconnected)
        val mismatch = mutableListOf<FakeConnection>()
        val result = runCatching {
            downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                D3DownloadCancellation(), { url -> FakeConnection(url, declaredLength = 4).also { mismatch += it } }) { model, _ -> model.readBytes() }
        }
        assertTrue(result.isFailure)
        assertTrue(mismatch.single().disconnected)
    }

    @Test fun redirectLoopsAreBoundedAndAllConnectionsClose() {
        val calls = mutableListOf<FakeConnection>()
        val failure = runCatching {
            downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                D3DownloadCancellation(), { url -> FakeConnection(url, status = 302, location = "/again").also { calls += it } }) { model, _ -> model.readBytes() }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(6, calls.size)
        assertTrue(calls.all { it.disconnected })
    }

    @Test fun downloadedPartsArePublishedOnlyAfterInstallerIntegrityChecks() {
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(4, 5)
        fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val folder = root.newFolder("models")
        val token = D3DownloadCancellation()
        fun install(secondHash: String) = downloadD3Parts(
            URL("https://example.test/model"), first.size.toLong(), URL("https://example.test/projector"), second.size.toLong(),
            token, { url -> FakeConnection(url, bytes = if (url.path == "/model") first else second) },
        ) { model, projector ->
            installD3Bundle(folder, D3InstallPart("model", first.size.toLong(), hash(first), model),
                D3InstallPart("projector", second.size.toLong(), secondHash, projector), token::isCancelled) { _, _ -> }
        }
        assertTrue(runCatching { install("0".repeat(64)) }.isFailure)
        assertTrue(folder.listFiles().orEmpty().isEmpty())
        val installed = install(hash(second))
        assertArrayEquals(first, installed.resolve("model").readBytes())
        assertArrayEquals(second, installed.resolve("projector").readBytes())
        assertTrue(installed.resolve(D3EdgeInstaller.READY_FILE).isFile)
    }

    @Test fun cancellationDisconnectsAnActiveRead() {
        val token = D3DownloadCancellation()
        val entered = CountDownLatch(1)
        val disconnected = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<Throwable?> {
                runCatching {
                    downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                        token, { url -> FakeConnection(url, body = { object : InputStream() {
                            override fun read(): Int { entered.countDown(); check(disconnected.await(5, TimeUnit.SECONDS)); throw IOException("disconnected") }
                        } }, onDisconnect = { disconnected.countDown() }) }) { model, _ -> model.read() }
                }.exceptionOrNull()
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            token.cancel()
            assertTrue(future.get(5, TimeUnit.SECONDS) is CancellationException)
        } finally {
            token.cancel()
            pool.shutdownNow()
        }
    }

    @Test fun cancellationDoesNotWaitOnABlockedDisconnect() {
        val token = D3DownloadCancellation()
        val enteredRead = CountDownLatch(1)
        val enteredDisconnect = CountDownLatch(1)
        val allowDisconnect = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val download = pool.submit<Throwable?> {
                runCatching {
                    downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                        token, { url -> FakeConnection(url, body = { object : InputStream() {
                            override fun read(): Int {
                                enteredRead.countDown()
                                check(allowDisconnect.await(5, TimeUnit.SECONDS))
                                throw IOException("closed")
                            }
                        } }, onDisconnect = {
                            enteredDisconnect.countDown()
                            check(allowDisconnect.await(5, TimeUnit.SECONDS))
                        }) }) { model, _ -> model.read() }
                }.exceptionOrNull()
            }
            assertTrue(enteredRead.await(5, TimeUnit.SECONDS))
            val cancel = pool.submit { token.cancel() }
            cancel.get(2, TimeUnit.SECONDS) // disconnect remains blocked; cancellation must return.
            assertTrue(token.isCancelled())
            assertTrue(enteredDisconnect.await(5, TimeUnit.SECONDS))
            allowDisconnect.countDown()
            assertTrue(download.get(5, TimeUnit.SECONDS) is CancellationException)
        } finally {
            allowDisconnect.countDown()
            token.cancel()
            pool.shutdownNow()
        }
    }

    @Test fun uncheckedProviderFailureAfterCancellationIsReportedAsCancellation() {
        val token = D3DownloadCancellation()
        val failure = runCatching {
            downloadD3Parts(URL("https://example.test/model"), 3, URL("https://example.test/projector"), 3,
                token, { url -> FakeConnection(url, body = { object : InputStream() {
                    override fun read(): Int {
                        token.cancel()
                        throw IllegalStateException("provider disconnected")
                    }
                } }) }) { model, _ -> model.read() }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }
}
