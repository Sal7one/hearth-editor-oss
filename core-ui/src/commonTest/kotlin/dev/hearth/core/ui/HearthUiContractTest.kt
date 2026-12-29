package dev.hearth.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HearthUiContractTest {
    private fun contrast(a: Color, b: Color): Float =
        (max(a.luminance(), b.luminance()) + .05f) / (min(a.luminance(), b.luminance()) + .05f)

    @Test
    fun textAndActionPairsRetainAccessibleContrast() {
        assertTrue(contrast(HearthColors.textPrimary, HearthColors.background) > 7f)
        assertTrue(contrast(HearthColors.textSecondary, HearthColors.surface2) > 7f)
        assertTrue(contrast(HearthColors.textTertiary, HearthColors.surface2) > 4.5f)
        assertTrue(contrast(HearthColors.onEmber, HearthColors.ember) > 7f)
        assertTrue(contrast(HearthColors.danger, HearthColors.surface2) > 4.5f)
    }

    @Test
    fun everyIconBuildsAsGeometry() {
        HearthIconName.entries.forEach { name ->
            val vector = HearthIcons[name]
            assertEquals(24f, vector.viewportWidth)
            assertEquals(24f, vector.viewportHeight)
            assertTrue(vector.root.size > 0, "$name has no path")
        }
        assertTrue(HearthIcons[HearthIconName.Back].autoMirror)
        assertTrue(!HearthIcons[HearthIconName.Play].autoMirror)
    }

    @Test
    fun sliderQuantizationClampsAndRejectsInvalidData() {
        assertEquals(-2f, hearthQuantizeSlider(-10f, -2f..2f, .05f))
        assertEquals(2f, hearthQuantizeSlider(10f, -2f..2f, .05f))
        assertEquals(.35f, hearthQuantizeSlider(.349f, -2f..2f, .05f), .00001f)
        assertEquals(0f, hearthQuantizeSlider(.001f, -2f..2f, .05f), .00001f)
        assertFailsWith<IllegalArgumentException> { hearthQuantizeSlider(Float.NaN, 0f..1f, .1f) }
        assertFailsWith<IllegalArgumentException> { hearthQuantizeSlider(0f, 0f..1f, 0f) }
    }

    @Test
    fun numericExpressionIsIsolatedAsAWhole() {
        assertEquals("\u20660.51–1.73\u2069", hearthLtrIsolate("0.51–1.73"))
    }
}
