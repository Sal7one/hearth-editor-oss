package dev.hearth.core.ai.models

import java.nio.file.Files
import kotlin.test.*
import org.junit.Test

class CandidateEmbeddingCacheTest {
    @Test fun copiesVectorsAndEvictsLeastRecentlyUsed() {
        val cache = CandidateEmbeddingCache("fixture-v1", 2)
        val source = FloatArray(768) { 1f }
        cache.put("first", source)
        source[0] = 5f
        cache.put("second", FloatArray(768) { 2f })
        val read = assertNotNull(cache.get("first"))
        assertEquals(1f, read[0])
        read[0] = 9f
        cache.put("third", FloatArray(768) { 3f })
        assertNull(cache.get("second"))
        assertEquals(1f, assertNotNull(cache.get("first"))[0])
    }

    @Test fun refusesMalformedVectors() {
        val cache = CandidateEmbeddingCache("fixture-v1")
        assertFails { cache.put("short", FloatArray(1)) }
        assertFails { cache.put("nan", FloatArray(768) { Float.NaN }) }
        assertNull(cache.get("short"))
    }

    @Test fun persistsAtomicallyToDiskAndInvalidatesOnKeyChange() {
        val dir = Files.createTempDirectory("gemma2-cache-test-").toFile()
        val file = dir.resolve("candidates.bin")
        try {
            val v1 = FloatArray(768) { i -> (i + 1) * 0.001f }
            val v2 = FloatArray(768) { i -> -(i + 1) * 0.002f }
            val writer = CandidateEmbeddingCache("sha256-a:gpu-fp16", capacity = 16, backingFile = file)
            writer.put("candidate-alpha", v1)
            writer.put("candidate-beta", v2)
            writer.persistIfDirty()
            assertTrue(file.isFile && file.length() > 6000)

            val reader = CandidateEmbeddingCache("sha256-a:gpu-fp16", capacity = 16, backingFile = file)
            assertEquals(2, reader.size)
            val loaded1 = assertNotNull(reader.getReadOnly("candidate-alpha"))
            val loaded2 = assertNotNull(reader.getReadOnly("candidate-beta"))
            assertEquals(v1[0], loaded1[0])
            assertEquals(v1[767], loaded1[767])
            assertEquals(v2[512], loaded2[512])

            // Different model/backend key must cleanly discard stale cached vectors.
            val mismatched = CandidateEmbeddingCache("sha256-b:cpu-f32", capacity = 16, backingFile = file)
            assertEquals(0, mismatched.size)
            assertNull(mismatched.getReadOnly("candidate-alpha"))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun axis(index: Int, value: Float = 1f) =
        FloatArray(EmbeddingSimilarity.DIMENSION).apply { this[index] = value }

    @Test fun warmVectorsAndRepeatedDescriptionsKeepTheirOriginalCandidatePositions() {
        val cache = CandidateEmbeddingCache("fixture")
        cache.put("one", axis(0))
        cache.put("two", axis(1, 2f)) // A finite but non-unit entry must be recomputed.
        val order = listOf("two", "one", "three", "two")
        val vectors = cache.resolve(order) { missing ->
            assertEquals(listOf("two", "three"), missing)
            listOf(axis(1, 4f), axis(2, 5f))
        }
        assertEquals(3, cache.size)
        assertTrue(vectors.all(EmbeddingSimilarity::isUnitVector))
        val scores = EmbeddingSimilarity.batchCosine(axis(1), vectors, candidatesAreUnit = true)
        assertContentEquals(doubleArrayOf(1.0, 0.0, 0.0, 1.0), scores)
        val reversed = cache.resolve(order.reversed()) { error("All descriptions are warm") }
        reversed.forEachIndexed { i, row -> assertContentEquals(vectors[order.lastIndex - i], row) }
    }

    @Test fun partialAndMalformedBatchesDoNotPoisonTheCache() {
        val cache = CandidateEmbeddingCache("fixture")
        for (batch in listOf(listOf(axis(0)), listOf(axis(0), axis(1, 0f)), listOf(axis(0), axis(1, Float.NaN)))) {
            assertFailsWith<IllegalArgumentException> { cache.resolve(listOf("first", "second")) { batch } }
            assertEquals(0, cache.size)
        }
    }

    @Test fun truncatedCorruptAndOversizedFilesNeverSeedPartialHits() {
        val dir = Files.createTempDirectory("gemma2-broken-cache-").toFile()
        try {
            val file = dir.resolve("candidates.bin")
            fun cache() = CandidateEmbeddingCache("fixture", backingFile = file)
            cache().resolve(listOf("one", "two")) { listOf(axis(0), axis(1)) }
            val original = file.readBytes()
            assertEquals(2, cache().size)
            val changed = original.clone().apply { this[128] = (this[128].toInt() xor 1).toByte() }
            for (damaged in listOf(original.copyOf(original.size - 100), changed, original + 0.toByte())) {
                file.writeBytes(damaged)
                assertEquals(0, cache().size)
            }
            cache().resolve(listOf("one")) { listOf(axis(0)) }
            assertEquals(1, cache().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
