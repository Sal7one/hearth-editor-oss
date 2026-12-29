package com.sal7one.heartheditor

import dev.hearth.feature.compare.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ComparisonSessionFilesTest {
    private val id = "00000000-0000-4000-8000-000000000001"

    private class Atomic : AtomicFiles {
        var fail = false

        override fun read(file: File) = if (file.isFile) file.readBytes() else null

        override fun write(file: File, bytes: ByteArray) {
            check(!fail) { "Provider test failure" }
            file.writeBytes(bytes)
        }
    }

    private inline fun fixture(block: (File, Atomic, ComparisonSessionFiles) -> Unit) {
        val root = Files.createTempDirectory("compare-test").toFile()
        try {
            val atom = Atomic()
            block(root, atom, ComparisonSessionFiles(root, id, atom))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun image(files: ComparisonSessionFiles, name: String = "Image"): ComparedImage {
        val file = files.stage("image") { it.write(byteArrayOf(1, 2, 3)) }
        return ComparedImage(file.name, name, 600, 400, "Fixture")
    }

    @Test
    fun restoredSessionRetainsCalibrationPlacementAndBothImmutableCopies() =
        fixture { root, atom, files ->
            val project =
                File(root, "projects/$id/project.json").apply {
                    parentFile.mkdirs()
                    writeText("untouched")
                }
            val a = image(files, "A")
            val b = image(files, "B")
            val session =
                ComparisonSession(
                        id,
                        a,
                        b,
                        placementB = ImagePlacement(14.0, -8.0, .5, .3),
                        layout = CompareLayout.OVERLAY,
                    )
                    .calibrate(CompareSlot.B, ImageCalibration(480.0))
            files.save(session)
            assertEquals(session, ComparisonSessionFiles(root, id, atom).read())
            assertArrayEquals(byteArrayOf(1, 2, 3), files.imageFile(b).readBytes())
            assertEquals("untouched", project.readText())
        }

    @Test
    fun failedReplacementKeepsPreviousSessionAndImagesAndReservedImport() =
        fixture { _, atom, files ->
            val original = ComparisonSession(id, image(files))
            files.save(original)
            val replacement = image(files)
            atom.fail = true
            try {
                files.save(original.replace(CompareSlot.A, replacement))
                fail("Expected failure")
            } catch (_: IllegalStateException) {}
            assertEquals(original, files.read())
            assertTrue(files.imageFile(original.imageA).isFile)
            assertTrue(files.imageFile(replacement).isFile)
            atom.fail = false
            files.save(original.replace(CompareSlot.A, replacement))
            files.discard(files.imageFile(replacement))
            assertTrue(files.imageFile(replacement).isFile)
        }

    @Test
    fun pendingImportIsNotPrunedByAnUnrelatedAutosave() = fixture { _, _, files ->
        val original = ComparisonSession(id, image(files))
        files.save(original)
        val pending = image(files)
        files.save(original.copy(line1 = 40.0))
        assertTrue(files.imageFile(pending).isFile)
        files.discard(files.imageFile(pending))
        assertEquals(original.copy(line1 = 40.0), files.read())
    }

    @Test
    fun cancellationAndOversizedImportsLeaveNoPartialCopy() = fixture { root, _, files ->
        val directory = File(root, "comparisons/$id")
        var checks = 0
        try {
            files.stage(
                "image",
                { if (++checks > 1) throw java.util.concurrent.CancellationException() },
            ) {
                it.write(byteArrayOf(1))
                it.write(byteArrayOf(2))
            }
            fail("Expected cancellation")
        } catch (_: java.util.concurrent.CancellationException) {}
        assertEquals(0, directory.listFiles()!!.size)
        val buffer = ByteArray(1024 * 1024)
        try {
            files.stage("image") { out ->
                repeat((ComparisonSessionFiles.MAX_IMAGE_BYTES / buffer.size).toInt() + 1) {
                    out.write(buffer)
                }
            }
            fail("Expected byte limit")
        } catch (_: IllegalStateException) {}
        assertEquals(0, directory.listFiles()!!.size)
    }

    @Test
    fun missingAssetOrWrongProjectDoesNotRewriteTheSession() = fixture { root, _, files ->
        val original = ComparisonSession(id, image(files))
        files.save(original)
        files.imageFile(original.imageA).delete()
        val manifest = File(root, "comparisons/$id/session.json")
        val bytes = manifest.readBytes()
        try {
            files.read()
            fail("Expected missing asset")
        } catch (_: IllegalStateException) {}
        assertArrayEquals(bytes, manifest.readBytes())
        try {
            files.save(original.copy(projectId = "00000000-0000-4000-8000-000000000002"))
            fail("Expected project mismatch")
        } catch (_: IllegalStateException) {}
        assertArrayEquals(bytes, manifest.readBytes())
    }

    @Test
    fun autosaveIsOrderedAndFailureCanBeRetriedBeforeBack() = fixture { _, atom, files ->
        val initial = ComparisonSession(id, image(files))
        files.save(initial)
        val writer = ComparisonPersistence(files)
        try {
            runBlocking {
                repeat(100) { writer.submit(initial.copy(line1 = it.toDouble())) }
                writer.flush()
                assertEquals(99.0, files.read()!!.line1, 0.0)
                atom.fail = true
                writer.submit(initial.copy(line1 = 200.0))
                try {
                    writer.flush()
                    fail("Expected save failure")
                } catch (_: IllegalStateException) {}
                assertEquals(99.0, files.read()!!.line1, 0.0)
                atom.fail = false
                writer.submit(initial.copy(line1 = 201.0))
                writer.flush()
                assertEquals(201.0, files.read()!!.line1, 0.0)
            }
        } finally {
            writer.close()
        }
    }
}
