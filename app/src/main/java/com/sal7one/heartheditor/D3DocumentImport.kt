package com.sal7one.heartheditor

import android.content.ContentResolver
import android.net.Uri
import dev.hearth.core.ai.models.D3EdgeModel
import java.io.Closeable
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/** Owns document streams until provider cleanup actually finishes, even after cancellation. */
internal class D3DocumentCancellation {
    private val lock = Any()
    private var cancelled = false
    private val streams = mutableSetOf<D3OwnedDocumentStream>()

    fun isCancelled(): Boolean = synchronized(lock) { cancelled }

    fun attach(stream: D3OwnedDocumentStream) {
        val accepted = synchronized(lock) {
            if (cancelled) false else { streams.add(stream); true }
        }
        if (!accepted) {
            stream.close()
            throw CancellationException("D3 import cancelled")
        }
    }

    fun detach(stream: D3OwnedDocumentStream) = synchronized(lock) { streams.remove(stream); Unit }

    fun cancel() {
        val open = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            streams.toList()
        }
        // Document providers can block on close. Never call them on the UI thread.
        open.forEach { stream ->
            runCatching {
                Thread({ runCatching { stream.close() } }, "hearth-d3-document-close").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }
}

/** A second close waits for the first, so the worker retains its admission slot until cleanup. */
internal class D3OwnedDocumentStream(private val source: InputStream) : Closeable {
    private val closing = AtomicBoolean(false)
    private val closed = CountDownLatch(1)
    fun read(buffer: ByteArray, offset: Int, length: Int): Int = source.read(buffer, offset, length)
    override fun close() {
        if (closing.compareAndSet(false, true)) {
            try { source.close() } catch (_: Exception) {
                throw IllegalStateException("Could not close the selected D3 document")
            } finally { closed.countDown() }
        } else {
            var interrupted = false
            while (true) {
                try { closed.await(); break } catch (_: InterruptedException) { interrupted = true }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}

/** Opens lazily so only the part currently being consumed needs a live provider stream. */
internal class D3DocumentPart(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val model: Boolean,
    private val cancellation: D3DocumentCancellation,
) : InputStream() {
    private val expectedBytes = if (model) D3EdgeModel.modelBytes else D3EdgeModel.projectorBytes
    private val expectedHash = if (model) D3EdgeModel.modelSha256 else D3EdgeModel.projectorSha256
    private val expectedName = if (model) D3EdgeModel.modelName else D3EdgeModel.projectorName
    private val role = if (model) "model" else "vision projector"
    private val digest = MessageDigest.getInstance("SHA-256")
    private var stream: D3OwnedDocumentStream? = null
    private var count = 0L
    private var verified = false
    private var closed = false

    override fun read(): Int {
        val one = ByteArray(1)
        val result = read(one, 0, 1)
        return if (result < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        check(!closed) { "D3 document is closed" }
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        if (cancellation.isCancelled()) throw CancellationException("D3 import cancelled")
        if (verified) return -1
        val input = stream ?: run {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose a document for the D3 $role" }
            val opened = try { resolver.openInputStream(uri) } catch (_: Exception) {
                if (cancellation.isCancelled()) throw CancellationException("D3 import cancelled")
                error("Could not open the D3 $role document. Please select it again.")
            } ?: error("Could not open the D3 $role document. Please select it again.")
            val owned = D3OwnedDocumentStream(opened)
            cancellation.attach(owned)
            stream = owned
            owned
        }
        val allowed = minOf(length.toLong(), expectedBytes - count + 1).toInt()
        val read = try { input.read(buffer, offset, allowed) } catch (_: Exception) {
            if (cancellation.isCancelled()) throw CancellationException("D3 import cancelled")
            error("Could not read the D3 $role document. Please select it again.")
        }
        if (cancellation.isCancelled()) throw CancellationException("D3 import cancelled")
        if (read < 0) {
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            require(count == expectedBytes && hash == expectedHash) {
                "The selected D3 $role is incorrect. Choose $expectedName; the two files may be swapped."
            }
            verified = true
            return -1
        }
        if (read > 0) {
            count += read
            require(count <= expectedBytes) {
                "The selected D3 $role is too large. Choose $expectedName; the two files may be swapped."
            }
            digest.update(buffer, offset, read)
        }
        return read
    }

    override fun close() {
        if (closed) return
        closed = true
        stream?.let { input ->
            try { input.close() } finally { cancellation.detach(input) }
        }
        stream = null
    }
}
