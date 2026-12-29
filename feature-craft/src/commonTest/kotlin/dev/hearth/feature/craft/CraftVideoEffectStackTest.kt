package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class CraftVideoEffectStackTest {
    private val sequence = """{"selection":[7],"transitionSelection":[],"gapSelection":null,"audio":[],
        "video":[{"locked":false,"enabled":true,"items":[{"clip":7,"start":10,"duration":50,"enabled":true,
        "effects":[{"effect":"gaussian_blur","enabled":true,"params":{"blurriness":{"value":"Float(10.0)","keyframes":0}}},{"effect":"motion","enabled":true}]}]}]}"""
    private fun context(raw: String = sequence) = craftVideoEffectStackContext(Json.parseToJsonElement(raw).jsonObject, "5")
    private val clip = CraftClip("7", "clip", "V1", 10, 50, selected = true, enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun `removal is scoped to one known non-intrinsic effect and selected clip`() {
        val value = context()!!
        assertTrue(craftVideoEffectRemoveValid(value, "5", listOf(clip), 20, 0))
        assertFalse(craftVideoEffectRemoveValid(value, "5", listOf(clip), 20, 1))
        assertFalse(craftVideoEffectRemoveValid(value, "6", listOf(clip), 20, 0))
        assertFalse(craftVideoEffectRemoveValid(value, "5", listOf(clip), 60, 0))
        assertFalse(craftVideoEffectRemoveValid(value, "5", listOf(clip, clip.copy(id = "8")), 20, 0))
        assertNull(context(sequence.replace("\"locked\":false", "\"locked\":true")))
    }

    @Test fun `parameter parser rejects other targets and extra fields`() {
        val raw = craftVideoEffectRemoveParameters("7", 0)!!
        assertEquals(0, craftVideoEffectRemoveIndex("7", raw))
        assertNull(craftVideoEffectRemoveIndex("8", raw))
        assertNull(craftVideoEffectRemoveIndex("7", """{"clip":7,"index":0,"other":true}"""))
        assertNull(craftVideoEffectRemoveIndex("7", """{"clip":7,"index":-1}"""))
    }

    @Test fun `toggle accepts enabled and disabled known effects without changing their parameters`() {
        val enabled = context()!!
        val disabled = context(sequence.replace("\"gaussian_blur\",\"enabled\":true", "\"gaussian_blur\",\"enabled\":false"))!!
        assertTrue(craftVideoEffectRemoveValid(enabled, "5", listOf(clip), 20, 0))
        assertTrue(craftVideoEffectRemoveValid(disabled, "5", listOf(clip), 20, 0))
        assertFalse(enabled == disabled)
        assertEquals(setOf("effects.remove", "effects.toggleEnabled", "effects.reset"), craftVideoEffectStackCommands)
    }

    @Test fun `reset fails closed for animated missing or disabled parameters`() {
        assertTrue(craftVideoEffectResetValid(context(), "5", listOf(clip), 20, 0))
        assertFalse(craftVideoEffectResetValid(context(sequence.replace("\"keyframes\":0", "\"keyframes\":1")), "5", listOf(clip), 20, 0))
        assertFalse(craftVideoEffectResetValid(context(sequence.replace("\"keyframes\":0", "\"keyframes\":null")), "5", listOf(clip), 20, 0))
        assertFalse(craftVideoEffectResetValid(context(sequence.replace("\"gaussian_blur\",\"enabled\":true", "\"gaussian_blur\",\"enabled\":false")), "5", listOf(clip), 20, 0))
    }
}
