package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.*

class CraftVideoRotationTest {
    @Test
    fun nativeSnapshotDistinguishesStaticAndKeyframedMotion() {
        fun effects(value: String, keyframes: Int, enabled: Boolean = true) =
            Json.parseToJsonElement(
                """[{"effect":"motion","enabled":$enabled,"params":{"rotation":{"value":"$value","keyframes":$keyframes}}}]"""
            ).jsonArray
        assertEquals(CraftVideoRotationSnapshot(0f, false), craftVideoRotationSnapshot(effects("Float(0.0)", 0)))
        assertEquals(CraftVideoRotationSnapshot(-45f, true), craftVideoRotationSnapshot(effects("Float(-4.5e1)", 2)))
        assertNull(craftVideoRotationSnapshot(effects("Float(30.0)", 0, enabled = false)))
        assertNull(craftVideoRotationSnapshot(effects("Double(30.0)", 0)))
        assertNull(craftVideoRotationSnapshot(effects("Float(NaN)", 0)))
        assertNull(craftVideoRotationSnapshot(effects("Float(360.0)", 0)))
        assertNull(craftVideoRotationSnapshot(effects("Float(30.0)", -1)))
        assertNull(craftVideoRotationSnapshot(null))
        val duplicate = effects("Float(0.0)", 0)
        assertNull(craftVideoRotationSnapshot(JsonArray(duplicate + duplicate)))
    }

    @Test
    fun rotationCommandTargetsTheExactClipAndNativeMotionParameter() {
        val raw = craftVideoRotationParameters("42", -90f)!!
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals(42, body.getValue("clip").jsonPrimitive.int)
        assertEquals("motion", body.getValue("effect").jsonPrimitive.content)
        assertEquals("rotation", body.getValue("param").jsonPrimitive.content)
        assertEquals(-90f, body.getValue("value").jsonPrimitive.float)
        assertEquals(-90f, craftVideoRotationDraft(raw, "42"))
    }

    @Test
    fun invalidRotationCannotBecomeANativeCommand() {
        assertNull(craftVideoRotationParameters("0", 0f))
        assertNull(craftVideoRotationParameters("bad", 0f))
        assertNull(craftVideoRotationParameters("42", Float.NaN))
        assertNull(craftVideoRotationParameters("42", 181f))
        assertNull(craftVideoRotationDraft("not-json", "42"))
    }

    @Test
    fun differentClipEffectAndKeyframeDraftsAreNotOverwritten() {
        assertNull(craftVideoRotationDraft(craftVideoRotationParameters("42", 90f), "43"))
        assertNull(craftVideoRotationDraft("""{"clip":42,"effect":"opacity","param":"opacity","value":50}""", "42"))
        assertNull(craftVideoRotationDraft("""{"clip":42,"effect":"motion","param":"rotation","value":50,"keyframe":true}""", "42"))
        assertNull(craftVideoRotationDraft("""{"clip":"42","effect":"motion","param":"rotation","value":50}""", "42"))
        assertNull(craftVideoRotationDraft("""{"clip":42,"effect":"motion","param":"rotation","value":"50"}""", "42"))
    }
}
