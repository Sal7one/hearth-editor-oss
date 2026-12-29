package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoTransitionMotionTest {
    private val push = CraftVideoTransitionDraft("53", CraftVideoTransitionEdge.OUT, CraftVideoTransitionEffect.PUSH, 9)

    @Test
    fun directionAndReverseSurvivePreviewChangesAsOneNativeEdit() {
        for (effect in listOf(CraftVideoTransitionEffect.PUSH, CraftVideoTransitionEffect.SLIDE)) {
            for (direction in 0..3) {
                val draft = push.copy(effect = effect, direction = direction, reverse = true)
                val raw = assertNotNull(craftVideoTransitionParams(draft))
                val json = Json.parseToJsonElement(raw).jsonObject
                assertEquals(JsonPrimitive(true), json["reverse"])
                assertEquals(buildJsonObject { put("direction", direction) }, json["params"])
                val parsed = assertNotNull(craftVideoTransitionDraft(raw, "53"))
                assertEquals(draft, parsed)
                assertNull(craftVideoTransitionDraft(raw, "52"))
                val resized = parsed.copy(frames = 17, edge = CraftVideoTransitionEdge.IN)
                assertEquals(resized, craftVideoTransitionDraft(craftVideoTransitionParams(resized), "53"))
            }
        }
    }

    @Test
    fun wipeSettingsUseNativeDefaultsAndSwitchingEffectsDropsUnrelatedFields() {
        val linear = CraftVideoTransitionEffect.LINEAR_WIPE
        val soft = CraftVideoTransitionEffect.SOFT_WIPE
        assertEquals(CraftVideoTransitionWipe(90, 0), linear.wipeDefaults)
        assertEquals(CraftVideoTransitionWipe(90, 300), soft.wipeDefaults)
        val color = CraftVideoTransitionColor.PURPLE
        val configured = push.copy(reverse = true, direction = 2)
        val wipe = configured.withEffect(linear, color).copy(wipe = CraftVideoTransitionWipe(-45, 210))
        val encoded = assertNotNull(craftVideoTransitionParams(wipe))
        assertEquals(buildJsonObject { put("angle", -45); put("feather", 210) },
            Json.parseToJsonElement(encoded).jsonObject["params"])
        assertEquals(wipe, craftVideoTransitionDraft(encoded, "53"))
        assertTrue(wipe.reverse)
        assertNull(wipe.direction)
        assertEquals(wipe, wipe.withEffect(linear, color))
        assertNull(wipe.withEffect(soft, color).wipe)
        val dip = wipe.withEffect(CraftVideoTransitionEffect.DIP_TO_COLOR, color)
        assertFalse(dip.reverse)
        assertNull(dip.wipe)
        assertEquals(color, dip.color)
        assertEquals(push, dip.withEffect(push.effect, color))
    }

    @Test
    fun malformedOrForeignMotionFieldsCannotBeStagedOrAdopted() {
        assertNull(craftVideoTransitionParams(push.copy(direction = -1)))
        assertNull(craftVideoTransitionParams(push.copy(direction = 4)))
        assertNull(craftVideoTransitionParams(push.copy(wipe = CraftVideoTransitionWipe(0, 10))))
        val wipe = push.copy(effect = CraftVideoTransitionEffect.SOFT_WIPE)
        assertNull(craftVideoTransitionParams(wipe.copy(wipe = CraftVideoTransitionWipe(181, 0))))
        assertNull(craftVideoTransitionParams(wipe.copy(wipe = CraftVideoTransitionWipe(0, -1))))
        assertNull(craftVideoTransitionParams(wipe.copy(wipe = CraftVideoTransitionWipe(0, 501))))
        assertNull(craftVideoTransitionParams(wipe.copy(direction = 2)))
        for (field in listOf(
            """"reverse":"true"""", """"reverse":1""", """"params":{"direction":1,"speed":2}""",
            """"params":{"direction":"3"}""", """"params":{"direction":4}""",
            """"params":{"direction":null}""", """"params":{}""", """"align":"start"""",
        )) {
            assertNull(craftVideoTransitionDraft("""{"clip":53,"edge":"out","effect":"push","frames":9,$field}""", "53"))
        }
        for (params in listOf("""{"angle":90}""", """{"feather":2}""", """{"angle":0,"feather":"1"}""")) {
            assertNull(craftVideoTransitionDraft(
                """{"clip":53,"edge":"out","effect":"soft_wipe","frames":9,"params":$params}""", "53"))
        }
    }
}
