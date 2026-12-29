package dev.hearth.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ModelContractTest {
    @Test
    fun workflowRoundTripHasExplicitCapabilitiesAndNoExecutableStep() {
        val workflow =
            WorkflowDefinition(
                "w",
                "Trim and export",
                listOf(
                    WorkflowStep.TrimVideo("trim", 510_000, 1_730_000),
                    WorkflowStep.ExportMedia("export", ExportConfiguration(ExportFormat.MP4)),
                ),
            )
        val encoded = Json.encodeToString(workflow)
        assertEquals(workflow, Json.decodeFromString<WorkflowDefinition>(encoded))
        assertEquals(setOf("video.trim", "export.mp4"), workflow.requiredCapabilities)
        assertEquals(setOf("export.mp4"), workflow.missingCapabilities(setOf("video.trim")))
        assertFalse(encoded.contains("requiredCapabilities"))
        assertFailsWith<IllegalArgumentException> {
            Json.decodeFromString<WorkflowDefinition>(
                """{"id":"w","name":"Unsafe","steps":[{"type":"shell","id":"s","command":"echo x"}]}"""
            )
        }
    }

    @Test
    fun rejectsAmbiguousPathsRangesAndConfigurations() {
        listOf("/absolute", "assets/../project.json", "https://example.test/a", "a\\b", "a\u0000b")
            .forEach { path ->
                assertFailsWith<IllegalArgumentException> {
                    ProjectSummary("p", "Photo", MediaProjectKind.PHOTO, path, 0, 0)
                }
            }
        assertFailsWith<IllegalArgumentException> { WorkflowStep.TrimVideo("trim", 10, 10) }
        assertFailsWith<IllegalArgumentException> { CanvasSpec(0, 100) }
        assertFailsWith<IllegalArgumentException> {
            ExportConfiguration(ExportFormat.PNG, frameRate = FrameRate(30))
        }
        val step = WorkflowStep.TrimVideo("same", 0, 100)
        assertFailsWith<IllegalArgumentException> {
            WorkflowDefinition("w", "Duplicate steps", listOf(step, step))
        }
    }

    @Test
    fun successAndReviewStatusesRequireEvidenceFields() {
        assertFailsWith<IllegalArgumentException> {
            JobRecord(
                "job",
                JobKind.EXPORT,
                "Export",
                0,
                state = JobState.SUCCEEDED,
                progress = 1.0,
            )
        }
        val workflow = WorkflowDefinition("w", "Trim", listOf(WorkflowStep.TrimVideo("s", 0, 100)))
        assertFailsWith<IllegalArgumentException> {
            AutomationProposal(
                "proposal",
                "project",
                "rev1",
                workflow,
                0,
                ProposalStatus.ACCEPTED,
                "rev2",
                1,
            )
        }
    }
}
