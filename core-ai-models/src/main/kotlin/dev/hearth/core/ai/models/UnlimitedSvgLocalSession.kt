package dev.hearth.core.ai.models

import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** JNI callback invoked from C++ `svg_jni.cpp` on UTF-8 token chunk boundaries. */
interface UnlimitedSvgStreamCallback {
    fun onDelta(utf8Chunk: ByteArray, totalTokens: Int)
}

/** JNI callback invoked from C++ `svg_jni.cpp` during streaming mmproj F16 -> Q8_0 quantization. */
interface UnlimitedSvgQuantizeCallback {
    fun onProgress(doneBytes: Long, totalBytes: Long)
}

/** Entry points inside `libhearth_d3.so` for on-device `baidu/Unlimited-SVG` (Protocol v4). */
internal object UnlimitedSvgNative {
    init {
        System.loadLibrary("hearth_d3")
    }

    external fun protocolVersion(): Int
    external fun configureCacheDir(cacheDir: ByteArray)
    external fun runtimeDiagnostics(): ByteArray
    external fun inspectProjector(projectorPath: ByteArray): ByteArray
    external fun quantizeProjectorQ8(
        inputPath: ByteArray,
        outputPath: ByteArray,
        threads: Int,
        callback: UnlimitedSvgQuantizeCallback?,
    ): ByteArray

    external fun open(
        model: ByteArray,
        projector: ByteArray,
        threads: Int,
        nCtx: Int,
        computeMode: Int,
    ): Long

    external fun info(handle: Long): ByteArray
    external fun verifyProjector(handle: Long): ByteArray
    external fun benchmark(handle: Long, requestId: Long): ByteArray
    external fun vectorize(
        handle: Long,
        requestId: Long,
        pngBytes: ByteArray,
        temperature: Float,
        maxTokens: Int,
        visionSide: Int,
        callback: UnlimitedSvgStreamCallback?,
    ): ByteArray

    external fun continueVectorize(
        handle: Long,
        requestId: Long,
        pngBytes: ByteArray,
        existingSvg: ByteArray,
        temperature: Float,
        maxTokens: Int,
        visionSide: Int,
        breakRepetition: Boolean,
        callback: UnlimitedSvgStreamCallback?,
    ): ByteArray

    external fun trimMemory(handle: Long)
    external fun stopKeep(handle: Long, requestId: Long)
    external fun cancel(handle: Long, requestId: Long)
    external fun close(handle: Long)
}

