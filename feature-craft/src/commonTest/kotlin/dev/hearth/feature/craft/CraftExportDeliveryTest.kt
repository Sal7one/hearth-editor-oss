package dev.hearth.feature.craft

import kotlinx.serialization.json.*
import kotlin.test.*

class CraftExportDeliveryTest {
    private val targets = videoDeliveries(1080, 1920)

    private fun settingsFor(target: VideoDelivery): JsonObject {
        val (width, height, fps) = target.size ?: VideoExportPreset(0, 0, 0)
        val review = reviewVideoExport(
            target.format,
            if (width == 0) "" else width.toString(),
            if (height == 0) "" else height.toString(),
            if (fps == 0) "" else fps.toString(),
            extras = target.options,
        )
        return assertNotNull(parseCraftParameters(assertNotNull(review.json)))
    }

    @Test fun workshopPresetsAndManualPresetsUseOneRequest() {
        assertEquals(listOf("original", "share", "full_hd", "compact", "master", "gif", "audio"), targets.map { it.id })
        targets.forEach { target ->
            assertEquals(target, videoExportSeed(target.id, targets))
            val params = settingsFor(target)
            assertEquals(JsonPrimitive(target.format), params["format"])
            assertEquals(JsonPrimitive("entire"), params["range"])
            assertFalse("path" in params)
            if (target.size != null) {
                assertEquals(JsonPrimitive(target.size.width), params["width"])
                assertEquals(JsonPrimitive(target.size.height), params["height"])
                assertEquals(target.size.fps.toDouble(), params["fps"]?.jsonPrimitive?.double)
            }
        }
        assertEquals(VideoExportPreset(720, 1280, 30), targets[1].size)
        assertEquals(VideoExportPreset(1080, 1920, 30), targets[2].size)
        assertEquals(JsonPrimitive(4_000), settingsFor(targets[3])["bitrateKbps"])
        assertEquals(JsonPrimitive("hq"), settingsFor(targets[4])["proresProfile"])
        assertEquals(JsonPrimitive(false), settingsFor(targets[5])["audio"])
        assertEquals(setOf("format", "range"), settingsFor(targets[6]).keys)
    }

    @Test fun quickExportsFitAspectAndKeepEvenDimensions() {
        assertEquals(VideoExportPreset(960, 720, 30), videoDeliveries(640, 480)[1].size)
        assertEquals(VideoExportPreset(1080, 1080, 30), videoDeliveries(750, 750)[2].size)
        assertEquals(VideoExportPreset(1280, 720, 30), videoDeliveries(0, 0)[1].size)
        assertEquals(VideoExportPreset(3840, 96, 30), videoDeliveries(16000, 400)[1].size)
    }

    @Test fun rawIdsAreLimitedToVisibleFormatsWithoutAutomaticOverrides() {
        assertEquals(12, videoExportFormats.size)
        for (format in videoExportFormats) {
            val seed = assertNotNull(videoExportSeed("format_$format", targets))
            assertEquals(format, seed.format)
            val params = settingsFor(seed)
            assertFalse("width" in params || "height" in params || "fps" in params || "preset" in params)
        }
        assertNull(videoExportSeed("format_mxf-opatom", targets))
        assertNull(videoExportSeed("format_../../file", targets))
        assertNull(videoExportSeed("save", targets))
        assertEquals("png", photoExportSeed("invalid"))
        assertEquals("jpg", photoExportSeed("jpeg"))
        assertEquals("psd", photoExportSeed("psd"))
    }

    @Test fun selectedTimeSpanUsesExactFilmCraftTicksAndCannotOverflow() {
        val clip = CraftClip("2", "Overlay", "V2", 8_467_200_000L, 16_934_400_000L, selected = true)
        val state = CraftWorkspaceState(photo = false, clips = listOf(clip), duration = 254_016_000_000L)
        val span = assertNotNull(state.exportSpan())
        val options = assertNotNull(parseCraftParameters(assertNotNull(reviewVideoExport("h264", span = span).json)))
        assertEquals(JsonPrimitive("custom"), options["range"])
        assertEquals(JsonPrimitive(clip.start), options["startTime"])
        assertEquals(JsonPrimitive(clip.start + clip.duration), options["endTime"])
        assertNull(state.copy(duration = clip.start).exportSpan())
        assertNull(state.copy(clips = listOf(clip.copy(duration = Long.MAX_VALUE))).exportSpan())
        assertNull(state.copy(clips = listOf(clip, clip)).exportSpan())
        assertNull(state.copy(clips = listOf(clip.copy(selected = false))).exportSpan())
    }

    @Test fun preflightUsesFinalOverridesAndFilmCraftLimits() {
        fun issue(extras: String, format: String = "h264") =
            reviewVideoExport(format, extras = parseCraftParameters(extras)).issue
        assertEquals(VideoExportIssue.SIZE, issue("""{"width":640}"""))
        assertEquals(VideoExportIssue.SIZE, issue("""{"width":32768,"height":8200}"""))
        assertEquals(VideoExportIssue.SIZE, issue("""{"width":"1280","height":720}"""))
        assertEquals(VideoExportIssue.EVEN, issue("""{"width":601,"height":400}"""))
        assertNull(issue("""{"width":601,"height":400}""", "gif"))
        assertEquals(VideoExportIssue.RATE, issue("""{"fps":1001}"""))
        assertEquals(VideoExportIssue.RATE, issue("""{"fps":"30/0"}"""))
        assertNull(issue("""{"fps":"30000/1001"}"""))
        assertEquals(VideoExportIssue.RATE, reviewVideoExport("h264", fps = "Infinity").issue)
        assertEquals(VideoExportIssue.MULTIPLE_FILES, issue("""{"settings":{"captionSidecar":"vtt"}}"""))
        assertEquals(VideoExportIssue.MULTIPLE_FILES, issue("""{"caption_sidecar":"srt"}"""))
        assertEquals(VideoExportIssue.FORMAT, issue("""{"settings":{"format":"png"}}"""))
        assertEquals(VideoExportIssue.FORMAT, issue("""{"audio":true}""", "gif"))
        assertEquals(VideoExportIssue.FORMAT, issue("""{"fps":30}""", "wav"))
        assertEquals(VideoExportIssue.SETTINGS, issue("""{"audio":"false"}"""))
        assertEquals(VideoExportIssue.SETTINGS, issue("""{"wait":true}"""))
        assertEquals(VideoExportIssue.SETTINGS, issue("""{"sequence":99}"""))
        assertEquals(VideoExportIssue.SETTINGS, issue("""{"path":"/tmp/export"}"""))
        assertEquals(VideoExportIssue.SETTINGS, issue("not JSON"))
        assertEquals(VideoExportIssue.TOO_LARGE, issue("""{"notes":"${"水".repeat(22000)}"}"""))
    }
}
