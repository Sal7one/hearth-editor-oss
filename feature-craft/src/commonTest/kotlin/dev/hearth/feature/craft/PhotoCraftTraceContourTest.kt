package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftTraceContourTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and invalid settings`() {
        assertEquals(PhotoTraceContourValues(128f, "lower"), photoTraceContourValues(params("{}")))
        assertEquals(0, craftDefaultIntensity(PHOTO_TRACE_CONTOUR))
        assertNull(photoTraceContourValues(params("""{"level":256}""")))
        assertNull(photoTraceContourValues(params("""{"edge":"other"}""")))
        assertNull(photoTraceContourValues(params("""{"level":"128"}""")))
    }

    @Test fun `edge update preserves level and target`() {
        val initial = params("""{"level":120,"layer":7,"target":"mask"}""")
        val changed = photoTraceContourUpdate(initial, "edge", JsonPrimitive("upper"))
        assertEquals(JsonPrimitive("upper"), changed["edge"])
        for (key in listOf("level", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
