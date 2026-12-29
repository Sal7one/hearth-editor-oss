package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class PhotoAdjustPanelTest {
    private fun params(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun signedInputSupportsArabicAndDecimalStopsWithoutClampingOrTruncation() {
        assertEquals(-1.25f, photoAdjustNumber("−١٫٢٥", -5f..5f, false))
        assertEquals(0.04f, photoAdjustNumber("+0,04", -5f..5f, false))
        assertEquals(42f, photoAdjustNumber("۴۲", -100f..100f, true))
        assertEquals(-100f, photoAdjustNumber("-100", -100f..0f, true))
        for (bad in listOf("1.5", "101", "-", "0/2", "", "-101", "NaN", "Infinity")) {
            assertNull(photoAdjustNumber(bad, -100f..100f, true))
        }
        assertNull(photoAdjustNumber("1.234", -5f..5f, false))
    }

    @Test fun changingWarmthPreservesTheActiveTemperatureFilterAndProtectsOtherColors() {
        val warm = params("""{"filter":"warming81","density":50,"preserveLuminosity":false}""")
        val adjusted = assertNotNull(photoWarmthUpdate(warm, 37f))
        assertEquals("warming81", adjusted.getValue("filter").jsonPrimitive.content)
        assertEquals(37f, photoWarmthValue(adjusted))
        assertEquals(warm["preserveLuminosity"], adjusted["preserveLuminosity"])
        val switched = assertNotNull(photoWarmthUpdate(warm, -22f))
        assertEquals(-22f, photoWarmthValue(switched))
        assertEquals("cooling80", switched.getValue("filter").jsonPrimitive.content)
        for (other in listOf("""{"color":"#aabbcc"}""", """{"filter":"sepia"}""", """{"other":3}""")) {
            assertNull(photoWarmthValue(params(other)))
            assertNull(photoWarmthUpdate(params(other), 25f))
        }
    }

    @Test fun choosingAFilterPreviewsItImmediatelyAndPreservesExistingDensity() {
        val first = assertNotNull(photoFilterPreset(photoFilterNeutralDefaults(), "deepBlue"))
        assertEquals(PhotoFilterValues("deepBlue", 25f, true, false), photoFilterValues(first))
        val old = params("""{"density":47,"color":"#112233","preserveLuminosity":false}""")
        val next = assertNotNull(photoFilterPreset(old, "sepia"))
        assertEquals(PhotoFilterValues("sepia", 47f, false, false), photoFilterValues(next))
        assertNull(photoFilterPreset(old, "unknown"))
    }

    @Test fun dialAfterUndoDoesNotResurrectTheOtherControlOnTheNativeCommand() {
        val raw = """{"brightness":55,"contrast":-20}"""
        fun current(staged: Boolean) = assertNotNull(photoDialParameters(
            PHOTO_ADJUST_BRIGHTNESS_CONTRAST, raw, staged,
        ) { params("{}") })
        val active = photoBrightnessContrastUpdate(current(true), brightness = 12)
        assertEquals(-20f, photoBrightnessContrastValues(active)?.contrast)
        val undone = photoBrightnessContrastUpdate(current(false), brightness = 12)
        assertEquals(0f, photoBrightnessContrastValues(undone)?.contrast)
        assertNull(photoDialParameters(PHOTO_ADJUST_VIBRANCE, "{", true) { params("{}") })
    }

    @Test fun resetOwnsAllAdjustmentDraftsAndLeavesGeometryAndUnrelatedFiltersAlone() {
        for (key in listOf(PHOTO_AUTO_COLOR, PHOTO_AUTO_TONE, PHOTO_ADJUST_VIBRANCE,
            "$PHOTO_CAMERA_RAW:fade", "$PHOTO_CAMERA_RAW#preset2", "$PHOTO_FILTER_ADJUSTMENT:intensity")) {
            assertTrue(isPhotoAdjustment(key))
        }
        for (key in listOf("image.crop", "filter.blur.gaussian", "type.create", "layer.renameLayer")) {
            assertFalse(isPhotoAdjustment(key))
        }
    }
}
