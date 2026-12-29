package com.sal7one.heartheditor

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import org.junit.Assert.*
import org.junit.Test

class CraftAssistantPreviewFilesTest {
    @Test fun cleanupKeepsLockedAndUnknownFilesAndRemovesOnlyAbandonedOwnedPreview() {
        val cache = Files.createTempDirectory("assistant-preview").toFile()
        try {
            val directory = cache.resolve("craft-assistant-previews").apply { mkdir() }
            val abandoned = "preview-11111111-1111-1111-1111-111111111111"
            directory.resolve("$abandoned.lock").writeText("hearth-assistant-preview-v1\n")
            directory.resolve("$abandoned.png").writeText("private")
            val live = "preview-22222222-2222-2222-2222-222222222222"
            val liveMarker = directory.resolve("$live.lock")
            val liveImage = directory.resolve("$live.png").apply { writeText("live") }
            val unknown = directory.resolve("vacation.png").apply { writeText("keep") }
            val unknownMarker = directory.resolve("preview-33333333-3333-3333-3333-333333333333.lock").apply { writeText("not-ours") }
            val unknownImage = directory.resolve("preview-33333333-3333-3333-3333-333333333333.png").apply { writeText("keep-pair") }
            val symlinkMarker = directory.resolve("preview-44444444-4444-4444-4444-444444444444.lock").apply { writeText("hearth-assistant-preview-v1\n") }
            val symlinkImage = directory.resolve("preview-44444444-4444-4444-4444-444444444444.png")
            Files.createSymbolicLink(symlinkImage.toPath(), unknown.toPath())
            FileChannel.open(liveMarker.toPath(), CREATE_NEW, WRITE).use { channel ->
                channel.lock().use {
                    CraftAssistantPreviewFiles.create(cache).use { lease ->
                        assertFalse(directory.resolve("$abandoned.png").exists())
                        assertFalse(directory.resolve("$abandoned.lock").exists())
                        assertEquals("live", liveImage.readText())
                        assertEquals("keep", unknown.readText())
                        assertEquals("not-ours", unknownMarker.readText())
                        assertEquals("keep-pair", unknownImage.readText())
                        assertTrue(symlinkMarker.exists())
                        assertTrue(Files.isSymbolicLink(symlinkImage.toPath()))
                        assertTrue(lease.file.exists())
                    }
                }
            }
        } finally { cache.deleteRecursively() }
    }
}
