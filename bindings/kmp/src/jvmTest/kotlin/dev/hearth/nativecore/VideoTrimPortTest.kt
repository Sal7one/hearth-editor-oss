package dev.hearth.nativecore

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoTrimPortTest {
    private fun command(vararg args: String): String {
        val process = ProcessBuilder(*args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
        return output.trim()
    }

    /** Goertzel power of [count] samples from [first]; a sine of amplitude a reads ~a*a/4. */
    private fun power(samples: FloatArray, first: Int, count: Int, frequency: Double, rate: Int): Double {
        val k = 2 * cos(2 * Math.PI * frequency / rate)
        var s1 = 0.0
        var s2 = 0.0
        for (i in first until first + count) {
            val s0 = samples[i] + k * s1 - s2
            s2 = s1
            s1 = s0
        }
        return (s1 * s1 + s2 * s2 - k * s1 * s2) / (count.toDouble() * count)
    }

    @Test fun nativeTrimIsIndependentAndPreservesDestinationOnCancelAndCallbackFailure() {
        val dir = Files.createTempDirectory("hearth-jni-trim-").toFile()
        try {
            val input = dir.resolve("source.mp4")
            val output = dir.resolve("result.mp4")
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                "testsrc2=size=160x90:rate=30", "-t", "3", "-c:v", "libx264", "-g", "60",
                "-bf", "2", "-pix_fmt", "yuv420p", input.path)
            val caller = Thread.currentThread()
            var callbacks = 0
            var previous = 0.0
            val port = JniVideoTrimPort()
            val result = port.trim(input.path, output.path, 510_000, 1_730_000) {
                assertEquals(caller, Thread.currentThread())
                assertTrue(it >= previous && it <= 0.99)
                previous = it
                callbacks++
                true
            }
            assertTrue(result.isSuccess, result.error)
            assertTrue(callbacks > 1)
            assertEquals("36", command("ffprobe", "-v", "error", "-select_streams", "v:0", "-count_frames",
                "-show_entries", "stream=nb_read_frames", "-of", "default=nw=1:nk=1", output.path))
            output.writeText("sentinel")
            val cancelled = port.trim(input.path, output.path, 510_000, 1_730_000) { it < 0.15 }
            assertEquals(4, cancelled.status)
            assertEquals("sentinel", output.readText())
            val failure = assertFailsWith<IllegalStateException> {
                port.trim(input.path, output.path, 510_000, 1_730_000) {
                    if (it >= 0.15) error("caller callback failure")
                    true
                }
            }
            assertEquals("caller callback failure", failure.message)
            assertEquals("sentinel", output.readText())
            val malformed = port.trim(input.path + '\u0000', output.path, 0, 1_000_000) { true }
            assertEquals(1, malformed.status)
            assertTrue(malformed.error.orEmpty().contains("NUL"))
            assertEquals("sentinel", output.readText())
            assertTrue(dir.listFiles()!!.none { it.name.contains(".hearth-trim-") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun nativeTrimPlacesA1ClipSampleAccuratelyThroughJni() {
        val dir = Files.createTempDirectory("hearth-jni-a1-").toFile()
        try {
            val input = dir.resolve("source.mp4")
            val clip = dir.resolve("tone.wav")
            val output = dir.resolve("result.mp4")
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                "testsrc2=size=160x90:rate=30", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "3", "-c:v", "libx264", "-g", "60", "-bf", "2", "-pix_fmt", "yuv420p", "-c:a", "aac", input.path)
            // 44.1 kHz mono forces a resample into the 48 kHz output.
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                "sine=frequency=1000:sample_rate=44100", "-t", "2", "-c:a", "pcm_s16le", clip.path)
            val clipBytes = clip.readBytes()
            val port: VideoTrimPort = JniVideoTrimPort()
            val a1 = AudioClipInput(clip.path, inUs = 200_000, outUs = 1_200_000, startUs = 700_000)
            val caller = Thread.currentThread()
            var callbacks = 0
            val result = port.trim(input.path, output.path, 500_000, 2_500_000, a1) {
                assertEquals(caller, Thread.currentThread())
                callbacks++
                true
            }
            assertTrue(result.isSuccess, result.error)
            assertTrue(callbacks > 1)
            assertEquals("aac,48000,2", command("ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_entries", "stream=codec_name,sample_rate,channels", "-of", "csv=p=0", output.path))
            assertEquals("60", command("ffprobe", "-v", "error", "-select_streams", "v:0", "-count_frames",
                "-show_entries", "stream=nb_read_frames", "-of", "default=nw=1:nk=1", output.path))
            val decoded = dir.resolve("decoded.f32")
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-i", output.path, "-vn", "-f", "f32le", decoded.path)
            val floats = ByteBuffer.wrap(decoded.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            // D = 2 s -> ceil(2.5*48000) - ceil(0.5*48000) = 96000 samples per channel, exactly.
            assertEquals(96_000 * 2, floats.remaining())
            val left = FloatArray(96_000) { floats.get(it * 2) }
            val windows = 0 until 200 // 10 ms each
            val clipWindows = windows.filter { power(left, it * 480, 480, 1000.0, 48_000) > 1e-4 }
            // Placed at 0.7 s for 1.0 s: windows 70..169, each boundary within one window.
            assertTrue(clipWindows.first() in 69..71, "1 kHz onset window ${clipWindows.first()}")
            assertTrue(clipWindows.last() in 168..170, "1 kHz end window ${clipWindows.last()}")
            assertEquals(clipWindows.last() - clipWindows.first() + 1, clipWindows.size)
            assertTrue(windows.all { power(left, it * 480, 480, 440.0, 48_000) > 1e-4 }, "440 Hz bed missing")

            // A1 aliasing the destination is rejected and the clip is untouched.
            val alias = port.trim(input.path, clip.path, 500_000, 2_500_000, AudioClipInput(clip.path, 0, 1_000_000, 0)) { true }
            assertEquals(1, alias.status)
            assertTrue(alias.error.orEmpty().contains("alias"), alias.error)
            assertTrue(clip.readBytes().contentEquals(clipBytes))
            // Invalid placement is rejected before any work.
            val late = port.trim(input.path, output.path, 500_000, 2_500_000, a1.copy(startUs = 2_000_000)) { true }
            assertEquals(1, late.status)
            // Cancelling inside the A1 render keeps the existing destination and removes stages.
            output.writeText("sentinel")
            var stoppedAt = -1.0
            val cancelled = port.trim(input.path, output.path, 500_000, 2_500_000, a1) {
                if (it >= 0.5 && stoppedAt < 0) stoppedAt = it
                it < 0.5
            }
            assertEquals(4, cancelled.status)
            assertTrue(stoppedAt >= 0.5 && stoppedAt < 0.8, "cancelled at $stoppedAt")
            assertEquals("sentinel", output.readText())
            assertTrue(dir.listFiles()!!.none { it.name.contains(".hearth-trim-") })
            // A null clip is exactly the plain trim.
            val plain = port.trim(input.path, output.path, 500_000, 2_500_000, null) { true }
            assertTrue(plain.isSuccess, plain.error)
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-i", output.path, "-vn", "-f", "f32le", decoded.path)
            val bed = ByteBuffer.wrap(decoded.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            assertEquals(96_000 * 2, bed.remaining())
            val bedLeft = FloatArray(96_000) { bed.get(it * 2) }
            assertTrue(windows.none { power(bedLeft, it * 480, 480, 1000.0, 48_000) > 1e-4 })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun portsWithoutA1SupportReportUnavailableAndKeepThePlainTrim() {
        val port = object : VideoTrimPort {
            override fun trim(input: String, output: String, inUs: Long, outUs: Long,
                              progress: MediaProgress) = NativeResult(0, Unit, null)
        }
        assertTrue(port.trim("in", "out", 0, 1, null) { true }.isSuccess)
        val unsupported = port.trim("in", "out", 0, 1, AudioClipInput("a", 0, 1, 0)) { true }
        assertEquals(2, unsupported.status)
        assertNull(unsupported.value)
    }
}
