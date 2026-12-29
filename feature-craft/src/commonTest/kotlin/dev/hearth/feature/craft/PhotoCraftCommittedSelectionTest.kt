package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class PhotoCraftCommittedSelectionTest {
    private fun snapshot(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `project only validated native bounds inside the document`() {
        assertEquals(
            PhotoCraftSelectionBounds(10, 20, 40, 50),
            photoCraftCommittedSelectionBounds(
                snapshot(
                    "{\"hasSelection\":true,\"width\":100,\"height\":100,\"selectionBounds\":[10,20,40,50]}"
                )
            ),
        )
        assertNull(
            photoCraftCommittedSelectionBounds(
                snapshot(
                    "{\"hasSelection\":false,\"width\":100,\"height\":100,\"selectionBounds\":[10,20,40,50]}"
                )
            )
        )
        assertNull(
            photoCraftCommittedSelectionBounds(
                snapshot(
                    "{\"hasSelection\":true,\"width\":100,\"height\":100,\"selectionBounds\":[90,20,40,50]}"
                )
            )
        )
        assertNull(
            photoCraftCommittedSelectionBounds(
                snapshot(
                    "{\"hasSelection\":true,\"width\":100,\"height\":100,\"selectionBounds\":[0,0,0,0]}"
                )
            )
        )
        assertNull(
            photoCraftCommittedSelectionBounds(
                snapshot(
                    "{\"hasSelection\":\"true\",\"width\":100,\"height\":100,\"selectionBounds\":[10,20,40,50]}"
                )
            )
        )
    }
}
