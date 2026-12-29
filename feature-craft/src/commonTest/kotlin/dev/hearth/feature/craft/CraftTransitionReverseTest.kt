package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftTransitionReverseTest {
    private val clip = CraftClip("1", "Clip", "V1", 0, 10_000, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private fun context(effect: String = "linear_wipe", reverse: JsonElement = JsonPrimitive(false)) =
        CraftTransitionRemovalContext("7", "1", "V1", 0, 10_000, 1000,
            listOf(CraftRemovableTransition(42, 4000, 2000, effect,
                buildJsonObject { put("reverse", reverse) }, 5000)))

    @Test fun onlyChangedDirectionOnCurrentSupportedTransitionIsValid() {
        val c = context()
        assertEquals(false, craftTransitionReverseCurrent(c, 42))
        assertTrue(craftTransitionReverseValid(c, "7", listOf(clip), 5000, 42, true))
        assertFalse(craftTransitionReverseValid(c, "7", listOf(clip), 5000, 42, false))
        assertFalse(craftTransitionReverseValid(c, "8", listOf(clip), 5000, 42, true))
        assertFalse(craftTransitionReverseValid(c, "7", listOf(clip.copy(trackLocked = true)), 5000, 42, true))
        assertFalse(craftTransitionReverseValid(c, "7", listOf(clip), 6000, 42, true))
        assertNull(craftTransitionReverseCurrent(context("cross_dissolve"), 42))
        assertNull(craftTransitionReverseCurrent(context(reverse = JsonPrimitive("false")), 42))
        assertNull(craftTransitionReverseCurrent(context(reverse = JsonNull), 42))
    }

    @Test fun wireShapeIsExplicitAndCannotSneakInTimingOrOtherParameters() {
        val params = craftTransitionReverseParams(42, true)!!
        assertEquals(42L to true, craftTransitionReverseDraft(params))
        assertNull(craftTransitionReverseDraft("""{"transition":42,"reverse":true,"frames":10}"""))
        assertNull(craftTransitionReverseDraft("""{"transition":42,"reverse":"true"}"""))
        assertNull(craftTransitionReverseDraft("""{"transition":0,"reverse":true}"""))
        assertNull(craftTransitionReverseParams(0, false))
    }
}
