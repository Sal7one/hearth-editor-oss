package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftTransitionWipeTest {
    private val clip = CraftClip("1", "Clip", "V1", 0, 10_000, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private fun context(effect: String = "linear_wipe", angleCount: JsonElement = JsonPrimitive(0), featherCount: JsonElement = JsonPrimitive(0), angle: JsonElement = JsonPrimitive(90.0), feather: JsonElement = JsonPrimitive(0.0)) =
        CraftTransitionRemovalContext("7", "1", "V1", 0, 10_000, 1000,
            listOf(CraftRemovableTransition(42, 4000, 2000, effect,
                buildJsonObject {
                    put("params", buildJsonObject {
                        put("angle", buildJsonObject { put("Float", angle) })
                        put("feather", buildJsonObject { put("Float", feather) })
                    })
                    put("hearthParamKeyframes", buildJsonObject { put("angle", angleCount); put("feather", featherCount) })
                }, 5000)))

    @Test fun onlyStaticKnownValuesOnTheCurrentTransitionCanBeAdjusted() {
        val c = context()
        val original = craftTransitionWipeCurrent(c, 42)!!
        assertEquals(CraftTransitionWipeDraft(42, 90.0, 0.0), original)
        val draft = original.copy(angle = -45.0).copy(feather = 40.0)
        assertTrue(craftTransitionWipeValid(c, "7", listOf(clip), 5000, draft))
        assertFalse(craftTransitionWipeValid(c, "8", listOf(clip), 5000, draft))
        assertFalse(craftTransitionWipeValid(c, "7", listOf(clip.copy(trackLocked = true)), 5000, draft))
        assertFalse(craftTransitionWipeValid(c, "7", listOf(clip), 6000, draft))
        assertFalse(craftTransitionWipeValid(c, "7", listOf(clip), 5000, original))
        assertNull(craftTransitionWipeCurrent(context(angleCount = JsonPrimitive(1)), 42))
        assertNull(craftTransitionWipeCurrent(context(featherCount = JsonNull), 42))
        assertNull(craftTransitionWipeCurrent(context(feather = JsonPrimitive(501.0)), 42))
        assertNull(craftTransitionWipeCurrent(context(angle = JsonPrimitive("90")), 42))
        assertNull(craftTransitionWipeCurrent(context(effect = "push"), 42))
    }

    @Test fun exactWireShapePreservesBothValuesAndRejectsUnrelatedEdits() {
        val draft = CraftTransitionWipeDraft(42, -45.0, 40.0)
        assertEquals(draft, craftTransitionWipeDraft(craftTransitionWipeParams(draft)!!))
        assertNull(craftTransitionWipeDraft("""{"transition":42,"params":{"angle":-45,"feather":40,"border_width":1}}"""))
        assertNull(craftTransitionWipeDraft("""{"transition":42,"params":{"angle":-45,"feather":40},"reverse":true}"""))
        assertNull(craftTransitionWipeParams(draft.copy(angle = Double.NaN)))
    }
}
