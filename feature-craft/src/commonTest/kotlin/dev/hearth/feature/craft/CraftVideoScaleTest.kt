package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.*

class CraftVideoScaleTest {
    private fun effects(scale: String, keyframes: Int = 0, uniform: String = "Bool(true)", enabled: Boolean = true) =
        Json.parseToJsonElement(
            """[{"effect":"motion","enabled":$enabled,"params":{"scale":{"value":"$scale","keyframes":$keyframes},"uniform_scale":{"value":"$uniform","keyframes":0}}}]"""
        ).jsonArray

    @Test
    fun snapshotPreservesNativePercentAndKeyframeAndUniformState() {
        assertEquals(CraftVideoScaleSnapshot(100f, false, true), craftVideoScaleSnapshot(effects("Float(100.0)")))
        assertEquals(CraftVideoScaleSnapshot(0f, false, true), craftVideoScaleSnapshot(effects("Float(0.0)")))
        assertEquals(CraftVideoScaleSnapshot(10000f, true, false), craftVideoScaleSnapshot(effects("Float(1e4)", 2, "Bool(false)")))
        assertNull(craftVideoScaleSnapshot(effects("Float(100.0)", enabled = false)))
        assertNull(craftVideoScaleSnapshot(effects("Float(100.0)", uniform = "unknown")))
        assertNull(craftVideoScaleSnapshot(effects("Float(NaN)")))
        assertNull(craftVideoScaleSnapshot(effects("Float(10001.0)")))
        assertNull(craftVideoScaleSnapshot(effects("Float(100.0)", keyframes = -1)))
        val animatedUniform = Json.parseToJsonElement(
            """[{"effect":"motion","enabled":true,"params":{"scale":{"value":"Float(100.0)","keyframes":0},"uniform_scale":{"value":"Bool(true)","keyframes":1}}}]"""
        ).jsonArray
        assertNull(craftVideoScaleSnapshot(animatedUniform))
        val missingUniform = Json.parseToJsonElement(
            """[{"effect":"motion","enabled":true,"params":{"scale":{"value":"Float(100.0)","keyframes":0}}}]"""
        ).jsonArray
        assertNull(craftVideoScaleSnapshot(missingUniform))
        assertNull(craftVideoScaleSnapshot(null))
        val duplicate = effects("Float(100.0)")
        assertNull(craftVideoScaleSnapshot(JsonArray(duplicate + duplicate)))
    }

    @Test
    fun commandUsesFilmCraftPercentAndExactSelectedClip() {
        val raw = craftVideoScaleParameters("42", 125.5f)!!
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals(42, body.getValue("clip").jsonPrimitive.int)
        assertEquals("motion", body.getValue("effect").jsonPrimitive.content)
        assertEquals("scale", body.getValue("param").jsonPrimitive.content)
        assertEquals(125.5f, body.getValue("value").jsonPrimitive.float)
        assertEquals(125.5f, craftVideoScaleDraft(raw, "42"))
        assertEquals(0f, craftVideoScaleDraft(craftVideoScaleParameters("42", 0f), "42"))
        assertEquals(10000f, craftVideoScaleDraft(craftVideoScaleParameters("42", 10000f), "42"))
    }

    @Test
    fun invalidOrUnrelatedDraftsAreNeverOverwritten() {
        assertNull(craftVideoScaleParameters("0", 100f))
        assertNull(craftVideoScaleParameters("42", Float.NaN))
        assertNull(craftVideoScaleParameters("42", -1f))
        assertNull(craftVideoScaleParameters("42", 10001f))
        assertNull(craftVideoScaleDraft("not-json", "42"))
        assertNull(craftVideoScaleDraft(craftVideoScaleParameters("42", 100f), "43"))
        assertNull(craftVideoScaleDraft("""{"clip":42,"effect":"motion","param":"rotation","value":50}""", "42"))
        assertNull(craftVideoScaleDraft("""{"clip":42,"effect":"motion","param":"scale","value":50,"keyframe":true}""", "42"))
        assertNull(craftVideoScaleDraft("""{"clip":"42","effect":"motion","param":"scale","value":50}""", "42"))
    }
}
