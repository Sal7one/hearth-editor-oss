package dev.hearth.feature.video

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoDraftNumberFieldTest {
    @Test
    fun inspectorDraftsRejectInvalidAndOutOfRangeNumbers() {
        assertTrue(draftNumberInRange("-3", -60f..12f))
        assertTrue(draftNumberInRange("100", 0f..100f))
        assertFalse(draftNumberInRange("", -60f..12f))
        assertFalse(draftNumberInRange("NaN", -60f..12f))
        assertFalse(draftNumberInRange("Infinity", -60f..12f))
        assertFalse(draftNumberInRange("12.1", -60f..12f))
        assertFalse(draftNumberInRange("-1", 0f..100f))
    }
}
