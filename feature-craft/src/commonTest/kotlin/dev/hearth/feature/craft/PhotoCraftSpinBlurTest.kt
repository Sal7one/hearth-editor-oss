package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PhotoCraftSpinBlurTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun `native defaults and unsupported pins`() {
        assertEquals(100, craftDefaultIntensity(PHOTO_SPIN_BLUR))
        assertEquals(PhotoSpinBlurValues(15f, .5f, .5f, .3f, .3f, 0f), photoSpinBlurValues(params("{}")))
        assertNull(photoSpinBlurValues(params("""{"pins":[]}""")))
        assertNull(photoSpinBlurValues(params("""{"blurAngle":361}""")))
        assertNull(photoSpinBlurValues(params("""{"radiusY":"0.3"}""")))
    }

    @Test fun `spin change retains geometry and target`() {
        val initial = params("""{"blurAngle":15,"centerX":0.2,"radiusY":0.3,"layer":7,"target":"mask"}""")
        val changed = photoSpinBlurUpdate(initial, "blurAngle", 30.0)
        assertEquals(JsonPrimitive(30.0), changed["blurAngle"])
        for (key in listOf("centerX", "radiusY", "layer", "target")) assertEquals(initial[key], changed[key])
    }
}
