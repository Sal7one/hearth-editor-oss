package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftTransitionDirectionTest {
    private val clip = CraftClip("1", "Clip", "V1", 0, 10_000, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private fun context(effect: String = "push", keyframes: JsonElement = JsonPrimitive(0), choice: JsonElement = JsonPrimitive(3)) =
        CraftTransitionRemovalContext("7", "1", "V1", 0, 10_000, 1000,
            listOf(CraftRemovableTransition(42, 4000, 2000, effect,
                buildJsonObject {
                    put("params", buildJsonObject { put("direction", buildJsonObject { put("Choice", choice) }) })
                    put("hearthParamKeyframes", buildJsonObject { put("direction", keyframes) })
                }, 5000)))

    @Test fun onlyStaticValidatedDirectionOnCurrentSupportedTransitionMayChange() {
        val c = context()
        assertEquals(3, craftTransitionDirectionCurrent(c, 42))
        assertTrue(craftTransitionDirectionValid(c, "7", listOf(clip), 5000, 42, 0))
        assertFalse(craftTransitionDirectionValid(c, "7", listOf(clip), 5000, 42, 3))
        assertFalse(craftTransitionDirectionValid(c, "8", listOf(clip), 5000, 42, 0))
        assertFalse(craftTransitionDirectionValid(c, "7", listOf(clip.copy(trackLocked = true)), 5000, 42, 0))
        assertFalse(craftTransitionDirectionValid(c, "7", listOf(clip), 6000, 42, 0))
        assertNull(craftTransitionDirectionCurrent(context(keyframes = JsonPrimitive(1)), 42))
        assertNull(craftTransitionDirectionCurrent(context(keyframes = JsonNull), 42))
        assertNull(craftTransitionDirectionCurrent(context(choice = JsonPrimitive("3")), 42))
        assertNull(craftTransitionDirectionCurrent(context(choice = JsonPrimitive(4)), 42))
        assertNull(craftTransitionDirectionCurrent(context(effect = "linear_wipe"), 42))
    }

    @Test fun wireShapeAllowsOnlyTheDirectionParameter() {
        val raw = craftTransitionDirectionParams(42, 1)!!
        assertEquals(42L to 1, craftTransitionDirectionDraft(raw))
        assertNull(craftTransitionDirectionDraft("""{"transition":42,"params":{"direction":1,"motion_blur":0}}"""))
        assertNull(craftTransitionDirectionDraft("""{"transition":42,"params":{"direction":1},"reverse":true}"""))
        assertNull(craftTransitionDirectionDraft("""{"transition":42,"params":{"direction":"1"}}"""))
        assertNull(craftTransitionDirectionParams(42, 4))
    }
}
