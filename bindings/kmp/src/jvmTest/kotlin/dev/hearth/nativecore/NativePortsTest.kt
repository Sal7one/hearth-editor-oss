package dev.hearth.nativecore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import java.nio.file.Files

class NativePortsTest {
    @Test fun speechPluginRoundTrip() {
        val backend = BackendDescriptor(
            checkNotNull(System.getProperty("hearth.native.fixture.path")),
            "hearth_fixture_asr_v2",
        )
        val port = JniSpeechPort()
        val descriptor = port.describe(backend)
        assertTrue(descriptor.isSuccess, descriptor.error)
        assertTrue(descriptor.value.orEmpty().contains("fixture.asr"))
        val open = port.open(backend, "{}")
        assertTrue(open.isSuccess, open.error)
        val session = assertNotNull(open.value)
        val first = session.push(FloatArray(800), 0)
        assertTrue(first.isSuccess, first.error)
        assertTrue(first.value.orEmpty().contains("\\u0645\\u0631\\u062d\\u0628\\u0627"))
        val discontinuity = session.push(FloatArray(800), 0)
        assertFalse(discontinuity.isSuccess)
        assertTrue(discontinuity.error.orEmpty().contains("discontinuous"))
        val pending = session.poll()
        assertTrue(pending.isSuccess, pending.error)
        assertTrue(pending.value.orEmpty().contains("\"mayHaveMore\":false"))
        val finished = session.finish()
        assertTrue(finished.isSuccess, finished.error)
        assertTrue(session.reset().isSuccess)
        val pcm16 = session.pushPcm16(ShortArray(800), 0)
        assertTrue(pcm16.isSuccess, pcm16.error)
        assertEquals(0, session.interrupt())
        assertEquals(0, session.close())
    }

    @Test fun mediaErrorsRemainVisible() {
        val media = JniMediaPort()
        val result = media.probe("/missing/hearth-native-test.mp4")
        assertFalse(result.isSuccess)
        assertTrue(result.error.orEmpty().isNotBlank())
        assertTrue(result.value.orEmpty().contains("\"ok\":false"))
        val invalidEdit = media.run("{")
        assertFalse(invalidEdit.isSuccess)
        assertTrue(invalidEdit.error.orEmpty().isNotBlank())
        val missingAudio = media.extractAudio("/missing/hearth-native-test.mp4",
            "/tmp/hearth-native-test.m4a", "m4a")
        assertFalse(missingAudio.isSuccess)
        assertTrue(missingAudio.error.orEmpty().isNotBlank())
    }

    @Test fun mediaProgressCancelsWithoutReplacingDestination() {
        val dir = Files.createTempDirectory("hearth-jni-media-")
        val source = dir.resolve("source.m4a")
        val output = dir.resolve("output.m4a")
        try {
            val ffmpeg = ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                "-t", "2", "-c:a", "aac", source.toString())
                .redirectErrorStream(true).start()
            val log = ffmpeg.inputStream.bufferedReader().readText()
            assertEquals(0, ffmpeg.waitFor(), log)
            Files.writeString(output, "previous output")
            val media = JniMediaPort()
            var calls = 0
            val cancelled = media.extractAudio(source.toString(), output.toString(), "m4a",
                0, 0, MediaProgress { fraction ->
                    assertTrue(fraction in 0.0..1.0)
                    calls++
                    false
                })
            assertEquals(4, cancelled.status)
            assertTrue(calls > 0)
            assertTrue(cancelled.error.orEmpty().contains("cancelled", ignoreCase = true))
            assertEquals("previous output", Files.readString(output))
            val completed = media.extractAudio(source.toString(), output.toString(), "m4a",
                0, 0, MediaProgress { true })
            assertTrue(completed.isSuccess, completed.error)
            assertTrue(Files.size(output) > 1024)
        } finally {
            Files.deleteIfExists(output)
            Files.deleteIfExists(source)
            Files.deleteIfExists(dir)
        }
    }

    @Test fun translationPreservesSourceRevisionAndProviderError() {
        val backend = BackendDescriptor(
            checkNotNull(System.getProperty("hearth.native.text.fixture.path")),
            "hearth_fixture_text_v1",
        )
        val port = JniTranslationPort()
        val descriptor = port.describe(backend)
        assertTrue(descriptor.isSuccess, descriptor.error)
        assertTrue(descriptor.value.orEmpty().contains("fixture.russian-arabic"))
        val opened = port.open(backend, "{}")
        assertTrue(opened.isSuccess, opened.error)
        val session = assertNotNull(opened.value)
        val result = session.translate("privet", "ru", "ar", 42, 3)
        assertTrue(result.isSuccess, result.error)
        assertTrue(result.value.orEmpty().contains("\"sourceRevision\":3"))
        assertTrue(result.value.orEmpty().contains("\\u0645\\u0631\\u062d\\u0628\\u0627"))
        val unsupported = session.translate("privet", "ru", "en", 42, 4)
        assertFalse(unsupported.isSuccess)
        assertEquals("Fixture only supports Russian to Arabic", unsupported.error)
        assertEquals(0, session.interrupt())
        assertEquals(0, session.close())
    }
}
