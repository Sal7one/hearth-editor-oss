package dev.hearth.craft

import dev.hearth.craft.nativebridge.NativeGainAudition
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred

/** One engine-owned FilmCraft draft mix. No audio is played or edit applied by this object. */
class CraftGainAudition internal constructor(
    private val engine: CraftEngine,
    internal val native: NativeGainAudition,
) : Closeable {
    private val closing = AtomicBoolean(false)
    internal val disposed = CompletableDeferred<Unit>()

    internal fun requireOpen() = check(!closing.get()) { "The audio audition is closing" }

    /** Mix a bounded sequential block; the native object revalidates revision and selection. */
    suspend fun mixNext(frames: Int): CraftDraftAudioChunk {
        requireOpen()
        return engine.mixGainAudition(this, frames)
    }

    /** Idempotently request release without blocking the caller's thread. */
    override fun close() {
        if (closing.compareAndSet(false, true)) engine.releaseGainAudition(this)
    }

    /** Await actual native release outside an engine transaction. */
    suspend fun closeAndAwait() {
        engine.checkAuditionAwaitOutsideTransaction()
        close()
        disposed.await()
    }

    /** Called only under the engine gate, or by the gate's exclusive disposal callback. */
    internal fun disposeNative() {
        closing.set(true)
        try {
            native.stop()
        } finally {
            native.close()
        }
    }
}
