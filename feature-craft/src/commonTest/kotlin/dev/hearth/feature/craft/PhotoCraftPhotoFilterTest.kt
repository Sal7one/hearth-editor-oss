package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftPhotoFilterTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `new editor adjustment starts neutral while native defaults are retained`() {
        assertEquals(PhotoFilterValues("warming85", 25f, true, false), photoFilterValues(params("{}")))
        assertTrue(photoFilterIsNeutral(photoFilterNeutralDefaults()))
        assertFalse(photoFilterIsNeutral(params("{}")))
        assertTrue(photoFilterIsNeutral(params("""{"density":-5,"filter":"cooling80"}""")))
        assertFalse(photoFilterIsNeutral(params("""{"density":0,"filter":"unknown"}""")))
        assertFalse(photoFilterIsNeutral(params("""{"density":0,"color":"bad"}""")))
        assertNull(photoFilterValues(params("""{"preserveLuminosity":"true"}""")))
    }

    @Test fun `preset selection explicitly replaces custom color while retaining density and preserve`() {
        val initial = params("""{"filter":"warming85","color":"#aabbcc","density":45,"preserveLuminosity":false}""")
        val preset = photoFilterUpdate(initial, "filter", JsonPrimitive("cooling80"), choosePreset = true)
        assertEquals(JsonPrimitive("cooling80"), preset["filter"])
        assertNull(preset["color"])
        assertEquals(initial["density"], preset["density"])
        assertEquals(initial["preserveLuminosity"], preset["preserveLuminosity"])
        val density = photoFilterUpdate(initial, "density", JsonPrimitive(10))
        assertEquals(initial["color"], density["color"])
    }
}
