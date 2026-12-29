package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class PhotoZipWriterTest {
    @Test
    fun streamingReleasesEachItemAndKeepsProgressOnTheCallingDispatcher() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("photo-zip-stream").toFile()
        try {
            val output = File(dir, "photos.zip")
            val scratch = File(dir, "one-photo.jpg")
            val caller = Thread.currentThread()
            val count = streamPhotoFilesToZip(output, 3) { append ->
                for (index in 1..3) {
                    assertEquals(caller, Thread.currentThread())
                    scratch.writeBytes(ByteArray(128 * 1024) { index.toByte() })
                    append("photo-$index.jpg", scratch)
                    check(scratch.delete())
                    assertFalse(output.exists())
                }
            }
            assertEquals(3, count)
            assertEquals(listOf(output), dir.listFiles().orEmpty().toList())
            ZipFile(output).use { zip ->
                for (index in 1..3) {
                    val entry = zip.getEntry("photo-$index.jpg")
                    assertArrayEquals(ByteArray(128 * 1024) { index.toByte() },
                        zip.getInputStream(entry).use { it.readBytes() })
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incompleteCancelledOrFailedProducerNeverPublishesOverPriorArchive() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("photo-zip-retry").toFile()
        try {
            val output = File(dir, "photos.zip")
            val source = File(dir, "old.png").apply { writeText("original") }
            packagePhotoFilesToZip(listOf("old.png" to source), output)
            val original = output.readBytes()
            source.writeText("replacement")
            for (failure in listOf(null, CancellationException("cancelled"), java.io.IOException("read failed"))) {
                val result = runCatching {
                    streamPhotoFilesToZip(output, 2) { append ->
                        append("first.png", source)
                        if (failure != null) throw failure
                    }
                }
                val expectedType = failure?.javaClass ?: IllegalStateException::class.java
                assertEquals(expectedType, result.exceptionOrNull()?.javaClass)
                assertArrayEquals(original, output.readBytes())
                assertFalse(dir.listFiles().orEmpty().any { it.extension == "tmp" })
            }
            streamPhotoFilesToZip(output, 1) { append -> append("retry.png", source) }
            ZipFile(output).use { zip ->
                assertArrayEquals(source.readBytes(), zip.getInputStream(zip.getEntry("retry.png")).use { it.readBytes() })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellationDuringCopyOrBeforePublishPreservesPreviousZip() {
        val dir = Files.createTempDirectory("photo-zip-cancel").toFile()
        try {
            val output = File(dir, "photos.zip")
            val source = File(dir, "image.png").apply { writeBytes(Random(42).nextBytes(256 * 1024)) }
            packagePhotoFilesToZip(listOf("original.png" to source), output)
            val original = output.readBytes()
            val entries = listOf("replacement.png" to source)
            // Cancel after the first buffer, then separately when the archive is finished.
            for (duringCopy in listOf(true, false)) {
                assertThrows(CancellationException::class.java) {
                    packagePhotoFilesToZip(entries, output) {
                        val tmp = dir.listFiles().orEmpty().singleOrNull { it.extension == "tmp" && it.length() > 0 }
                        val complete = tmp != null && runCatching { ZipFile(tmp).use { it.size() == 1 } }.getOrDefault(false)
                        if (tmp != null && duringCopy != complete) throw CancellationException()
                    }
                }
                assertArrayEquals(original, output.readBytes())
                assertFalse(dir.listFiles().orEmpty().any { it.extension == "tmp" })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun truncationDuringPackagingCannotPublishPartialPhoto() {
        val dir = Files.createTempDirectory("photo-zip-truncate").toFile()
        try {
            val output = File(dir, "layers.zip")
            val source = File(dir, "layer.png").apply { writeBytes(Random(42).nextBytes(256 * 1024)) }
            assertThrows(IllegalStateException::class.java) {
                packagePhotoFilesToZip(listOf("layer.png" to source), output) {
                    if (dir.listFiles().orEmpty().any { it.extension == "tmp" && it.length() > 0 }) {
                        source.writeBytes(byteArrayOf(1))
                    }
                }
            }
            assertEquals(listOf(source), dir.listFiles().orEmpty().toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
