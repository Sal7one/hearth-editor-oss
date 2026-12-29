package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonPrimitive

class PhotoCraftParameterDefaultsTest {
    @Test
    fun `blur inspector reflects native defaults omitted from command descriptions`() {
        assertEquals(
            JsonPrimitive("spin"),
            photoCraftParameterDefault("filter.blur.radialBlur", "method"),
        )
        assertEquals(
            JsonPrimitive("high"),
            photoCraftParameterDefault("filter.blur.smartBlur", "quality"),
        )
        assertEquals(
            JsonPrimitive("normal"),
            photoCraftParameterDefault("filter.blur.smartBlur", "mode"),
        )
        assertEquals(
            JsonPrimitive("hexagon"),
            photoCraftParameterDefault("filter.blur.lensBlur", "shape"),
        )
        assertEquals(
            JsonPrimitive("none"),
            photoCraftParameterDefault("filter.blur.lensBlur", "depthMap"),
        )
        assertEquals(
            JsonPrimitive("uniform"),
            photoCraftParameterDefault("filter.blur.lensBlur", "distribution"),
        )
        assertNull(photoCraftParameterDefault("image.adjustments.blackWhite", "mode"))
    }
}
