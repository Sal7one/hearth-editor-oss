package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftTextCreateTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `empty simple text creates no draft while valid unicode remains text`() {
        assertTrue(photoTypeCreateIsEmpty(params("{}"), 1000, 600))
        val next = photoTextCreateUpdate(params("{}"), 1000, 600, text = "مرحبا 🌟")!!
        assertEquals(JsonPrimitive("مرحبا 🌟"), next["text"])
        assertEquals(JsonPrimitive(12.0), next["size"])
        assertEquals(JsonPrimitive("left"), next["align"])
        assertEquals(100f, photoTextCreateValues(next, 1000, 600)!!.x)
        assertFalse(photoTypeCreateIsEmpty(next, 1000, 600))
        assertFalse(
            photoTypeCreateIsEmpty(params("{\"text\":\"\",\"font\":\"Custom\"}"), 1000, 600)
        )
    }

    @Test
    fun `edits preserve peer parameters and refuse unrepresented native styles`() {
        val old = params("{\"text\":\"Hello\",\"x\":15,\"y\":35,\"size\":24,\"align\":\"right\"}")
        val next = photoTextCreateUpdate(old, 100, 100, size = 36.0)!!
        assertEquals(old["text"], next["text"])
        assertEquals(old["x"], next["x"])
        assertEquals(old["align"], next["align"])
        assertNull(photoTextCreateValues(params("{\"text\":\"Hi\",\"box\":[0,0,10,10]}"), 100, 100))
        assertNull(photoTextCreateValues(params("{\"text\":\"Hi\",\"size\":\"24\"}"), 100, 100))
        assertNull(photoTextCreateValues(params("{\"text\":\"Hi\",\"size\":null}"), 100, 100))
        assertNull(
            photoTextCreateValues(params("{\"text\":\"Hi\",\"orientation\":null}"), 100, 100)
        )
        assertFalse(
            photoTextCreateCanStage(
                CraftWorkspaceState(width = 100, height = 100, stagedTools = setOf("hearth.place"))
            )
        )
        assertTrue(
            photoTextCreateCanStage(
                CraftWorkspaceState(width = 100, height = 100, draftCount = 1, stagedTools = setOf("type.create"))
            )
        )
        assertFalse(photoTextCreateCanStage(
            CraftWorkspaceState(width = 100, height = 100, draftCount = 1, stagedTools = setOf("image.adjustments.exposure"))
        ))
        assertFalse(photoTextCreateCanStage(
            CraftWorkspaceState(width = 100, height = 100, draftCount = 0, stagedTools = setOf("type.create"))
        ))
    }
}
