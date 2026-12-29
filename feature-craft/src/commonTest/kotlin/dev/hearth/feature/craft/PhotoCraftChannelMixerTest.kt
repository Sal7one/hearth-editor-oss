package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PhotoCraftChannelMixerTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `identity is neutral and unsupported configurations fail closed`() {
        assertTrue(photoChannelMixerIsNeutral(params("{}")))
        assertTrue(photoChannelMixerIsNeutral(params("""{"red":[100,0,0,0],"monochrome":false}""")))
        assertFalse(photoChannelMixerIsNeutral(params("""{"monochrome":true}""")))
        assertFalse(photoChannelMixerIsNeutral(params("""{"gray":[40,40,20,0]}""")))
        assertFalse(photoChannelMixerIsNeutral(params("""{"red":[100,0,0]}""")))
        assertNull(photoChannelMixerValues(params("""{"blue":[0,0,"100",0]}""")))
    }

    @Test fun `editing one output retains other channel values`() {
        val initial = params("""{"red":[80,10,0,0],"green":[0,100,0,0]}""")
        val changed = photoChannelMixerUpdate(initial, 2, 0, 15)!!
        assertEquals(initial["red"], changed["red"])
        assertEquals(initial["green"], changed["green"])
        assertEquals(15f, changed["blue"]!!.jsonArray[0].jsonPrimitive.content.toFloat())
        assertFalse(photoChannelMixerIsNeutral(changed))
    }
}
