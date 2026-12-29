package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.*

class CraftVideoPositionTest {
    private fun effects(value: String, keyframes: Int = 0, enabled: Boolean = true) =
        Json.parseToJsonElement(
            """[{"effect":"motion","enabled":$enabled,"params":{"position":{"value":"$value","keyframes":$keyframes}}}]"""
        ).jsonArray

    @Test
    fun snapshotUsesOnlyKnownFiniteNativePixelPositions() {
        val position = CraftVideoPosition(960.0, 540.0)
        assertEquals(CraftVideoPositionSnapshot(position, false),
            craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: 960.0, y: 540.0 })")))
        assertEquals(CraftVideoPositionSnapshot(CraftVideoPosition(-20.5, 30.0), true),
            craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: -2.05e1, y: 30.0 })", 2)))
        assertNull(craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: NaN, y: NaN })")))
        assertNull(craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: 1000001.0, y: 0.0 })")))
        assertNull(craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: 0.0, y: 0.0 })", enabled = false)))
        assertNull(craftVideoPositionSnapshot(effects("Vec2(Vec2 { x: 0.0, y: 0.0 })", keyframes = -1)))
        assertNull(craftVideoPositionSnapshot(null))
        val duplicate = effects("Vec2(Vec2 { x: 0.0, y: 0.0 })")
        assertNull(craftVideoPositionSnapshot(JsonArray(duplicate + duplicate)))
    }

    @Test
    fun commandCarriesTheExactClipAndTwoPixelCoordinates() {
        val point = CraftVideoPosition(960.25, 540.0)
        val raw = craftVideoPositionParameters("42", point)!!
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals(42, body.getValue("clip").jsonPrimitive.int)
        assertEquals("motion", body.getValue("effect").jsonPrimitive.content)
        assertEquals("position", body.getValue("param").jsonPrimitive.content)
        assertEquals(listOf(960.25, 540.0), body.getValue("value").jsonArray.map { it.jsonPrimitive.double })
        assertEquals(point, craftVideoPositionDraft(raw, "42"))
        assertEquals(CraftVideoPosition(950.25, 540.0), craftVideoPositionMove(point, -10.0, 0.0))
    }

    @Test
    fun invalidPositionsAndUnrelatedDraftsAreRefused() {
        assertNull(craftVideoPositionParameters("0", CraftVideoPosition(0.0, 0.0)))
        assertNull(craftVideoPositionParameters("42", CraftVideoPosition(Double.NaN, 0.0)))
        assertNull(craftVideoPositionParameters("42", CraftVideoPosition(1000001.0, 0.0)))
        assertNull(craftVideoPositionMove(CraftVideoPosition(1000000.0, 0.0), 1.0, 0.0))
        assertNull(craftVideoPositionDraft("not-json", "42"))
        assertNull(craftVideoPositionDraft("""{"clip":42,"effect":"motion","param":"rotation","value":50}""", "42"))
        assertNull(craftVideoPositionDraft("""{"clip":42,"effect":"motion","param":"position","value":[1,2],"keyframe":true}""", "42"))
        assertNull(craftVideoPositionDraft("""{"clip":"42","effect":"motion","param":"position","value":[1,2]}""", "42"))
        assertNull(craftVideoPositionDraft("""{"clip":42,"effect":"motion","param":"position","value":["1",2]}""", "42"))
    }
}
