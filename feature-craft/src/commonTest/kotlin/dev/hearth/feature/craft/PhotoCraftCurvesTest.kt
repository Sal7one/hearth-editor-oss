package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftCurvesTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `identity and one supported midpoint map to native curve parameters`() {
        val empty = params("{}")
        assertTrue(photoCurvesIsNeutral(empty))
        val raised = photoCurvesUpdate(empty, 160)!!
        assertEquals(params("{\"points\":[[0,0],[128,160],[255,255]]}"), raised)
        assertEquals(160f, photoCurvesMidpoint(raised))
        assertFalse(photoCurvesIsNeutral(raised))
        assertTrue(photoCurvesIsNeutral(photoCurvesUpdate(raised, 128)!!))
    }

    @Test
    fun `custom channels pencil and arbitrary points cannot be reset as neutral`() {
        val channel = params("{\"red\":[[0,0],[255,255]]}")
        val custom = params("{\"points\":[[0,0],[64,70],[255,255]]}")
        assertNull(photoCurvesMidpoint(channel))
        assertNull(photoCurvesUpdate(channel, 128))
        assertNull(photoCurvesMidpoint(custom))
        assertFalse(photoCurvesIsNeutral(custom))
        assertNull(photoCurvesMidpoint(params("{\"pencil\":true}")))
        assertFalse(photoCurvesIsNeutral(params("{\"target\":\"mask\"}")))
        val target = params("{\"target\":\"mask\"}")
        assertEquals(JsonPrimitive("mask"), photoCurvesUpdate(target, 140)!!["target"])
    }
}
