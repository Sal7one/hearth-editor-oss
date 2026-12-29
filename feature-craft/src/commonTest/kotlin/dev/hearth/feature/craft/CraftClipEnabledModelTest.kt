package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftClipEnabledModelTest {
    @Test
    fun enableAndDisableStartFromTheRealCommittedState() {
        val enabled = assertNotNull(craftClipEnabledDraft("42", true, 0, emptySet(), null))
        val disabled = assertNotNull(craftClipEnabledDraft("42", false, 0, emptySet(), null))
        assertTrue(enabled.previewEnabled)
        assertFalse(disabled.previewEnabled)
        assertEquals(42L, Json.parseToJsonElement(enabled.parameters()).jsonObject.getValue("clips").jsonArray.single().jsonPrimitive.long)
    }

    @Test
    fun oneStagedToggleChangesTheProposedStateWithoutStackingCommands() {
        val raw = """{"clips":[42]}"""
        val staged = assertNotNull(craftClipEnabledDraft("42", true, 1, setOf(CRAFT_CLIP_ENABLED_COMMAND), raw))
        assertTrue(staged.staged)
        assertFalse(staged.previewEnabled)
        val reversed = assertNotNull(craftClipEnabledDraft("42", false, 1, setOf(CRAFT_CLIP_ENABLED_COMMAND), raw))
        assertTrue(reversed.previewEnabled)
    }

    @Test
    fun missingStaleAndMixedTargetsAreRefused() {
        val toggle = setOf(CRAFT_CLIP_ENABLED_COMMAND)
        assertNull(craftClipEnabledDraft("42", null, 0, emptySet(), null))
        assertNull(craftClipEnabledDraft("bad", true, 0, emptySet(), null))
        assertNull(craftClipEnabledDraft("42", true, 1, setOf("timeline.razor"), null))
        assertNull(craftClipEnabledDraft("42", true, 2, toggle + "timeline.razor", """{"clips":[42]}"""))
        assertNull(craftClipEnabledDraft("42", true, 1, toggle, """{"clips":[43]}"""))
        assertNull(craftClipEnabledDraft("42", true, 1, toggle, """{"clips":["42"]}"""))
        assertNull(craftClipEnabledDraft("42", true, 1, toggle, """{"clips":[42],"clip":43}"""))
        assertNull(craftClipEnabledDraft("42", true, 1, toggle, "{}"))
    }
}
