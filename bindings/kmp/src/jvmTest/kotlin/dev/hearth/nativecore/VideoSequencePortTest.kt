package dev.hearth.nativecore

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoSequencePortTest {
    private fun command(vararg args: String): String {
        val process = ProcessBuilder(*args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
        return output.trim()
    }

    @Test fun jniRendersVideoThenStillWithExactFrameAndSampleCounts() {
        val dir = Files.createTempDirectory("hearth-jni-sequence-").toFile()
        try {
            val video = dir.resolve("source.mp4")
            val still = dir.resolve("still.rgba")
            val output = dir.resolve("timeline.mp4")
            command("ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                "testsrc2=size=160x90:rate=30", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "2", "-c:v", "libx264", "-bf", "0", "-pix_fmt", "yuv420p", "-c:a", "aac", "-ac", "2",
                video.path)
            still.writeBytes(ByteArray(40 * 20 * 4) { if (it % 4 == 3) -1 else 64 })
            var calls = 0
            val result = JniVideoSequencePort().render(
                listOf(
                    SequenceSegment(SequenceSegmentKind.VIDEO, video.path, 500_000, 1_500_000),
                    SequenceSegment(SequenceSegmentKind.STILL_RGBA, still.path, 0, 500_000, 40, 20),
                ),
                SequenceCanvas(160, 90, 30, 1, 48_000),
                output.path,
                null,
            ) { calls++; true }
            assertTrue(result.isSuccess, result.error)
            assertTrue(calls > 1)
            assertEquals("45", command("ffprobe", "-v", "error", "-select_streams", "v:0", "-count_frames",
                "-show_entries", "stream=nb_read_frames", "-of", "default=nw=1:nk=1", output.path))
            assertEquals("72000", command("ffprobe", "-v", "error", "-select_streams", "a:0",
                "-show_entries", "stream=duration_ts", "-of", "default=nw=1:nk=1", output.path))
            val invalid = JniVideoSequencePort().render(
                listOf(SequenceSegment(SequenceSegmentKind.STILL_RGBA, still.path, 0, 500_000, 41, 20)),
                SequenceCanvas(160, 90, 30, 1, 48_000), output.path, null,
            ) { true }
            assertEquals(1, invalid.status)
        } finally {
            dir.deleteRecursively()
        }
    }
}