internal class UnlimitedSvgLocalSession private constructor(
    handle: Long,
    val executionInfo: String,
) : Closeable {
    private val handle = AtomicLong(handle)
    private val requests = AtomicLong(0)
    private val activeRequestId = AtomicLong(0)
    private val worker: ExecutorService =
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "hearth-svg-jni").apply { isDaemon = true }
        }

    suspend fun verifyProjector(): String =
        runBlockingOnWorker { native ->
            UnlimitedSvgNative.verifyProjector(native).toString(Charsets.UTF_8)
        }

    suspend fun benchmark(): String {
        val id = requests.incrementAndGet()
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                handle.get().takeIf { it != 0L }?.let { UnlimitedSvgNative.cancel(it, id) }
            }
            try {
                worker.execute {
                    activeRequestId.set(id)
                    try {
                        continuation.resumeWith(
                            runCatching {
                                val native = handle.get()
                                check(native != 0L) { "Unlimited-SVG session is closed" }
                                UnlimitedSvgNative.benchmark(native, id).toString(Charsets.UTF_8)
                            }
                        )
                    } finally {
                        activeRequestId.compareAndSet(id, 0)
                    }
                }
            } catch (failure: RejectedExecutionException) {
                continuation.resumeWithException(
                    IllegalStateException("Unlimited-SVG session is closed", failure)
                )
            }
        }
    }

    suspend fun vectorize(
        pngBytes: ByteArray,
        temperature: Float,
        maxTokens: Int,
        visionSide: Int,
        callback: UnlimitedSvgStreamCallback?,
    ): String {
        val id = requests.incrementAndGet()
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                handle.get().takeIf { it != 0L }?.let { UnlimitedSvgNative.cancel(it, id) }
            }
            try {
                worker.execute {
                    activeRequestId.set(id)
                    try {
                        continuation.resumeWith(
                            runCatching {
                                val native = handle.get()
                                check(native != 0L) { "Unlimited-SVG session is closed" }
                                UnlimitedSvgNative.vectorize(
                                    native,
                                    id,
                                    pngBytes,
                                    temperature,
                                    maxTokens,
                                    visionSide,
                                    callback,
                                ).toString(Charsets.UTF_8)
                            }
                        )
                    } finally {
                        activeRequestId.compareAndSet(id, 0)
                    }
                }
            } catch (failure: RejectedExecutionException) {
                continuation.resumeWithException(
                    IllegalStateException("Unlimited-SVG session is closed", failure)
                )
            }
        }
    }

    suspend fun continueVectorize(
        pngBytes: ByteArray,
        existingSvg: String,
        temperature: Float,
        maxTokens: Int,
        visionSide: Int,
        breakRepetition: Boolean,
        callback: UnlimitedSvgStreamCallback?,
    ): String {
        val id = requests.incrementAndGet()
        val existingBytes = existingSvg.toByteArray(Charsets.UTF_8)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                handle.get().takeIf { it != 0L }?.let { UnlimitedSvgNative.cancel(it, id) }
            }
            try {
                worker.execute {
                    activeRequestId.set(id)
                    try {
                        continuation.resumeWith(
                            runCatching {
                                val native = handle.get()
                                check(native != 0L) { "Unlimited-SVG session is closed" }
                                UnlimitedSvgNative.continueVectorize(
                                    native,
                                    id,
                                    pngBytes,
                                    existingBytes,
                                    temperature,
                                    maxTokens,
                                    visionSide,
                                    breakRepetition,
                                    callback,
                                ).toString(Charsets.UTF_8)
                            }
                        )
                    } finally {
                        activeRequestId.compareAndSet(id, 0)
                    }
                }
            } catch (failure: RejectedExecutionException) {
                continuation.resumeWithException(
                    IllegalStateException("Unlimited-SVG session is closed", failure)
                )
            }
        }
    }

    /** Releases cached vision projector memory if kept warm. */
    fun trimMemory() {
        val native = handle.get()
        if (native != 0L) {
            runCatching { UnlimitedSvgNative.trimMemory(native) }
        }
    }

    /** Clean early stop ("Keep So Far"): returns all SVG tokens generated up to the current token. */
    fun stopKeepActive() {
        val native = handle.get()
        val id = activeRequestId.get()
        if (native != 0L && id != 0L) {
            UnlimitedSvgNative.stopKeep(native, id)
        }
    }

    private suspend fun runBlockingOnWorker(block: (Long) -> String): String =
        suspendCancellableCoroutine { continuation ->
            try {
                worker.execute {
                    continuation.resumeWith(
                        runCatching {
                            val native = handle.get()
                            check(native != 0L) { "Unlimited-SVG session is closed" }
                            block(native)
                        }
                    )
                }
            } catch (failure: RejectedExecutionException) {
                continuation.resumeWithException(
                    IllegalStateException("Unlimited-SVG session is closed", failure)
                )
            }
        }

    override fun close() {
        val native = handle.getAndSet(0)
        if (native == 0L) return
        worker.shutdown()
        UnlimitedSvgNative.close(native)
    }

    companion object {
        private const val PROTOCOL = 4

        private fun requireProtocol() {
            val protocol =
                try {
                    UnlimitedSvgNative.protocolVersion()
                } catch (failure: LinkageError) {
                    throw IllegalStateException(
                        "The native Unlimited-SVG JNI runtime is missing from this build: ${failure.message}",
                        failure,
                    )
                }
            check(protocol == PROTOCOL) {
                "Unlimited-SVG JNI protocol mismatch: expected $PROTOCOL, got $protocol"
            }
        }

        fun configureCacheDir(cacheDir: File) {
            requireProtocol()
            UnlimitedSvgNative.configureCacheDir(cacheDir.absolutePath.toByteArray(Charsets.UTF_8))
        }

        fun diagnosticsJson(): String {
            requireProtocol()
            return UnlimitedSvgNative.runtimeDiagnostics().toString(Charsets.UTF_8)
        }

        fun inspectProjectorJson(projectorFile: File): String {
            requireProtocol()
            return UnlimitedSvgNative.inspectProjector(
                projectorFile.absolutePath.toByteArray(Charsets.UTF_8)
            ).toString(Charsets.UTF_8)
        }

        fun quantizeProjectorQ8Json(
            inputFile: File,
            outputFile: File,
            threads: Int,
            callback: UnlimitedSvgQuantizeCallback?,
        ): String {
            requireProtocol()
            return UnlimitedSvgNative.quantizeProjectorQ8(
                inputFile.absolutePath.toByteArray(Charsets.UTF_8),
                outputFile.absolutePath.toByteArray(Charsets.UTF_8),
                threads,
                callback,
            ).toString(Charsets.UTF_8)
        }

        fun open(
            modelFile: File,
            projectorFile: File,
            threads: Int,
            nCtx: Int,
            computeMode: UnlimitedSvgComputeMode = UnlimitedSvgComputeMode.AUTO,
        ): UnlimitedSvgLocalSession {
            requireProtocol()
            val native =
                UnlimitedSvgNative.open(
                    modelFile.absolutePath.toByteArray(Charsets.UTF_8),
                    projectorFile.absolutePath.toByteArray(Charsets.UTF_8),
                    threads,
                    nCtx,
                    computeMode.wireId,
                )
            check(native != 0L) { "Unlimited-SVG JNI returned an invalid native handle" }
            try {
                val info = UnlimitedSvgNative.info(native).toString(Charsets.UTF_8)
                return UnlimitedSvgLocalSession(native, info)
            } catch (failure: Throwable) {
                try {
                    UnlimitedSvgNative.close(native)
                } catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }
    }
}
