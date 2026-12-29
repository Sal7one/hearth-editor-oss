package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoBlendTest {
    private fun effects(enabled: Boolean = true, keys: Int = 0, value: String = "Choice(0)") = Json.parseToJsonElement("""[
      {"effect":"opacity","enabled":$enabled,"params":{"blend":{"value":"$value","keyframes":$keys}}}
    ]""").jsonArray
    private val clip = CraftClip("9", "clip", "V1", 1000, 4000, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private val context = CraftVideoGradeContext("7", "9", "V1", 1000, 4000, listOf("opacity"), blendMode = 0)

    @Test fun onlyOneEnabledStaticKnownOpacityChoiceIsUsable() {
        assertEquals(0, craftVideoBlendSnapshot(effects()))
        assertEquals(26, craftVideoBlendSnapshot(effects(value = "Choice(26)")))
        assertNull(craftVideoBlendSnapshot(effects(enabled = false)))
        assertNull(craftVideoBlendSnapshot(effects(keys = 1)))
        assertNull(craftVideoBlendSnapshot(effects(value = "Choice(27)")))
        assertNull(craftVideoBlendSnapshot(effects(value = "Float(0.0)")))
        assertNull(craftVideoBlendSnapshot(JsonArray(effects() + effects())))
    }

    @Test fun blendUsesNativeIndicesWithinTheSameGuardedGradePlan() {
        val draft = CraftVideoGradeDraft("9", brightness = 10, blendMode = CraftVideoBlendMode.MULTIPLY)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft)!!
        val blend = plan.single { it.parameters["param"]?.jsonPrimitive?.content == "blend" }
        assertEquals("effects.setParam", blend.command)
        assertEquals("opacity", blend.parameters.getValue("effect").jsonPrimitive.content)
        assertEquals(3, blend.parameters.getValue("value").jsonPrimitive.int)
        assertTrue(plan.any { it.parameters["effect"]!!.jsonPrimitive.content == "brightness_contrast" })
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, draft.copy(blendMode = CraftVideoBlendMode.NORMAL)))
        assertNull(craftVideoGradePlan(context.copy(blendMode = null), "7", listOf(clip), 2000, draft))
        assertNull(craftVideoGradePlan(context, "8", listOf(clip), 2000, draft))
        assertNull(craftVideoGradePlan(context, "7", listOf(clip.copy(trackLocked = true)), 2000, draft))
        assertEquals(10, draft.copy(blendMode = null).brightness)
    }
}
