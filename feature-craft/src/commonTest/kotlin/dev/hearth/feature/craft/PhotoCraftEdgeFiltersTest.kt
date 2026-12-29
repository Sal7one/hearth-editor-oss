package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftEdgeFiltersTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and value bounds`() {
        assertEquals(PhotoEdgeFilterValues(10f, null), photoEdgeFilterValues(PHOTO_HIGH_PASS, params("{}")))
        assertEquals(PhotoEdgeFilterValues(1f, "squareness"), photoEdgeFilterValues(PHOTO_MINIMUM, params("{}")))
        assertEquals(PhotoEdgeFilterValues(0.2f, "roundness"), photoEdgeFilterValues(PHOTO_MAXIMUM, params("""{"radius":0.2,"preserve":"roundness"}""")))
        assertNull(photoEdgeFilterValues(PHOTO_MINIMUM, params("""{"radius":0.1}""")))
        assertNull(photoEdgeFilterValues(PHOTO_MAXIMUM, params("""{"preserve":"circle"}""")))
        assertNull(photoEdgeFilterValues(PHOTO_HIGH_PASS, params("""{"radius":"5"}""")))
        assertNull(photoEdgeFilterValues("unknown", params("{}")))
    }

    @Test fun `radius update preserves shape and target`() {
        val initial = params("""{"radius":1,"preserve":"roundness","target":"mask","layer":7}""")
        val changed = photoEdgeFilterUpdate(initial, "radius", JsonPrimitive(2.4))
        assertEquals(JsonPrimitive(2.4), changed["radius"])
        for (key in listOf("preserve", "target", "layer")) assertEquals(initial[key], changed[key])
    }
}
