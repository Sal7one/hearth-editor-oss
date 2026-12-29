package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftLevelsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `native composite defaults are neutral and input white follows black`() {
        assertTrue(photoLevelsIsNeutral(params("{}")))
        val values = photoLevelsValues(params("{\"inBlack\":250,\"inWhite\":10}"))!!
        assertEquals(250f, values["inBlack"])
        assertEquals(252f, values["inWhite"])
        assertFalse(photoLevelsIsNeutral(params("{\"gamma\":0.9}")))
        assertNull(photoLevelsValues(params("{\"gamma\":\"1\"}")))
    }

    @Test
    fun `channel and eyedropper inputs fail closed and peers survive updates`() {
        val complex = params("{\"red\":{\"gamma\":0.8}}")
        assertTrue(photoLevelsHasComplexParameters(complex))
        assertNull(photoLevelsValues(complex))
        assertFalse(photoLevelsIsNeutral(complex))
        assertFalse(photoLevelsIsNeutral(params("{\"target\":\"mask\"}")))
        val old = params("{\"inBlack\":10,\"gamma\":1.5,\"outWhite\":240,\"target\":\"mask\"}")
        val next = photoLevelsUpdate(old, "inBlack", 20.0)!!
        assertEquals(JsonPrimitive(20.0), next["inBlack"])
        assertEquals(old["gamma"], next["gamma"])
        assertEquals(old["outWhite"], next["outWhite"])
        assertEquals(old["target"], next["target"])
        assertNull(photoLevelsUpdate(complex, "gamma", 1.0))
    }
}
