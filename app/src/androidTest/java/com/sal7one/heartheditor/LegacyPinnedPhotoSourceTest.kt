package com.sal7one.heartheditor

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Source fixture only; it does not enable migration. */
@RunWith(AndroidJUnit4::class)
class LegacyPinnedPhotoSourceTest {
    @Test fun replacementDoesNotChangeHeldSourceAndIsRejected() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "legacy-photo-fd-").toFile()
        try {
            val original = root.resolve("original").apply { writeText("source") }
            openLegacyPinnedPhotoSource(original.toPath()).use { pinned ->
                val moved = root.resolve("moved")
                assertTrue(original.renameTo(moved))
                original.writeText("other!")
                val bytes = ByteArray(6)
                assertEquals(6, pinned.readAt(bytes, 0))
                assertEquals("source", bytes.toString(Charsets.UTF_8))
                assertTrue(runCatching { pinned.verifyPathAndIdentity() }.isFailure)
                assertEquals("other!", original.readText())
                assertEquals("source", moved.readText())
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun finalSymlinkIsRejected() {
        val root = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.toPath(), "legacy-photo-link-").toFile()
        try {
            val target = root.resolve("target").apply { writeText("source") }
            val link = root.resolve("link")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertTrue(runCatching { openLegacyPinnedPhotoSource(link.toPath()).close() }.isFailure)
            assertEquals("source", target.readText())
        } finally { root.deleteRecursively() }
    }
}
