package com.sal7one.heartheditor

import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftSoundtrackImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun acceptsSingleAudioTrackByContainerMetadataRegardlessOfFileName() {
        val copy = temporary.newFile("picked.mp4")
        validateCopiedSoundtrack(copy) { file ->
            assertSame(copy, file)
            listOf("audio/mp4a-latm")
        }
        assertTrue(copy.isFile)
    }

    @Test
    fun rejectsVideoAndMultistreamFilesBeforePlacement() {
        for (types in listOf(
            listOf("video/avc"),
            listOf("audio/aac", "video/avc"),
            listOf("audio/aac", "audio/aac"),
            listOf("audio/raw", null),
            listOf("audio/"),
            listOf(null),
            emptyList(),
        )) {
            val copy = temporary.newFile()
            assertThrows(IllegalArgumentException::class.java) {
                validateCopiedSoundtrack(copy) { types }
            }
            assertFalse(copy.exists())
        }
    }

    @Test
    fun failedInspectionRemovesOnlyTheFreshCopyAndKeepsTheCause() {
        val original = temporary.newFile("original.wav")
        val copy = temporary.newFile("copy.wav")
        val failure = IOException("unsupported container")
        val error = assertThrows(IllegalArgumentException::class.java) {
            validateCopiedSoundtrack(copy) { throw failure }
        }
        assertSame(failure, error.cause)
        assertFalse(copy.exists())
        assertTrue(original.isFile)
    }

    @Test
    fun cancellationPropagatesAfterRemovingTheCopy() {
        val copy = temporary.newFile()
        val cancelled = CancellationException()
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            validateCopiedSoundtrack(copy) { throw cancelled }
        })
        assertFalse(copy.exists())
    }
}
