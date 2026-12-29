package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CraftVideoExportPresetsTest {
    @Test fun orientationChangesOrderWithoutHidingAFormat() {
        val landscape = videoExportPresets(1280, 720)
        val portrait = videoExportPresets(720, 1280)
        val square = videoExportPresets(640, 640)
        assertEquals(VideoExportPreset(1920, 1080, 30), landscape.first())
        assertEquals(VideoExportPreset(1080, 1920, 30), portrait.first())
        assertEquals(VideoExportPreset(1080, 1080, 30), square.first())
        assertEquals(landscape, videoExportPresets(0, 0))
        assertEquals(landscape.toSet(), portrait.toSet())
        assertEquals(landscape.toSet(), square.toSet())
        assertEquals(9, landscape.distinct().size)
        assertTrue(VideoExportPreset(2160, 3840, 30) in portrait)
        assertTrue(VideoExportPreset(1080, 1920, 60) in portrait)
    }

    @Test fun explicitPresetKeepsUnrelatedAdvancedOptions() {
        val options = parseCraftParameters("""{"width":640,"height":360,"fps":60,"preset":"old","codec":"h264"}""")!!
        assertEquals(parseCraftParameters("""{"codec":"h264"}"""), options.withoutVideoPresetOverrides())
    }
}
