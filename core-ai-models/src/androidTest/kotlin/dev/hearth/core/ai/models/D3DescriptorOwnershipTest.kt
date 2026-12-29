package dev.hearth.core.ai.models

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

/** On-device fixtures only; these do not load the model or claim inference parity. */
@RunWith(AndroidJUnit4::class)
class D3DescriptorOwnershipTest {
    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun renamedPathStillLoadsVerifiedOpenInodeAndMutationIsDetected() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "d3-fd-").toFile()
        try {
            val file = File(root, "model")
            val original = "verified fixture".toByteArray()
            file.writeBytes(original)
            openD3Descriptor(file.absolutePath).use { descriptor ->
                verifyD3Descriptor(descriptor, original.size.toLong(), sha(original)) { false }
                val moved = File(root, "moved")
                assertTrue(file.renameTo(moved))
                file.writeText("replacement bytes")
                assertEquals("verified fixture", File("/proc/self/fd/${descriptor.fd}").readText())
                verifyD3Descriptor(descriptor, original.size.toLong(), sha(original)) { false }
                moved.writeBytes("modified fixture".toByteArray())
                assertThrows(IllegalArgumentException::class.java) {
                    verifyD3Descriptor(descriptor, original.size.toLong(), sha(original)) { false }
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun finalSymlinkIsRejected() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "d3-fd-link-").toFile()
        try {
            val target = File(root, "target").apply { writeText("fixture") }
            val link = File(root, "link")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertThrows(Exception::class.java) { openD3Descriptor(link.absolutePath).close() }
        } finally { root.deleteRecursively() }
    }

    @Test fun childResolutionRemainsAnchoredToRenamedDirectory() {
        val parent = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "d3-fd-dir-").toFile()
        try {
            val originalDir = File(parent, "bundle").apply { mkdir() }
            File(originalDir, "model").writeText("original")
            openD3Descriptor(originalDir.absolutePath, directory = true).use { directory ->
                assertTrue(originalDir.renameTo(File(parent, "moved")))
                assertTrue(originalDir.mkdir())
                File(originalDir, "model").writeText("replacement")
                openD3Descriptor("/proc/self/fd/${directory.fd}/model").use { file ->
                    assertEquals("original", File("/proc/self/fd/${file.fd}").readText())
                }
            }
        } finally { parent.deleteRecursively() }
    }

    @Test fun videoPositionalDigestFollowsHeldInodeAndPreservesOffset() = runBlocking {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "d3-video-fd-").toFile()
        try {
            val file = File(root, "video").apply { writeText("first video") }
            openD3Descriptor(file.absolutePath).use { descriptor ->
                val fd = descriptor.fileDescriptor
                Os.lseek(fd, 3, OsConstants.SEEK_SET)
                val original = D3LocalVideoSampler.sourceDigest(fd, file.length())
                assertEquals(3L, Os.lseek(fd, 0, OsConstants.SEEK_CUR))
                val moved = File(root, "moved")
                assertTrue(file.renameTo(moved))
                file.writeText("replacement")
                assertTrue(original.contentEquals(D3LocalVideoSampler.sourceDigest(fd, moved.length())))
                moved.writeText("other video") // Same length: an in-place writer is still detectable after it finishes.
                assertTrue(!original.contentEquals(D3LocalVideoSampler.sourceDigest(fd, moved.length())))
            }
        } finally { root.deleteRecursively() }
    }
}
