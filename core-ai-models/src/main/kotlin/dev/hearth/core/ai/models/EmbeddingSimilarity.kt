package dev.hearth.core.ai.models

import kotlin.math.sqrt

/**
 * Native ARM64 NEON SIMD vector kernels inside `libhearth_d3.so` (`embedding_jni.cpp`),
 * with automatic pure-Kotlin fallback on host JVM tests where the Android `.so` is absent.
 */
internal object HearthEmbeddingNative {
    private val loaded: Boolean =
        runCatching {
            System.loadLibrary("hearth_d3")
            // Earlier runtime bundles may contain D3 without the embedding JNI exports.
            recommendedPerfThreads()
            true
        }.getOrDefault(false)

    val isAvailable: Boolean get() = loaded

    fun perfThreadsOrDefault(): Int {
        if (!loaded) return (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        return runCatching { recommendedPerfThreads().coerceIn(2, 8) }
            .getOrDefault((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6))
    }

    external fun recommendedPerfThreads(): Int
    external fun cosine(first: FloatArray, second: FloatArray): Double
    external fun normalizeInPlace(vector: FloatArray): Boolean
    external fun batchCosine(
        query: FloatArray,
        flatMatrix: FloatArray,
        count: Int,
        dim: Int,
        rowsAreUnit: Boolean,
    ): DoubleArray
}

/** Cosine is semantic similarity, not a probability or an execution permission. */
object EmbeddingSimilarity {
    const val DIMENSION = 768

    fun cosine(first: FloatArray, second: FloatArray): Double {
        require(first.size == DIMENSION && second.size == DIMENSION) {
            "Expected two 768-dimensional embeddings"
        }
        if (HearthEmbeddingNative.isAvailable) {
            return HearthEmbeddingNative.cosine(first, second)
        }
        var dot = 0.0
        var firstNorm = 0.0
        var secondNorm = 0.0
        for (index in first.indices) {
            val a = first[index].toDouble()
            val b = second[index].toDouble()
            require(a.isFinite() && b.isFinite()) { "Embedding contains nonfinite values" }
            dot += a * b
            firstNorm += a * a
            secondNorm += b * b
        }
        require(firstNorm > 0.0 && secondNorm > 0.0) { "Embedding has zero norm" }
        return (dot / sqrt(firstNorm * secondNorm)).coerceIn(-1.0, 1.0)
    }

    /** L2-normalizes a 768-dim embedding in-place using ARM64 NEON when available. */
    fun normalizeInPlace(vector: FloatArray) {
        require(vector.size == DIMENSION) { "Expected a 768-dimensional embedding" }
        if (HearthEmbeddingNative.isAvailable) {
            require(HearthEmbeddingNative.normalizeInPlace(vector)) {
                "Embedding is nonfinite or has zero norm"
            }
            return
        }
        var normSq = 0.0
        for (i in vector.indices) {
            val v = vector[i].toDouble()
            require(v.isFinite()) { "Embedding contains nonfinite values" }
            normSq += v * v
        }
        require(normSq > 0.0 && normSq.isFinite()) { "Embedding has zero norm" }
        val inv = (1.0 / sqrt(normSq)).toFloat()
        require(inv.isFinite()) { "Embedding scale is out of range" }
        for (i in vector.indices) {
            vector[i] *= inv
        }
    }

    /** The optimized dot-product path must never treat arbitrary cache data as normalized. */
    internal fun isUnitVector(vector: FloatArray): Boolean {
        if (vector.size != DIMENSION) return false
        var sum = 0.0
        for (value in vector) sum += value.toDouble() * value
        return sum in 0.9999..1.0001
    }

    /**
     * Scores one query embedding against a list of candidate embeddings in a single cache-hot
     * ARM64 NEON SIMD pass (when available) or zero-boxing Kotlin sweep on host JVM.
     */
    fun batchCosine(
        query: FloatArray,
        candidates: List<FloatArray>,
        candidatesAreUnit: Boolean = false,
    ): DoubleArray {
        require(query.size == DIMENSION) { "Expected a 768-dimensional query embedding" }
        if (candidates.isEmpty()) return DoubleArray(0)
        for (vec in candidates) {
            require(vec.size == DIMENSION) { "Expected 768-dimensional candidate embeddings" }
        }
        if (HearthEmbeddingNative.isAvailable) {
            val flat = FloatArray(candidates.size * DIMENSION)
            for (i in candidates.indices) {
                System.arraycopy(candidates[i], 0, flat, i * DIMENSION, DIMENSION)
            }
            return HearthEmbeddingNative.batchCosine(
                query,
                flat,
                candidates.size,
                DIMENSION,
                candidatesAreUnit,
            )
        }
        val out = DoubleArray(candidates.size)
        for (i in candidates.indices) {
            out[i] = cosine(query, candidates[i])
        }
        return out
    }
}
