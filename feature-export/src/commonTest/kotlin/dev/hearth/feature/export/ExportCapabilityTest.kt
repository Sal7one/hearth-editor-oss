package dev.hearth.feature.export

import dev.hearth.core.model.ExportConfiguration
import dev.hearth.core.model.ExportFormat
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportCapabilityTest {
    private val ready = ExportState(projectTitle = "Fixture", canExport = true)

    @Test
    fun defaultScreenNeverStartsAnUnconfiguredExport() {
        assertFalse(ExportState(projectTitle = "Fixture").canSubmit)
        assertTrue(ready.canSubmit)
    }

    @Test
    fun requestedSettingsDoNotImplyBackendSupport() {
        assertFalse(ready.copy(shape = ExportShape.VERTICAL).canSubmit)
        assertFalse(ready.copy(quality = ExportQuality.HIGH).canSubmit)
        assertFalse(ready.copy(configuration = ExportConfiguration(ExportFormat.WAV)).canSubmit)
        assertTrue(
            ready
                .copy(shape = ExportShape.VERTICAL, availableShapes = setOf(ExportShape.VERTICAL))
                .canSubmit
        )
    }

    @Test
    fun busyOrInvalidExportMustNotBeSubmittedAgain() {
        assertFalse(ready.copy(exporting = true).canSubmit)
        assertFalse(ready.copy(error = "Missing source file").canSubmit)
    }
}
