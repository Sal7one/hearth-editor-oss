package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftLayer
import dev.hearth.feature.craft.selectExportableLayers
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CraftLayerZipExporterTest {
    @Test
    fun sanitizeLayerExportFilenameHandlesStandardUnicodeAndSuffixes() {
        val used = linkedSetOf<String>()
        assertEquals("01_Logo_Icon.png", sanitizeLayerExportFilename(1, "Logo Icon", used))
        assertEquals("02_شعار_المتجر.png", sanitizeLayerExportFilename(2, "شعار المتجر", used))
        assertEquals("03_标志_图层_1.png", sanitizeLayerExportFilename(3, "标志 / 图层 1", used))
        assertEquals("04_Foreground.png", sanitizeLayerExportFilename(4, "Foreground.PNG", used))
    }

    @Test
    fun sanitizeLayerExportFilenameBlocksPathTraversalAndSpecialChars() {
        val used = linkedSetOf<String>()
        val result = sanitizeLayerExportFilename(1, "../../evil/..\\etc:passwd?*\"<>|\u0000", used)
        assertEquals("01_evil_etc_passwd.png", result)
        assertFalse(result.contains('/'))
        assertFalse(result.contains('\\'))
        assertFalse(result.contains(".."))
        assertFalse(result.contains('\u0000'))
    }

    @Test
    fun sanitizeLayerExportFilenameDeduplicatesEmptyAndLongNames() {
        val used = linkedSetOf<String>()
        assertEquals("01_Hero.png", sanitizeLayerExportFilename(1, "Hero", used))
        assertEquals("01_Hero_2.png", sanitizeLayerExportFilename(1, "Hero", used))
        assertEquals("01_hero_3.png", sanitizeLayerExportFilename(1, "hero", used))

        assertEquals("02_Layer.png", sanitizeLayerExportFilename(2, "", used))
        assertEquals("02_Layer_2.png", sanitizeLayerExportFilename(2, "   ", used))
        assertEquals("02_Layer_3.png", sanitizeLayerExportFilename(2, "../..///---", used))

        val longName = "Layer_Name_With_Very_Long_Segment_".repeat(10)
        val capped = sanitizeLayerExportFilename(9, longName, used)
        assertTrue("Expected prefix 09_, got $capped", capped.startsWith("09_"))
        assertTrue("Expected .png suffix, got $capped", capped.endsWith(".png"))
        assertTrue("Expected capped length <= 64, got ${capped.length}: $capped", capped.length <= 64)
        assertFalse("Expected no trailing underscore before .png: $capped", capped.endsWith("_.png"))
    }

    @Test
    fun packagePngFilesToZipWritesValidArchiveAndCleansTempFiles() {
        val tempRoot = Files.createTempDirectory("hearth-layer-zip-test").toFile()
        try {
            val png1 = File(tempRoot, "src1.png")
            val png2 = File(tempRoot, "src2.png")
            val bytes1 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            val bytes2 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 9, 8, 7, 6, 5)
            png1.writeBytes(bytes1)
            png2.writeBytes(bytes2)

            val outputZip = File(tempRoot, "out/layers.zip")
            val count =
                packagePhotoFilesToZip(
                    entries = listOf("01_Logo_Icon.png" to png1, "02_شعار.png" to png2),
                    outputZip = outputZip,
                )

            assertEquals(2, count)
            assertTrue(outputZip.isFile)
            val lingeringTmp =
                outputZip.parentFile?.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue("Expected no leftover .tmp files, found $lingeringTmp", lingeringTmp.isEmpty())

            ZipFile(outputZip).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("01_Logo_Icon.png", "02_شعار.png"), names)
                assertArrayEquals(bytes1, zip.getInputStream(zip.getEntry("01_Logo_Icon.png")).readBytes())
                assertArrayEquals(bytes2, zip.getInputStream(zip.getEntry("02_شعار.png")).readBytes())
            }

            // A missing sibling must not replace the prior archive with a partial result.
            val previous = outputZip.readBytes()
            try {
                packagePhotoFilesToZip(listOf("ok.png" to png2, "absent.png" to File(tempRoot, "missing")), outputZip)
                fail("Expected incomplete layer set to fail")
            } catch (_: IllegalStateException) {
                assertArrayEquals(previous, outputZip.readBytes())
            }
            // Re-packaging onto an existing outputZip replaces atomically.
            val replacedCount = packagePhotoFilesToZip(listOf("01_Only.png" to png2), outputZip)
            assertEquals(1, replacedCount)
            ZipFile(outputZip).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals(listOf("01_Only.png"), names)
                assertArrayEquals(bytes2, zip.getInputStream(zip.getEntry("01_Only.png")).readBytes())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun packagePngFilesToZipRejectsEmptyMissingAndUnsafeInputsCleanly() {
        val tempRoot = Files.createTempDirectory("hearth-layer-zip-err-test").toFile()
        try {
            val outputZip = File(tempRoot, "layers.zip")
            try {
                packagePhotoFilesToZip(emptyList(), outputZip)
                fail("Expected empty entries list to fail")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
            assertFalse(outputZip.exists())

            val missingFile = File(tempRoot, "does-not-exist.png")
            val emptyFile = File(tempRoot, "empty.png").apply { writeBytes(ByteArray(0)) }
            try {
                packagePhotoFilesToZip(listOf("01_Missing.png" to missingFile, "02_Empty.png" to emptyFile), outputZip)
                fail("Expected missing/empty source files to fail")
            } catch (_: IllegalStateException) {
                // Expected.
            }
            assertFalse(outputZip.exists())

            val validFile = File(tempRoot, "ok.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            try {
                packagePhotoFilesToZip(listOf("../evil.png" to validFile), outputZip)
                fail("Expected traversal entry name to fail")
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
    fun layerSelectionRequiresExplicitOptInForHiddenArtwork() {
        val layers =
            listOf(
                CraftLayer(id = "1", name = "UI Group", type = "Group", depth = 0, visible = true),
                CraftLayer(id = "2", name = "Title", type = "Type", depth = 1, visible = true),
                CraftLayer(id = "3", name = "Hidden Group", type = "Group", depth = 0, visible = false),
                CraftLayer(id = "4", name = "Nested Hidden", type = "Pixel", depth = 1, visible = true),
                CraftLayer(id = "5", name = "Original BG", type = "Pixel", depth = 0, visible = false),
                CraftLayer(id = "non-numeric", name = "Synthetic", type = "Pixel", depth = 0, visible = true),
            )

        assertEquals(listOf("2"), selectExportableLayers(layers, visibleOnly = true).map { it.id })
        assertEquals(listOf("2", "4", "5"), selectExportableLayers(layers, visibleOnly = false).map { it.id })

        val allHidden =
            listOf(
                CraftLayer(id = "10", name = "Group", type = "Group", depth = 0, visible = false),
                CraftLayer(id = "11", name = "Layer A", type = "Pixel", depth = 1, visible = false),
                CraftLayer(id = "12", name = "Layer B", type = "Pixel", depth = 0, visible = false),
            )
        assertTrue(selectExportableLayers(allHidden, visibleOnly = true).isEmpty())
        assertEquals(listOf("11", "12"), selectExportableLayers(allHidden, visibleOnly = false).map { it.id })
        val adjustment = CraftLayer(id = "13", name = "Grade", type = "Adjustment")
        assertTrue(selectExportableLayers(listOf(adjustment), visibleOnly = false).isEmpty())
    }
}
