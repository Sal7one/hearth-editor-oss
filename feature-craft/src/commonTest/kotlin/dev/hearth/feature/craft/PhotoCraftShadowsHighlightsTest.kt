package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftShadowsHighlightsTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `native missing defaults are not neutral while Hearth starts with no effect`() {
        val defaults = photoShadowsHighlightsValues(params("{}"))!!
        assertEquals(35f, defaults["shadowAmount"])
        assertEquals(0.01f, defaults["blackClip"])
        assertFalse(photoShadowsHighlightsIsNeutral(params("{}")))
        val neutral = photoShadowsHighlightsNeutralDefaults()
        assertTrue(photoShadowsHighlightsIsNeutral(neutral))
        assertFalse(
            photoShadowsHighlightsIsNeutral(
                photoShadowsHighlightsUpdate(neutral, "shadowAmount", 10.0)!!
            )
        )
        assertFalse(
            photoShadowsHighlightsIsNeutral(
                photoShadowsHighlightsUpdate(neutral, "whiteClip", 0.01)!!
            )
        )
    }

    @Test
    fun `invalid or unrepresented fields fail closed and updates preserve peer settings`() {
        assertNull(photoShadowsHighlightsValues(params("{\"shadowAmount\":\"0\"}")))
        assertFalse(photoShadowsHighlightsIsNeutral(params("{\"shadowAmount\":\"0\"}")))
        val neutral = photoShadowsHighlightsNeutralDefaults()
        val withTarget = params(neutral.toString().dropLast(1) + ",\"target\":\"mask\"}")
        assertFalse(photoShadowsHighlightsIsNeutral(withTarget))
        val changed = photoShadowsHighlightsUpdate(withTarget, "highlightRadius", 50.0)!!
        assertEquals(JsonPrimitive(50.0), changed["highlightRadius"])
        assertEquals(JsonPrimitive("mask"), changed["target"])
        assertEquals(withTarget["shadowTone"], changed["shadowTone"])
        assertNull(photoShadowsHighlightsUpdate(withTarget, "invalid", 1.0))
    }
}
