package dev.hearth.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HearthRulerTickLabelTest {
    @Test
    fun rightEdgeTickMovesItsLabelInsideTheCanvas() {
        assertEquals(72f, rulerLabelLeft(101f, 28f, 100f))
        assertEquals(3f, rulerLabelLeft(3f, 28f, 100f))
    }

    @Test
    fun labelsThatCannotFitAreSkipped() {
        assertNull(rulerLabelLeft(100f, 101f, 100f))
        assertNull(rulerLabelLeft(Float.NaN, 28f, 100f))
    }
}
