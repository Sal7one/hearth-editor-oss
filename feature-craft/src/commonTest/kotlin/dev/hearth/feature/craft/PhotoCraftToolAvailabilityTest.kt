package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoCraftToolAvailabilityTest {
    @Test
    fun `native disabled target busy and pending placement all prevent parameter edits`() {
        assertTrue(
            photoCraftParametersEnabled(toolEnabled = true, busy = false, placementPending = false)
        )
        assertFalse(
            photoCraftParametersEnabled(toolEnabled = false, busy = false, placementPending = false)
        )
        assertFalse(
            photoCraftParametersEnabled(toolEnabled = true, busy = true, placementPending = false)
        )
        assertFalse(
            photoCraftParametersEnabled(toolEnabled = true, busy = false, placementPending = true)
        )
    }
}
