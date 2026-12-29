package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PhotoBatchProcessorTest {
    @Test
    fun cancellingAnInterruptibleProviderStopsTheBatchAndCleansItsWorkspace() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("batch-blocked-provider").toFile()
        try {
            val output = File(dir, "photos.zip").apply { writeText("keep previous") }
            val started = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            val release = java.util.concurrent.CountDownLatch(1)
            val blocking = PhotoBatchInput("slow.jpg", openSource = {
                object : java.io.InputStream() {
                    override fun read(): Int {
                        started.complete(Unit)
                        release.await()
                        return -1
                    }
                    override fun close() { closed.complete(Unit) }
                }
            })
            var openedSecond = false
            val next = PhotoBatchInput("next.jpg", openSource = {
                openedSecond = true
                byteArrayOf().inputStream()
            })
            val job = launch { runPhotoBatchToZip(listOf(blocking, next), PhotoBatchConfig(), dir, output) }
            try {
                withTimeout(10_000) {
                    started.await()
                    job.cancelAndJoin()
                    closed.await()
                }
            } finally {
                release.countDown()
                job.cancelAndJoin()
            }
            assertTrue(job.isCancelled)
            assertFalse(openedSecond)
            assertEquals("keep previous", output.readText())
            assertEquals(listOf(output), dir.listFiles().orEmpty().toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedProvidersReportTheirInputAndAnOversizedBatchNeverOpensAStream() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("batch-unreadable").toFile()
        try {
            val output = File(dir, "photos.zip")
            var opens = 0
            val denied = PhotoBatchInput("denied.jpg", openSource = {
                opens++
                throw SecurityException("Permission lost")
            })
            val config = PhotoBatchConfig()
            val oversized = runPhotoBatchToZip(List(33) { denied }, config, dir, output)
            assertTrue(oversized.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, opens)
            val empty = PhotoBatchInput("empty.jpg", openSource = {
                opens++
                byteArrayOf().inputStream()
            })
            val report = runPhotoBatchToZip(listOf(denied, empty), config, dir, output)
            assertEquals(2, opens)
            assertTrue(report.exceptionOrNull()?.message.orEmpty().contains("denied.jpg"))
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun batchPickerRejectsStalePresetsUnsupportedFormatsAndSizes() {
        val request = CraftAction.PickPhotoBatch("webp", 1080, null)
        val config = requireNotNull(photoBatchSettings(request, emptyList()))
        assertTrue(config.stripMetadata)
        assertEquals(1080, config.maxEdgePx)
        assertEquals("webp", config.format)
        assertNull(photoBatchSettings(request.copy(recipeId = "removed"), emptyList()))
        assertNull(photoBatchSettings(request.copy(maxEdge = -1), emptyList()))
        assertNull(photoBatchSettings(request.copy(format = "mp4"), emptyList()))
        assertEquals("zip", craftExtension("batch_zip"))
    }

    @Test
    fun providerStreamIsOpenedLazilyAndBounded() = runBlocking {
        val dir = Files.createTempDirectory("batch-input").toFile()
        try {
            var opens = 0
            val input = PhotoBatchInput("../../outside.png", openSource = {
                opens++
                byteArrayOf(1, 2, 3).inputStream()
            })
            assertEquals(0, opens)
            val output = File(dir, "input.png")
            stageBatchSource(input, output, 3)
            assertArrayEquals(byteArrayOf(1, 2, 3), output.readBytes())
            assertTrue(runCatching { stageBatchSource(input, output, 2) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(2, opens)
            val empty = PhotoBatchInput("empty.png", openSource = { byteArrayOf().inputStream() })
            assertTrue(runCatching { stageBatchSource(empty, output) }.exceptionOrNull() is IllegalArgumentException)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun computeBatchResizeTargetScalesLandscapePortraitSquareAndClampsMinOnePx() {
        // Landscape
        assertEquals(2000 to 1500, computeBatchResizeTarget(4000, 3000, 2000))
        assertEquals(1080 to 720, computeBatchResizeTarget(4000, 2667, 1080))
        assertEquals(100 to 1, computeBatchResizeTarget(10_000, 1, 100))

        // Portrait
        assertEquals(1500 to 2000, computeBatchResizeTarget(3000, 4000, 2000))
        assertEquals(300 to 600, computeBatchResizeTarget(1200, 2400, 600))
        assertEquals(1 to 100, computeBatchResizeTarget(1, 10_000, 100))

        // Square
        assertEquals(1024 to 1024, computeBatchResizeTarget(2048, 2048, 1024))
        assertEquals(1 to 1, computeBatchResizeTarget(500, 500, 1))
    }

    @Test
    fun computeBatchResizeTargetReturnsNullWhenUnneededNullOrInvalid() {
        // Already smaller or exact fit
        assertNull(computeBatchResizeTarget(800, 600, 1080))
        assertNull(computeBatchResizeTarget(1080, 720, 1080))
        assertNull(computeBatchResizeTarget(720, 1080, 1080))
        assertNull(computeBatchResizeTarget(1080, 1080, 1080))

        // Disabled maxEdgePx
        assertNull(computeBatchResizeTarget(4000, 3000, null))

        // Invalid dimensions or target
        assertNull(computeBatchResizeTarget(0, 3000, 1080))
        assertNull(computeBatchResizeTarget(4000, 0, 1080))
        assertNull(computeBatchResizeTarget(-4000, 3000, 1080))
        assertNull(computeBatchResizeTarget(4000, -3000, 1080))
        assertNull(computeBatchResizeTarget(4000, 3000, 0))
        assertNull(computeBatchResizeTarget(4000, 3000, -512))
    }

    @Test
    fun buildBatchEntryNameSwapsExtensionAndPreservesUnicode() {
        val used = linkedSetOf<String>()
        assertEquals("01_IMG_001.jpg", buildBatchEntryName(1, "IMG_001.HEIC", "jpg", used))
        assertEquals("02_Logo_Icon.webp", buildBatchEntryName(2, "Logo Icon.PNG", ".WebP", used))
        assertEquals("03_صورة_العائلة.jpg", buildBatchEntryName(3, "صورة العائلة.png", "jpg", used))
        assertEquals("04_旅行_照片_2026.png", buildBatchEntryName(4, "旅行 照片 2026.jpeg", "png", used))
        assertEquals("05_archive_tar.jpg", buildBatchEntryName(5, "archive.tar.png", "jpg", used))
        assertEquals("06_no_extension.webp", buildBatchEntryName(6, "no_extension", "webp", used))
    }

    @Test
    fun buildBatchEntryNameBlocksTraversalAndControlCharacters() {
        val used = linkedSetOf<String>()
        val result =
            buildBatchEntryName(
                index = 1,
                sourceDisplayName = "../../evil/..\\etc:passwd?*\"<>|\u0000\u0007\n.png",
                extension = "../jpg",
                usedNames = used,
            )
        assertEquals("01_evil_etc_passwd.jpg", result)
        assertFalse(result.contains('/'))
        assertFalse(result.contains('\\'))
        assertFalse(result.contains(".."))
        assertFalse(result.contains('\u0000'))
        assertTrue(result.none { it.isISOControl() })
    }

    @Test
    fun buildBatchEntryNameDeduplicatesCaseInsensitivelyAndCapsLength() {
        val used = linkedSetOf<String>()
        assertEquals("01_Hero.jpg", buildBatchEntryName(1, "Hero.png", "jpg", used))
        assertEquals("01_Hero_2.jpg", buildBatchEntryName(1, "Hero.webp", "jpg", used))
        assertEquals("01_hero_3.jpg", buildBatchEntryName(1, "hero.jpeg", "jpg", used))

        assertEquals("02_Photo.png", buildBatchEntryName(2, "", "png", used))
        assertEquals("02_Photo_2.png", buildBatchEntryName(2, "   ", "png", used))
        assertEquals("02_Photo_3.png", buildBatchEntryName(2, "../..///---", "png", used))

        val longName = "Very_Long_Batch_Photo_Display_Name_Segment_".repeat(8) + ".heic"
        val capped = buildBatchEntryName(9, longName, "webp", used)
        assertTrue("Expected prefix 09_, got $capped", capped.startsWith("09_"))
        assertTrue("Expected .webp suffix, got $capped", capped.endsWith(".webp"))
        assertTrue("Expected capped length <= 64, got ${capped.length}: $capped", capped.length <= 64)
        assertFalse("Expected no trailing underscore before .webp: $capped", capped.endsWith("_.webp"))
    }

    @Test
    fun buildBatchExportOptionsJsonMatchesPhotoExportOptionsSchema() {
        // PNG with metadata preserved
        val pngKeep =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(format = "png", quality = 80, stripMetadata = false)
                )
            ).jsonObject
        assertEquals("default", pngKeep["pngCompression"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, pngKeep["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("all", pngKeep["xmp"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, pngKeep["embedIcc"]?.jsonPrimitive?.booleanOrNull)
        assertFalse("PNG must omit jpegQuality", "jpegQuality" in pngKeep)
        assertFalse("PNG must omit webpQuality", "webpQuality" in pngKeep)
        assertFalse("PNG must omit webpLossless", "webpLossless" in pngKeep)

        // PNG with privacy EXIF/XMP strip
        val pngStrip =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(format = ".PNG", stripMetadata = true)
                )
            ).jsonObject
        assertEquals(false, pngStrip["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("none", pngStrip["xmp"]?.jsonPrimitive?.contentOrNull)

        // JPEG quality clamping & metadata toggle
        val jpgLow =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(format = "jpg", quality = 0, stripMetadata = true)
                )
            ).jsonObject
        assertEquals(1, jpgLow["jpegQuality"]?.jsonPrimitive?.intOrNull)
        assertEquals("baseline", jpgLow["jpegFormat"]?.jsonPrimitive?.contentOrNull)
        assertEquals(false, jpgLow["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("none", jpgLow["xmp"]?.jsonPrimitive?.contentOrNull)
        assertFalse("JPG must omit pngCompression", "pngCompression" in jpgLow)
        assertFalse("JPG must omit webpQuality", "webpQuality" in jpgLow)

        val jpgHigh =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(format = "jpeg", quality = 150, stripMetadata = false)
                )
            ).jsonObject
        assertEquals(100, jpgHigh["jpegQuality"]?.jsonPrimitive?.intOrNull)
        assertEquals(true, jpgHigh["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("all", jpgHigh["xmp"]?.jsonPrimitive?.contentOrNull)

        // WebP lossy includes webpQuality
        val webpLossy =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(
                        format = "webp",
                        quality = 84,
                        webpLossless = false,
                        stripMetadata = false,
                    )
                )
            ).jsonObject
        assertEquals(false, webpLossy["webpLossless"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(84, webpLossy["webpQuality"]?.jsonPrimitive?.intOrNull)
        assertEquals(true, webpLossy["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("all", webpLossy["xmp"]?.jsonPrimitive?.contentOrNull)

        // WebP lossless MUST omit webpQuality per photo_export_options.rs
        val webpLossless =
            Json.parseToJsonElement(
                buildBatchExportOptionsJson(
                    PhotoBatchConfig(
                        format = "webp",
                        quality = 90,
                        webpLossless = true,
                        stripMetadata = true,
                    )
                )
            ).jsonObject
        assertEquals(true, webpLossless["webpLossless"]?.jsonPrimitive?.booleanOrNull)
        assertFalse("Lossless WebP must omit webpQuality", "webpQuality" in webpLossless)
        assertEquals(false, webpLossless["embedMetadata"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("none", webpLossless["xmp"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun packageBatchFilesToZipWritesExactEntriesAndOverwritesAtomically() {
        val tempRoot = Files.createTempDirectory("hearth-batch-zip-test").toFile()
        try {
            val file1 = File(tempRoot, "a.jpg")
            val file2 = File(tempRoot, "b.jpg")
            val bytes1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            val bytes2 = byteArrayOf(0x52, 0x49, 0x46, 0x46, 9, 8, 7, 6, 5)
            file1.writeBytes(bytes1)
            file2.writeBytes(bytes2)

            val outputZip = File(tempRoot, "nested/export/batch.zip")
            val count =
                packagePhotoFilesToZip(
                    entries = listOf("01_Sunset.jpg" to file1, "02_صورة.webp" to file2),
                    outputZip = outputZip,
                )

            assertEquals(2, count)
            assertTrue(outputZip.isFile)
            val lingeringTmp =
                outputZip.parentFile?.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue("Expected no leftover .tmp files, found $lingeringTmp", lingeringTmp.isEmpty())

            ZipFile(outputZip).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("01_Sunset.jpg", "02_صورة.webp"), names)
                assertArrayEquals(bytes1, zip.getInputStream(zip.getEntry("01_Sunset.jpg")).readBytes())
                assertArrayEquals(bytes2, zip.getInputStream(zip.getEntry("02_صورة.webp")).readBytes())
            }

            // Overwriting existing ZIP replaces atomically with new contents.
            val replacedCount = packagePhotoFilesToZip(listOf("01_Updated.webp" to file2), outputZip)
            assertEquals(1, replacedCount)
            ZipFile(outputZip).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("01_Updated.webp"), names)
                assertArrayEquals(bytes2, zip.getInputStream(zip.getEntry("01_Updated.webp")).readBytes())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun packageBatchFilesToZipRejectsEmptyMissingUnsafeAndDuplicateInputs() {
        val tempRoot = Files.createTempDirectory("hearth-batch-zip-err-test").toFile()
        try {
            val outputZip = File(tempRoot, "batch.zip")

            try {
                packagePhotoFilesToZip(emptyList(), outputZip)
                fail("Expected empty list to throw IllegalArgumentException")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
            assertFalse(outputZip.exists())

            val missingFile = File(tempRoot, "missing.jpg")
            val emptyFile = File(tempRoot, "empty.jpg").apply { writeBytes(ByteArray(0)) }
            try {
                packagePhotoFilesToZip(
                    listOf("01_Missing.jpg" to missingFile, "02_Empty.jpg" to emptyFile),
                    outputZip,
                )
                fail("Expected missing/empty files to throw IllegalStateException")
            } catch (_: IllegalStateException) {
                // Expected.
            }
            assertFalse(outputZip.exists())

            val validFile = File(tempRoot, "ok.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            for (unsafeName in listOf("../evil.jpg", "dir/photo.jpg", "dir\\photo.jpg", "bad\u0000.jpg", "bad\n.jpg", "bad.jpg\n")) {
                try {
                    packagePhotoFilesToZip(listOf(unsafeName to validFile), outputZip)
                    fail("Expected unsafe entry name '$unsafeName' to fail")
                } catch (_: IllegalArgumentException) {
                    // Expected.
                }
            }

            try {
                packagePhotoFilesToZip(
                    listOf("01_Dup.jpg" to validFile, "01_dup.jpg" to validFile),
                    outputZip,
                )
                fail("Expected case-insensitive duplicate entry names to fail")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }

            assertFalse(outputZip.exists())
            val lingeringTmp = tempRoot.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue("Expected no leftover .tmp files, found $lingeringTmp", lingeringTmp.isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun parseBatchDocumentMetricsReadsValidSnapshotAndRejectsMalformedJson() {
        val parsed = parseBatchDocumentMetrics("""{"width":4000,"height":3000,"revision":7,"mode":"Rgb"}""")
        assertEquals(BatchDocumentMetrics(width = 4000, height = 3000, revision = 7uL), parsed)

        assertNull(parseBatchDocumentMetrics("""{"width":0,"height":3000,"revision":1}"""))
        assertNull(parseBatchDocumentMetrics("""{"width":"4000","height":3000,"revision":1}"""))
        assertNull(parseBatchDocumentMetrics("""{"width":4000,"height":3000}"""))
        assertNull(parseBatchDocumentMetrics("not json"))
    }
}
