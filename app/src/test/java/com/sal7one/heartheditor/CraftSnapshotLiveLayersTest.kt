package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftWorkspaceState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CraftSnapshotLiveLayersTest {
    @Test
    fun readsNestedLiveLayersAndSeparatesActiveLayerFromMultiSelection() {
        val state = CraftWorkspaceState(photo = true).withSnapshot(
            """
            {
              "width": 128, "height": 128, "revision": 4,
              "activeLayer": 22, "selectedLayers": [21, 22],
              "layers": [
                {"id":20, "kind":"Group", "children":[
                  {"id":21,"selected":true,"kind":"Adjustment","name":"Light",
                   "adjustment":{"kind":"light","params":{"exposure":0.75}}},
                  {"id":22,"kind":"Filter","name":"My renamed effect",
                   "filterLayer":{"command":"filter.blur.motionBlur","params":{"angle":42,"distance":14}}}
                ]},
                {"id":23,"kind":"Adjustment",
                 "adjustment":{"kind":"unsupported","unsupported":true,"psdKey":"OLD","params":{}}}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("21", "22"), state.layers.filter { it.selected }.map { it.id })
        val filter = state.layers.single { it.active }
        assertEquals("22", filter.id)
        assertEquals("filter.blur.motionBlur", filter.filterId)
        assertEquals(JsonPrimitive(42), Json.parseToJsonElement(requireNotNull(filter.filterParams)).jsonObject["angle"])
        val adjustment = state.layers.single { it.id == "21" }
        assertEquals("light", adjustment.adjustmentId)
        assertEquals(JsonPrimitive(0.75), Json.parseToJsonElement(requireNotNull(adjustment.adjustmentParams)).jsonObject["exposure"])
        val unsupported = state.layers.single { it.id == "23" }
        assertNull(unsupported.adjustmentId)
        assertNull(unsupported.adjustmentParams)
    }
}
