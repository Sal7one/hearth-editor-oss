package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftSelectionTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `selection requires exact in-bounds geometry and supported native options`() {
        val base = params("{\"x\":10,\"y\":20,\"width\":40,\"height\":50}")
        assertEquals(
            PhotoSelectionDraft(10, 20, 40, 50, "replace", false, true, 0f),
            photoSelectionDraft(base, 100, 100),
        )
        assertNull(
            photoSelectionDraft(params("{\"x\":90,\"y\":20,\"width\":40,\"height\":50}"), 100, 100)
        )
        assertNull(
            photoSelectionDraft(
                params("{\"x\":10,\"y\":20,\"width\":40,\"height\":50,\"line\":\"row\"}"),
                100,
                100,
            )
        )
        assertNull(
            photoSelectionDraft(
                params("{\"x\":10,\"y\":20,\"width\":40,\"height\":50,\"ellipse\":\"true\"}"),
                100,
                100,
            )
        )
    }

    @Test
    fun `updating selection options retains geometry and peer options`() {
        val base =
            params("{\"x\":10,\"y\":20,\"width\":40,\"height\":50,\"mode\":\"add\",\"feather\":5}")
        val next = photoSelectionUpdate(base, 100, 100, ellipse = true)!!
        assertEquals(JsonPrimitive(true), next["ellipse"])
        assertEquals(base["mode"], next["mode"])
        assertEquals(base["width"], next["width"])
        assertEquals(base["feather"], next["feather"])
        assertNull(photoSelectionUpdate(base, 100, 100, mode = "invalid"))
    }
}
