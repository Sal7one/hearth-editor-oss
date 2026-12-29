package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftClipFrameHoldTest {
    @Test
    fun holdAndRemovalUseExplicitTargetAndSequenceTime() {
        val hold = CraftFrameHoldDraft.Hold(7, 42_000)
        val encoded = craftFrameHoldParameters(hold)
        val json = Json.parseToJsonElement(encoded).jsonObject
        assertEquals(7L, json.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertEquals("sequenceTime", json.getValue("holdOn").jsonPrimitive.content)
        assertEquals(42_000L, json.getValue("time").jsonPrimitive.long)
        assertTrue(json.getValue("enabled").jsonPrimitive.boolean)
        assertFalse(json.getValue("holdFilters").jsonPrimitive.boolean)
        assertEquals(hold, craftFrameHoldDraft("7", encoded))
        val remove = CraftFrameHoldDraft.Remove(7)
        assertEquals(remove, craftFrameHoldDraft("7", craftFrameHoldParameters(remove)))
    }

    @Test
    fun rejectAmbiguousTargetsUnknownOptionsAndForeignDrafts() {
        val valid = craftFrameHoldParameters(CraftFrameHoldDraft.Hold(7, 42))
        assertNull(craftFrameHoldDraft("8", valid))
        assertNull(craftFrameHoldDraft("7", valid.replace("\"clips\":[7]", "\"clips\":[7,8]")))
        assertNull(craftFrameHoldDraft("7", valid.replace("\"time\":42", "\"time\":-1")))
        assertNull(craftFrameHoldDraft("7", valid.replace("\"holdFilters\":false", "\"holdFilters\":true")))
        assertNull(craftFrameHoldDraft("7", valid.replace("\"sequenceTime\"", "\"playhead\"")))
        assertNull(craftFrameHoldDraft("7", valid.dropLast(1) + ",\"extra\":1}"))
        assertFalse(craftFrameHoldCanEdit(1, setOf("timeline.razor"), null, "7"))
        assertFalse(craftFrameHoldCanEdit(2, setOf(CRAFT_FRAME_HOLD_COMMAND), valid, "7"))
        assertFalse(craftFrameHoldCanEdit(1, setOf(CRAFT_FRAME_HOLD_COMMAND), valid, "8"))
        assertTrue(craftFrameHoldCanEdit(0, emptySet(), null, "7"))
        assertTrue(craftFrameHoldCanEdit(1, setOf(CRAFT_FRAME_HOLD_COMMAND), valid, "7"))
    }
}
