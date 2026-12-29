package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoFlipTest {
    private fun array(raw: String) = Json.parseToJsonElement(raw).jsonArray

    @Test
    fun knownStackPreventsDuplicateEvenWhenItsEffectIsDisabled() {
        val snapshot = assertNotNull(craftVideoFlipSnapshot(array("""[
          {"effect":"motion","enabled":true},
          {"effect":"horizontal_flip","enabled":false},
          {"effect":"opacity","enabled":true}
        ]""")))
        assertTrue(snapshot.contains(CraftVideoFlipAxis.HORIZONTAL))
        assertFalse(snapshot.contains(CraftVideoFlipAxis.VERTICAL))
        assertNull(craftVideoFlipSnapshot(null))
        assertNull(craftVideoFlipSnapshot(array("""[{"effect":"motion"}]""")))
        assertNull(craftVideoFlipSnapshot(array("""[{"effect":"horizontal_flip","enabled":"true"}]""")))
        assertNull(craftVideoFlipSnapshot(array("""[{"effect":3,"enabled":true}]""")))
    }

    @Test
    fun flipDraftsAreSingleExplicitTargetsAndNeverAcceptForeignEdits() {
        val raw = assertNotNull(craftVideoFlipParameters("7", CraftVideoFlipAxis.HORIZONTAL))
        assertEquals(CraftVideoFlipAxis.HORIZONTAL, craftVideoFlipDraft("7", raw))
        val params = Json.parseToJsonElement(raw).jsonObject
        assertEquals(7L, params.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertEquals("horizontal_flip", params.getValue("effect").jsonPrimitive.content)
        assertNull(craftVideoFlipParameters("0", CraftVideoFlipAxis.VERTICAL))
        assertNull(craftVideoFlipDraft("8", raw))
        assertNull(craftVideoFlipDraft("7", raw.replace("\"clips\":[7]", "\"clips\":[7,8]")))
        assertNull(craftVideoFlipDraft("7", raw.replace("horizontal_flip", "gaussian_blur")))
        assertNull(craftVideoFlipDraft("7", raw.dropLast(1) + ",\"extra\":1}"))
        assertTrue(craftVideoFlipDraftsSafe("7", 0, emptySet(), null))
        assertTrue(craftVideoFlipDraftsSafe("7", 1, setOf(CRAFT_VIDEO_FLIP_COMMAND), raw))
        assertFalse(craftVideoFlipDraftsSafe("8", 1, setOf(CRAFT_VIDEO_FLIP_COMMAND), raw))
        assertFalse(craftVideoFlipDraftsSafe("7", 2, setOf(CRAFT_VIDEO_FLIP_COMMAND), raw))
        assertFalse(craftVideoFlipDraftsSafe("7", 1, setOf("timeline.razor"), raw))
    }
}
