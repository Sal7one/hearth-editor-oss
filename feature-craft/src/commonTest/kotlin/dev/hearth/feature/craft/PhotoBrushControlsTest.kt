package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.*

class PhotoBrushControlsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun reopeningDrawTracksEraserAndManualClearMode() {
        assertEquals("eraser", photoStrokePresetId("round", params("""{"erase":true}""")))
        assertEquals("eraser", photoStrokePresetId("soft", params("""{"mode":"clear"}""")))
        assertEquals("round", photoStrokePresetId("eraser", params("""{"erase":false}""")))
        assertEquals("ink", photoStrokePresetId("ink", params("""{"mode":"normal"}""")))
        assertEquals("eraser", photoStrokePresetId("eraser", null))
    }

    @Test fun rateDoesNotLeakIntoModesWithoutThatControl() {
        for (mode in listOf("bloat", "pucker", "twirlCw", "twirlCcw"))
            assertEquals("rate", photoLiquifyControl(mode, "rate"))
        for (mode in listOf("forwardWarp", "smooth", "reconstruct", "freeze", "thaw")) {
            assertEquals("size", photoLiquifyControl(mode, "rate"))
            assertEquals("strength", photoLiquifyControl(mode, "strength"))
            assertEquals("density", photoLiquifyControl(mode, "density"))
        }
        assertEquals("size", photoLiquifyControl("bloat", "invalid"))
    }

    @Test fun malformedOrStaleCloneCoordinatesRequirePickingAgain() {
        for (source in listOf("[{}]", "[{},2]", "[1,[]]", "[1,2,3]", "[-1,1]", "[0,8]",
            "[12,1]", """["1",2]""", "[null,1]", "[1,1e350]")) {
            assertNull(photoRetouchSource(params("""{"source":$source}"""), 12, 8), source)
        }
        val picked = params("""{"source":[10,4.5]}""")
        assertEquals(10f to 4.5f, photoRetouchSource(picked, 12, 8))
        assertNull(photoRetouchSource(picked, 10, 8))
    }

    @Test fun lastHalfPixelTapStaysInsideTheCanvasAndReplacesOnlySource() {
        val before = params("""{"offset":[3,4],"source":[0,0],"sampleLayer":"all","aligned":false}""")
        val after = photoPickRetouchSource(before, 11.75f, 7.75f, 12, 8)
        assertEquals(params("""{"source":[11,7],"sampleLayer":"all","aligned":false}"""), after)
        assertEquals(11f to 7f, photoRetouchSource(after, 12, 8))
        assertEquals(0f to 0f, photoRetouchSource(photoPickRetouchSource(before, .8f, .9f, 1, 1), 1, 1))
        assertNull(photoPickRetouchSource(before, Float.NaN, 1f, 12, 8))
        assertNull(photoPickRetouchSource(before, 0f, -1f, 12, 8))
        assertNull(photoPickRetouchSource(before, 0f, 0f, 0, 0))
    }
}
