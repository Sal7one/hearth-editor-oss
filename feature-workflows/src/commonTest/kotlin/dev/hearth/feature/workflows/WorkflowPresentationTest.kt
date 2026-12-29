package dev.hearth.feature.workflows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkflowPresentationTest {
    @Test
    fun reviewTimesDoNotRoundAwayMicrosecondsOrOverflow() {
        assertEquals("0", formatWorkflowTime(0))
        assertEquals("0.000001", formatWorkflowTime(1))
        assertEquals("1.73", formatWorkflowTime(1_730_000))
        assertEquals("9223372036854.775807", formatWorkflowTime(Long.MAX_VALUE))
        assertEquals("\u20661.73–2\u2069", isolateStudioValue("1.73–2"))
    }

    @Test
    fun formValidationMatchesPersistableNameAndCanvasBounds() {
        assertFalse(validStudioName(" \n "))
        assertTrue(validStudioName("  قالب صورة  "))
        assertTrue(validStudioName("中".repeat(1024)))
        assertFalse(validStudioName("中".repeat(1025)))
        assertEquals(1, templateDimension("1"))
        assertEquals(32768, templateDimension("32768"))
        listOf("0", "32769", "1.5", "NaN", "999999999999999999999").forEach {
            assertNull(templateDimension(it))
        }
    }
}
