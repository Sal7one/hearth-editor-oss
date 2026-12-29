package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftColorLookupTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `none is neutral but unknown and externally sourced lookups are never discarded`() {
        assertEquals(PhotoColorLookup("none", "trilinear", false), photoLookupValues(params("{}")))
        assertTrue(photoLookupIsNeutral(params("{\"lut\":\"none\",\"dither\":true}")))
        assertFalse(photoLookupIsNeutral(params("{\"lut\":\"warm\"}")))
        assertFalse(photoLookupIsNeutral(params("{\"lut\":\"none\",\"target\":\"mask\"}")))
        assertNull(photoLookupValues(params("{\"lut\":\"not-a-built-in\"}")))
        assertNull(photoLookupValues(params("{\"lut\":\"none\",\"file\":\"custom.cube\"}")))
        assertFalse(photoLookupIsNeutral(params("{\"lut\":\"none\",\"data\":\"custom table\"}")))
        assertNull(photoLookupValues(params("{\"tetrahedral\":true}")))
        assertNull(photoLookupValues(params("{\"dither\":\"false\"}")))
    }

    @Test
    fun `selecting one builtin retains interpolation and native target`() {
        val old = params("{\"lut\":\"cool\",\"interpolation\":\"tetrahedral\",\"target\":\"mask\"}")
        val next = photoLookupUpdate(old, lut = "warm")!!
        assertEquals(JsonPrimitive("warm"), next["lut"])
        assertEquals(old["interpolation"], next["interpolation"])
        assertEquals(old["target"], next["target"])
        assertNull(photoLookupUpdate(params("{\"file\":\"custom.cube\"}"), lut = "warm"))
        assertNull(photoLookupUpdate(old, lut = "not-real"))
    }
}
