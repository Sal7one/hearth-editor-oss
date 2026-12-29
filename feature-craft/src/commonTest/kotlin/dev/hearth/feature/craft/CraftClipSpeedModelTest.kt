package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.serialization.json.*

class CraftClipSpeedModelTest {
    @Test
    fun dragCanReplaceItsOwnInFlightPreviewOnly() {
        val speed = setOf(CRAFT_CLIP_SPEED_COMMAND)
        val raw = assertNotNull(craftClipSpeedDraft("42", 1.0, false, null, 43)).parameters(180f)
        assertTrue(craftClipSpeedCanEditDrafts(1, speed, raw, previewBusy = true))
        assertFalse(craftClipSpeedCanEditDrafts(0, emptySet(), null, previewBusy = true))
        assertFalse(craftClipSpeedCanEditDrafts(1, speed, null, previewBusy = true))
        assertFalse(craftClipSpeedCanEditDrafts(2, speed + "timeline.razor", raw, previewBusy = true))
    }

    @Test
    fun existingTimelineDraftsBlockSpeedUnlessTheyAreTheSameSingleSpeedEdit() {
        val speed = setOf(CRAFT_CLIP_SPEED_COMMAND)
        assertTrue(craftClipSpeedCanEditDrafts(0, emptySet(), null))
        assertTrue(craftClipSpeedCanEditDrafts(1, speed, "{}"))
        assertFalse(craftClipSpeedCanEditDrafts(1, speed, null))
        assertFalse(craftClipSpeedCanEditDrafts(1, setOf("timeline.razor"), null))
        assertFalse(craftClipSpeedCanEditDrafts(2, speed + "timeline.razor", "{}"))
        assertFalse(craftClipSpeedCanEditDrafts(2, speed, "{}"))
        assertFalse(craftClipSpeedCanEditDrafts(0, speed, "{}"))
    }

    @Test
    fun inspectorBeginsAtCommittedSpeedAndPreservesDirection() {
        val draft = assertNotNull(craftClipSpeedDraft("42", 1.5, true, null))
        assertEquals(150f, draft.speedPercent)
        assertEquals(true, draft.reverse)
        val json = Json.parseToJsonElement(draft.parameters(speedPercent = 175f)).jsonObject
        assertEquals(42L, json.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertEquals(175f, json.getValue("speed").jsonPrimitive.float)
        assertEquals(true, json.getValue("reverse").jsonPrimitive.boolean)
        assertEquals(false, json.getValue("ripple").jsonPrimitive.boolean)
    }

    @Test
    fun repeatedSliderUpdatesReplaceOneStrictNonRippleDraft() {
        val original = """{"clips":[42],"speed":120,"reverse":true,"ripple":false}"""
        val draft = assertNotNull(craftClipSpeedDraft("42", 1.0, false, original))
        val changed = Json.parseToJsonElement(draft.parameters(speedPercent = 180f)).jsonObject
        assertEquals(180f, changed.getValue("speed").jsonPrimitive.float)
        assertEquals(true, changed.getValue("reverse").jsonPrimitive.boolean)
        assertEquals(false, changed.getValue("ripple").jsonPrimitive.boolean)
        val toggled = assertNotNull(craftClipSpeedDraft("42", 1.0, false, changed.toString()))
        val last = Json.parseToJsonElement(toggled.parameters(reverse = false)).jsonObject
        assertEquals(180f, last.getValue("speed").jsonPrimitive.float)
        assertEquals(false, last.getValue("reverse").jsonPrimitive.boolean)
    }

    @Test
    fun missingOrMismatchedTargetAndUnreliableBasesAreBlocked() {
        assertNull(craftClipSpeedDraft("not-a-number", 1.0, false, null))
        assertNull(craftClipSpeedDraft("42", null, false, null))
        assertNull(craftClipSpeedDraft("42", 1.0, null, null))
        assertNull(craftClipSpeedDraft("42", Double.NaN, false, null))
        assertNull(craftClipSpeedDraft("42", 0.1, false, null))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"clips":[43],"speed":100}"""))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"clips":["42"],"speed":100}"""))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"speed":100}"""))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"clips":[42],"speed":100,"reverse":"true"}"""))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"clips":[42],"speed":100,"reverse":false,"ripple":true}"""))
        assertNull(craftClipSpeedDraft("42", 1.0, false, """{"clips":[42],"speed":100,"reverse":false,"ripple":false,"maintainPitch":true}"""))
    }
}
