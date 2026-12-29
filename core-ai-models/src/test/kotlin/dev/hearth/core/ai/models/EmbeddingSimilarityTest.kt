package dev.hearth.core.ai.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EmbeddingSimilarityTest {
    @Test
    fun cosineIsScaleInvariantAndCanBeNegative() {
        val a =
            FloatArray(768).apply {
                this[0] = 3f
                this[1] = 4f
            }
        val b =
            FloatArray(768).apply {
                this[0] = 6f
                this[1] = 8f
            }
        assertEquals(1.0, EmbeddingSimilarity.cosine(a, b), 1e-12)
        assertEquals(-1.0, EmbeddingSimilarity.cosine(a, b.map { -it }.toFloatArray()), 1e-12)
    }

    @Test
    fun zeroNonfiniteAndWrongDimensionsAreRefused() {
        val a = FloatArray(768).apply { this[0] = 1f }
        assertFailsWith<IllegalArgumentException> { EmbeddingSimilarity.cosine(a, FloatArray(768)) }
        assertFailsWith<IllegalArgumentException> { EmbeddingSimilarity.cosine(a, FloatArray(767)) }
        assertFailsWith<IllegalArgumentException> {
            EmbeddingSimilarity.cosine(a, a.copyOf().apply { this[1] = Float.NaN })
        }
    }

    @Test
    fun normalizeInPlaceAndBatchCosineMatchScalar() {
        val query = FloatArray(768) { i -> kotlin.math.sin((i + 1) * 0.11).toFloat() }
        val rawCandidates =
            List(6) { k ->
                FloatArray(768) { i ->
                    (kotlin.math.cos((i + 1) * (k + 1) * 0.07) * (1.2 + k * 0.4)).toFloat()
                }
            }
        val unitCandidates =
            rawCandidates.map { vec ->
                vec.copyOf().also { EmbeddingSimilarity.normalizeInPlace(it) }
            }
        val rawScores = EmbeddingSimilarity.batchCosine(query, rawCandidates, candidatesAreUnit = false)
        val unitScores = EmbeddingSimilarity.batchCosine(query, unitCandidates, candidatesAreUnit = true)

        for (k in rawCandidates.indices) {
            val expected = EmbeddingSimilarity.cosine(query, rawCandidates[k])
            assertEquals(expected, rawScores[k], 1e-5)
            assertEquals(expected, unitScores[k], 1e-5)
        }
        assertFailsWith<IllegalArgumentException> {
            EmbeddingSimilarity.normalizeInPlace(FloatArray(768))
        }
    }
}
