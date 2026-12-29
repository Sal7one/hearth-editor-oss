package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.*

class CraftVideoOpacityTest {
    @Test
    fun nativeInspectionParsesOnlyKnownEnabledOpacityAndItsKeyframes() {
        fun effects(value: String, keyframes: Int, enabled: Boolean = true) =
            Json.parseToJsonElement(
                """[{"effect":"opacity","enabled":$enabled,"params":{"opacity":{"value":"$value","keyframes":$keyframes}}}]"""
            ).jsonArray
        assertEquals(CraftVideoOpacitySnapshot(50f, false), craftVideoOpacitySnapshot(effects("Float(50.0)", 0)))
        assertEquals(CraftVideoOpacitySnapshot(50f, true), craftVideoOpacitySnapshot(effects("Float(5e1)", 2)))
        assertNull(craftVideoOpacitySnapshot(effects("Float(50.0)", 0, enabled = false)))
        assertNull(craftVideoOpacitySnapshot(effects("Double(50.0)", 0)))
        assertNull(craftVideoOpacitySnapshot(effects("Float(NaN)", 0)))
        assertNull(craftVideoOpacitySnapshot(effects("Float(101.0)", 0)))
        assertNull(craftVideoOpacitySnapshot(effects("Float(50.0)", -1)))
        assertNull(craftVideoOpacitySnapshot(null))
    }

    @Test
    fun filmCraftReceivesExplicitTargetAndPercentage() {
        val raw = craftVideoOpacityParameters("42", 25f)!!
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals(42, body.getValue("clip").jsonPrimitive.int)
        assertEquals("opacity", body.getValue("effect").jsonPrimitive.content)
        assertEquals("opacity", body.getValue("param").jsonPrimitive.content)
        assertEquals(25f, body.getValue("value").jsonPrimitive.float)
        assertEquals(25f, craftVideoOpacityDraft(raw, "42"))
    }

    @Test
    fun badTargetsAndValuesCannotBecomeCommands() {
        assertNull(craftVideoOpacityParameters("0", 50f))
        assertNull(craftVideoOpacityParameters("not-an-id", 50f))
        assertNull(craftVideoOpacityParameters("42", Float.NaN))
        assertNull(craftVideoOpacityParameters("42", 101f))
        assertNull(craftVideoOpacityDraft("not-json", "42"))
    }

    @Test
    fun unrelatedEffectOrKeyframeDraftIsNeverTreatedAsOurOwn() {
        assertNull(craftVideoOpacityDraft(craftVideoOpacityParameters("42", 50f), "43"))
        assertNull(craftVideoOpacityDraft("""{"clip":42,"effect":"motion","param":"scale","value":50}""", "42"))
        assertNull(craftVideoOpacityDraft("""{"clip":42,"effect":"opacity","param":"opacity","value":50,"keyframe":true}""", "42"))
        assertNull(craftVideoOpacityDraft("""{"clip":"42","effect":"opacity","param":"opacity","value":50}""", "42"))
        assertNull(craftVideoOpacityDraft("""{"clip":42,"effect":"opacity","param":"opacity","value":"50"}""", "42"))
    }

    @Test
    fun previewPlayheadMustBeInsideTheSelectedClip() {
        assertTrue(craftVideoClipContains(10, 20, 10))
        assertTrue(craftVideoClipContains(10, 20, 29))
        assertFalse(craftVideoClipContains(10, 20, 30))
        assertFalse(craftVideoClipContains(10, 0, 10))
        assertTrue(craftVideoClipContains(Long.MAX_VALUE - 10, 100, Long.MAX_VALUE - 1))
    }
}
