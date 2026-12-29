package dev.hearth.core.ai.models

import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Entry points of libhearth_d3 (Protocol v3). The members stay public so their JNI names are not mangled. */
internal object D3SessionNative {
    init { System.loadLibrary("hearth_d3") }
    external fun protocolVersion(): Int
    external fun configureCacheDir(cacheDir: ByteArray)
    external fun open(model: ByteArray, projector: ByteArray, threads: Int, computeMode: Int): Long
    external fun info(handle: Long): ByteArray
    external fun benchmark(handle: Long, requestId: Long): ByteArray
    external fun answer(handle: Long, requestId: Long, request: ByteArray, image: ByteArray?): ByteArray
    external fun plan(handle: Long, requestId: Long, request: ByteArray, image: ByteArray?): ByteArray
    external fun warm(handle: Long, requestId: Long, image: ByteArray?): ByteArray
    external fun answerVideo(handle: Long, requestId: Long, request: ByteArray, frames: Array<ByteArray>,
        indices: LongArray, fps: Double, width: Int, height: Int): ByteArray
    external fun cancel(handle: Long, requestId: Long)
    external fun close(handle: Long)
}

/**
 * One resident D3 model, in the shape of Hearth's common-jni sessions: verify and load once,
 * serve many requests, stop one request without poisoning the next, and free native memory only
 * after a running call has left. Every decision is made in native code; this class owns the
 * handle and the thread that blocks on it, nothing else.
 */
internal class D3Session private constructor(
    handle: Long,
    /** Backend, pinned runtime, threads and compiled CPU features, as the library reports them. */
    val executionInfo: String,
) : Closeable {
    private val handle = AtomicLong(handle)
    private val requests = AtomicLong(0)
    // Native calls block. One daemon thread keeps them in order and off the coroutine dispatchers.
    private val worker: ExecutorService =
        Executors.newSingleThreadExecutor { task -> Thread(task, "hearth-d3").apply { isDaemon = true } }

    /** Typed questions about one state; see d3_session.h for conditions between questions. */
    suspend fun answer(request: String, image: ByteArray?): String =
        call { native, id -> D3SessionNative.answer(native, id, request.toByteArray(Charsets.UTF_8), image) }

    /** The model composes an ordered plan from the offered tools. */
    suspend fun plan(request: String, image: ByteArray?): String =
        call { native, id -> D3SessionNative.plan(native, id, request.toByteArray(Charsets.UTF_8), image) }

    /** Pages the weights in and caches this image's embeddings before the real request arrives. */
    suspend fun warm(image: ByteArray?): String = call { native, id -> D3SessionNative.warm(native, id, image) }

    /** Runs a 3-pass on-device benchmark (cold vision + cached zero-decode splice + text-only). */
    suspend fun benchmark(): String = call { native, id -> D3SessionNative.benchmark(native, id) }

    /** Gated: temporal parity with the checkpoint is not established. */
    suspend fun answerVideo(request: String, video: D3PreparedVideo): String {
        ensureD3VideoRuntime()
        return call { native, id ->
            D3SessionNative.answerVideo(native, id, request.toByteArray(Charsets.UTF_8),
                Array(video.frameCount) { video.encodedFrame(it) },
                LongArray(video.frameCount) { video.sourceIndex(it).toLong() },
                video.sourceFps, video.width, video.height)
        }
    }

    private suspend fun call(block: (Long, Long) -> ByteArray): String {
        val id = requests.incrementAndGet()
        return suspendCancellableCoroutine { continuation ->
            // Cancelling the coroutine stops this request only; the session stays usable.
            continuation.invokeOnCancellation {
                handle.get().takeIf { it != 0L }?.let { D3SessionNative.cancel(it, id) }
            }
            try {
                worker.execute {
                    // A cancelled continuation ignores this late result.
                    continuation.resumeWith(runCatching {
                        val native = handle.get()
                        check(native != 0L) { "D3 session is closed" }
                        block(native, id).toString(Charsets.UTF_8)
                    })
                }
            } catch (failure: RejectedExecutionException) {
                continuation.resumeWithException(IllegalStateException("D3 session is closed", failure))
            }
        }
    }

    /**
     * Blocking; call it off the main thread. Stops the running request, waits for it to leave
     * native code and frees the model.
     */
    override fun close() {
        val native = handle.getAndSet(0)
        if (native == 0L) return
        worker.shutdown()
        D3SessionNative.close(native)
    }

    companion object {
        private const val PROTOCOL = 3
        // Bundles whose pinned hashes this process has already checked, keyed by file identity.
        private val verified = HashSet<String>()

        private fun requireProtocol() {
            val protocol = try {
                D3SessionNative.protocolVersion()
            } catch (failure: LinkageError) {
                throw IllegalStateException("The D3 runtime is missing from this build: ${failure.message}", failure)
            }
            check(protocol == PROTOCOL) { "D3 runtime protocol mismatch: expected $PROTOCOL, got $protocol" }
        }

        fun configureCacheDir(cacheDir: File) {
            requireProtocol()
            D3SessionNative.configureCacheDir(cacheDir.absolutePath.toByteArray(Charsets.UTF_8))
        }

        /**
         * Blocking. Hashes both pinned files the first time this process sees them, then loads
         * the model with the requested compute policy (Vulkan 1.4 / Adreno OpenCL / ARM64 CPU).
         * The image projector loads later, on the first request that has an image.
         */
        fun open(
            bundle: File,
            threads: Int,
            computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
            cancelled: () -> Boolean,
        ): D3Session {
            requireProtocol()
            D3OpenedArtifacts.open(bundle).use { artifacts ->
                val identity = artifacts.identity()
                if (synchronized(verified) { identity !in verified }) {
                    artifacts.verify(cancelled)
                    synchronized(verified) { verified += identity }
                }
            }
            val native = D3SessionNative.open(
                File(bundle, D3EdgeModel.modelName).absolutePath.toByteArray(Charsets.UTF_8),
                File(bundle, D3EdgeModel.projectorName).absolutePath.toByteArray(Charsets.UTF_8),
                threads,
                computeMode.wireId,
            )
            check(native != 0L) { "D3 returned an invalid native handle" }
            // If reading the description fails, the just-loaded model still belongs to this call.
            try {
                return D3Session(native, D3SessionNative.info(native).toString(Charsets.UTF_8))
            } catch (failure: Throwable) {
                try { D3SessionNative.close(native) } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
                throw failure
            }
        }
    }
}
