package com.sal7one.heartheditor

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedMediaCopyTest {
    @Test
    fun exactLimitCopiesAllBytesAndReportsProgress() {
        val bytes = ByteArray(17) { it.toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val copied =
            copyBoundedMedia(
                ByteArrayInputStream(bytes),
                output,
                maxBytes = bytes.size.toLong(),
                checkSpace = {},
                progress = progress::add,
            )
        assertEquals(17L, copied)
        assertEquals(listOf(17L), progress)
        assertArrayEquals(bytes, output.toByteArray())
    }

    @Test
    fun observedBytesOverLimitAreRejectedBeforeWrite() {
        val output = ByteArrayOutputStream()
        assertThrows(IllegalStateException::class.java) {
            copyBoundedMedia(
                ByteArrayInputStream(ByteArray(9)),
                output,
                maxBytes = 8,
                checkSpace = {},
            )
        }
        assertEquals(0, output.size())
    }

    @Test
    fun repeatedZeroReadsFailInsteadOfSpinning() {
        var reads = 0
        val stalled =
            object : InputStream() {
                override fun read(): Int = 0

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    reads++
                    return 0
                }
            }
        assertThrows(IOException::class.java) {
            copyBoundedMedia(stalled, ByteArrayOutputStream(), maxBytes = 8, checkSpace = {})
        }
        assertEquals(16, reads)
    }

    @Test
    fun progressCancellationStopsCopyAtTheFirstChunk() {
        val output = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            copyBoundedMedia(
                ByteArrayInputStream(ByteArray(600_000)),
                output,
                maxBytes = 1_000_000,
                checkSpace = {},
                progress = { throw CancellationException("Fixture canceled") },
            )
        }
        assertEquals(256 * 1024, output.size())
    }
}
