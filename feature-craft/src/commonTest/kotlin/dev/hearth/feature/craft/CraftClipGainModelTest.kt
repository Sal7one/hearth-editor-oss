package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftClipGainModelTest {
    private val sequence = """{
      "selection":[7],
      "audio":[{"id":1,"locked":false,"enabled":true,"muted":false,"items":[
        {"clip":7,"enabled":true,"gainDb":-3.5,"link":12},
        {"clip":8,"enabled":true,"gainDb":0,"link":null}
      ]}]
    }"""
    private fun snapshot(raw: String = sequence) = craftClipGainSnapshot(Json.parseToJsonElement(raw).jsonObject, "7")

    @Test
    fun usesActualCommittedGainAndExplicitAbsoluteNativeTarget() {
        val base = assertNotNull(snapshot())
        assertEquals(-3.5f, base.gainDb)
        val draft = assertNotNull(craftClipGainDraft(base, 0, emptySet(), null))
        val params = Json.parseToJsonElement(draft.parameters(5f)).jsonObject
        assertEquals(7L, params.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertEquals("set", params.getValue("mode").jsonPrimitive.content)
        assertEquals(5f, params.getValue("db").jsonPrimitive.float)
    }

    @Test
    fun refusesMultipleOrUnknownLinkedAudioAndUnsafeTrackState() {
        listOf(
            sequence.replace("\"clip\":8,\"enabled\":true,\"gainDb\":0,\"link\":null", "\"clip\":8,\"enabled\":true,\"gainDb\":0,\"link\":12"),
            sequence.replace("\"clip\":8,\"enabled\":true,\"gainDb\":0,\"link\":null", "\"clip\":8,\"enabled\":true,\"gainDb\":0"),
            sequence.replace("\"locked\":false", "\"locked\":true"),
            sequence.replace("\"selection\":[7]", "\"selection\":[7,8]"),
            sequence.replace("\"gainDb\":-3.5", "\"gainDb\":\"-3.5\""),
        ).forEach { assertNull(snapshot(it)) }
    }

    @Test
    fun onlyOneMatchingSetGainDraftCanReplaceItself() {
        val base = assertNotNull(snapshot())
        val initial = assertNotNull(craftClipGainDraft(base, 0, emptySet(), null))
        val params = initial.parameters(12f)
        val staged = assertNotNull(craftClipGainDraft(base, 1, setOf(CRAFT_CLIP_GAIN_COMMAND), params))
        assertEquals(12f, staged.stagedDb)
        assertEquals(-3.5f, staged.committedDb)
        assertNull(craftClipGainDraft(base, 1, setOf("timeline.razor"), null))
        assertNull(craftClipGainDraft(base, 2, setOf(CRAFT_CLIP_GAIN_COMMAND), params))
        assertNull(craftClipGainDraft(base, 1, setOf(CRAFT_CLIP_GAIN_COMMAND), params.replace("\"clips\":[7]", "\"clips\":[8]")))
        assertNull(craftClipGainDraft(base, 1, setOf(CRAFT_CLIP_GAIN_COMMAND), params.replace("\"mode\":\"set\"", "\"mode\":\"adjust\"")))
        assertFails { initial.parameters(Float.NaN) }
        assertFails { initial.parameters(97f) }
    }
}
