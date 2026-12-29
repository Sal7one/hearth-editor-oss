package dev.hearth.feature.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class CropFieldLayoutTest {
    @Test
    fun phoneUsesLegiblePairsAndLargeTextUsesOneFieldPerRow() {
        assertEquals(2, cropFieldColumns(358f, 1f))
        assertEquals(1, cropFieldColumns(358f, 2f))
        assertEquals(1, cropFieldColumns(280f, 1f))
    }

    @Test
    fun tabletCanShowAllFourFieldsWithoutNarrowColumns() {
        assertEquals(4, cropFieldColumns(760f, 1f))
        assertEquals(2, cropFieldColumns(760f, 2f))
    }
}
