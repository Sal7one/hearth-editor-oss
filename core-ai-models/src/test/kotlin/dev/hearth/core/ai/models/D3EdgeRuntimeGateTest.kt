package dev.hearth.core.ai.models

import dev.hearth.core.automation.DecisionCandidate
import dev.hearth.core.automation.DecisionRequest
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class D3EdgeRuntimeGateTest {
    @Test fun inconsistentMatrixExtensionsAreDetectedBeforeLoadingLiteRt() {
        assertFalse(Gemma2LocalDecisionBackend.incompatibleVirtualCpu(listOf("asimd", "sme", "sme2")))
        assertFalse(Gemma2LocalDecisionBackend.incompatibleVirtualCpu(listOf("asimd")))
        org.junit.Assert.assertTrue(Gemma2LocalDecisionBackend.incompatibleVirtualCpu(listOf("asimd", "sme2")))
    }

    @Test fun prototypeBuildAloneCannotEnableUnvalidatedInference() {
        assertFalse(D3EdgeRuntime.available())
        val request = DecisionRequest(requestId = "request", projectId = "project", baseRevision = "revision",
            instruction = "Make it monochrome", context = buildJsonObject {},
            candidates = listOf(DecisionCandidate("keep_current", "Keep"), DecisionCandidate("black_white", "Monochrome")))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { D3EdgeRuntime.decide(File("missing"), request) }
        }
    }

    @Test fun unavailableRuntimeStopsBeforeOpeningAPrivatePreview() {
        val missing = File("missing-preview.jpg")
        assertThrows(IllegalStateException::class.java) {
            runBlocking { D3EdgeRuntime.warm(File("missing"), preview = missing) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { D3EdgeRuntime.plan(File("missing"), "{}", preview = missing) }
        }
    }

    @Test fun plansAreBoundedInUtf8BeforeReadingAPreviewOrLoadingNativeCode() {
        fun ask(text: String) = runBlocking {
            D3EdgeRuntime.plan(File("missing"), text, preview = File("missing-preview.jpg"))
        }
        assertThrows(IllegalArgumentException::class.java) { ask("  ") }
        assertThrows(IllegalArgumentException::class.java) { ask("暖".repeat(21_846)) }
        // Exactly 65,536 bytes falls through to the unavailable-runtime check.
        assertThrows(IllegalStateException::class.java) { ask("暖".repeat(21_845) + "!") }
    }
}
