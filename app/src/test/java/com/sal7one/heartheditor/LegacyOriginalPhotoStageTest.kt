package com.sal7one.heartheditor

import dev.hearth.editor.core.*
import java.io.File
import java.nio.file.Files
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class LegacyOriginalPhotoStageTest {
    private val id = "11111111-1111-1111-1111-111111111111"
    // JVM fixture only; Android's real opener additionally validates the held descriptor's inode.
    private fun jvmSource(path: Path): LegacyPinnedPhotoSource {
        val original = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(original.isRegularFile)
        val channel = FileChannel.open(path, READ, NOFOLLOW_LINKS)
        return object : LegacyPinnedPhotoSource {
            override val size = original.size()
            override fun readAt(buffer: ByteArray, offset: Long): Int = channel.read(ByteBuffer.wrap(buffer), offset)
            override fun verifyPathAndIdentity() {
                val now = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                require(now.isRegularFile && now.fileKey() == original.fileKey() && now.size() == size &&
                    now.lastModifiedTime() == original.lastModifiedTime())
            }
            override fun close() { channel.close() }
        }
    }
    private suspend fun copyForTest(library: File, staging: File, reviewed: LegacyCraftSurvey.Observed,
        afterReady: () -> Unit = {}): LegacyOriginalPhotoStageResult =
        LegacyOriginalPhotoStage.copyWithGateForTest(library, staging, reviewed, LegacyWriterGate(), ::jvmSource, afterReady)

    @Test fun stagesOnlyOriginalBytesAndDoesNotChangeSourceProject() = runBlocking {
        val parent = Files.createTempDirectory("legacy-original-stage").toFile()
        try {
            val library = parent.resolve("projects").apply { mkdir() }
            val staging = parent.resolve("staging").apply { mkdir() }
            val folder = library.resolve(id).apply { mkdir() }
            val assets = folder.resolve("assets").apply { mkdir() }
            val original = assets.resolve("original").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val project = EditorProject(id = id, title = "Photo", kind = ProjectKind.PHOTO,
                assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")))
            val mirror = folder.resolve("project.json").apply { writeText(ProjectCodec.encode(project)) }
            val mirrorBefore = mirror.readBytes()
            val observation = LegacyCraftSurveyor.inspect(library, id) as LegacyCraftSurvey.Observed
            assertEquals(LegacyOriginalPhotoStageResult.SourceOwnershipUnavailable,
                LegacyOriginalPhotoStage.copy(library, staging, observation))
            assertTrue(staging.listFiles().orEmpty().isEmpty())
            val busy = LegacyWriterGate()
            busy.beginWriter().use {
                assertEquals(LegacyOriginalPhotoStageResult.SourceOwnershipUnavailable,
                    LegacyOriginalPhotoStage.copyWithGateForTest(library, staging, observation, busy, ::jvmSource))
            }
            assertTrue(staging.listFiles().orEmpty().isEmpty())
            val result = copyForTest(library, staging, observation)
            assertTrue(result is LegacyOriginalPhotoStageResult.Staged)
            val copy = result as LegacyOriginalPhotoStageResult.Staged
            assertArrayEquals(original.readBytes(), copy.photo.readBytes())
            assertArrayEquals(mirrorBefore, mirror.readBytes())
            assertEquals(4L, copy.bytes)
            assertEquals(64, copy.sha256.length)
            assertFalse(folder.resolve("document.pcraft").exists())
        } finally { parent.deleteRecursively() }
    }

    @Test fun changedMirrorOrSymlinkedAssetNeverProducesACopy() = runBlocking {
        val parent = Files.createTempDirectory("legacy-original-refusal").toFile()
        try {
            val library = parent.resolve("projects").apply { mkdir() }
            val staging = parent.resolve("staging").apply { mkdir() }
            val folder = library.resolve(id).apply { mkdir() }
            val assets = folder.resolve("assets").apply { mkdir() }
            val original = assets.resolve("original").apply { writeText("original") }
            val project = EditorProject(id = id, title = "Photo", kind = ProjectKind.PHOTO,
                assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")))
            val mirror = folder.resolve("project.json").apply { writeText(ProjectCodec.encode(project)) }
            val reviewed = LegacyCraftSurveyor.inspect(library, id) as LegacyCraftSurvey.Observed
            mirror.writeText(ProjectCodec.encode(project.copy(title = "Changed")))
            assertEquals(LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged,
                copyForTest(library, staging, reviewed))
            assertTrue(staging.listFiles().orEmpty().isEmpty())
            mirror.writeText(ProjectCodec.encode(project))
            val current = LegacyCraftSurveyor.inspect(library, id) as LegacyCraftSurvey.Observed
            Files.delete(original.toPath())
            val target = parent.resolve("outside").apply { writeText("keep") }
            Files.createSymbolicLink(original.toPath(), target.toPath())
            assertEquals(LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged,
                copyForTest(library, staging, current))
            assertEquals("keep", target.readText())
            assertTrue(staging.listFiles().orEmpty().isEmpty())
        } finally { parent.deleteRecursively() }
    }

    @Test fun editedOrUnreconciledProjectsAreNotEligible() = runBlocking {
        val parent = Files.createTempDirectory("legacy-original-unsupported").toFile()
        try {
            val library = parent.resolve("projects").apply { mkdir() }
            val staging = parent.resolve("staging").apply { mkdir() }
            val folder = library.resolve(id).apply { mkdir() }
            folder.resolve("assets").mkdir()
            val project = EditorProject(id = id, title = "Photo", kind = ProjectKind.PHOTO,
                assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")),
                photoEdits = listOf(PhotoEdit(PhotoEditKind.GRAYSCALE)))
            folder.resolve("project.json").writeText(ProjectCodec.encode(project))
            val reviewed = LegacyCraftSurveyor.inspect(library, id) as LegacyCraftSurvey.Observed
            assertEquals(LegacyOriginalPhotoStageResult.NotEligible, copyForTest(library, staging, reviewed))
            assertTrue(staging.listFiles().orEmpty().isEmpty())
        } finally { parent.deleteRecursively() }
    }

    @Test fun cancellationAfterReadyRemovesOnlyItsOwnUnclaimedStage() = runBlocking {
        val parent = Files.createTempDirectory("legacy-original-cancel").toFile()
        val ready = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val library = parent.resolve("projects").apply { mkdir() }
            val staging = parent.resolve("staging").apply { mkdir() }
            val older = staging.resolve("original-photo-older").apply { mkdir() }
            older.resolve("keep").writeText("preserve")
            val folder = library.resolve(id).apply { mkdir() }
            val assets = folder.resolve("assets").apply { mkdir() }
            val original = assets.resolve("original").apply { writeText("source") }
            val project = EditorProject(id = id, title = "Photo", kind = ProjectKind.PHOTO,
                assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")))
            folder.resolve("project.json").writeText(ProjectCodec.encode(project))
            val reviewed = LegacyCraftSurveyor.inspect(library, id) as LegacyCraftSurvey.Observed
            val gate = LegacyWriterGate()
            val job = async(Dispatchers.Default) {
                LegacyOriginalPhotoStage.copyWithGateForTest(library, staging, reviewed, gate, ::jvmSource) {
                    ready.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            assertThrows(IllegalStateException::class.java) { gate.beginWriter() }
            job.cancel()
            release.countDown()
            job.join()
            gate.beginWriter().close()
            assertEquals("source", original.readText())
            assertEquals("preserve", older.resolve("keep").readText())
            assertEquals(listOf("original-photo-older"), staging.listFiles().orEmpty().map { it.name })
        } finally {
            release.countDown()
            parent.deleteRecursively()
        }
    }

    @Test fun recoveryInventoryReportsMarkersWithoutTreatingThemAsImports() {
        val staging = Files.createTempDirectory("legacy-original-recovery").toFile()
        try {
            val incomplete = staging.resolve("original-photo-incomplete").apply { mkdir() }
            incomplete.resolve("source.partial").writeText("partial")
            val marker = staging.resolve("original-photo-ready").apply { mkdir() }
            marker.resolve("ready.json").writeText("not verified")
            val inventory = LegacyOriginalPhotoStage.inventory(staging)
            assertFalse(inventory.unreadable)
            assertFalse(inventory.truncated)
            assertEquals(LegacyOriginalStageState.INCOMPLETE_OR_UNKNOWN, inventory.incidents.single { it.directory == incomplete }.state)
            assertEquals(LegacyOriginalStageState.READY_MARKER_UNVERIFIED, inventory.incidents.single { it.directory == marker }.state)
            assertEquals("partial", incomplete.resolve("source.partial").readText())
        } finally { staging.deleteRecursively() }
    }
}
