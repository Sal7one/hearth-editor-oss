package dev.hearth.core.ai.models

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Immutable local model input. The caller must not mutate its source until freeze returns; that
 * function copies on IO before any decision is queued. No backing byte array is exposed.
 */
internal class D3DecisionImage private constructor(private val stored: ByteArray) {
    internal fun copyBytes(): ByteArray = stored.copyOf()

    companion object {
        suspend fun freeze(source: ByteArray): D3DecisionImage = withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            job.ensureActive()
            require(source.size in 1..4 * 1024 * 1024) { "The local preview is too large" }
            val bytes = source.copyOf()
            job.ensureActive()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outMimeType in setOf("image/png", "image/jpeg") &&
                bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024 &&
                bounds.outWidth.toLong() * bounds.outHeight <= 1024L * 1024L) { "Unsupported local preview" }
            job.ensureActive()
            D3DecisionImage(bytes)
        }
    }
}
