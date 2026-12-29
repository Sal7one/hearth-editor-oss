package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.craft.CraftCommand
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class CraftVideoAssistantCoordinatorTest {
    private val frame = 8_467_200_000L
    private val inspection = """{
        "revision":4,"activeSequence":23,"root":{"children":[{"item":101,"type":"Movie"}]},
        "sequence":{"id":23,"settings":{"frame_rate":{"num":30,"den":1}},
        "duration":${frame * 90},"playhead":${frame * 30},"selection":[100],
        "transitionSelection":[],"gapSelection":null,
        "video":[{"id":2,"enabled":true,"locked":false,
          "items":[{"clip":100,"item":101,"start":0,"duration":${frame * 90},"enabled":true,"link":null}],
          "transitions":[]}],"audio":[]}}
    """

    private class Gate : CraftVideoAssistantEditorGate {
        var held = false
        override suspend fun <T> exclusive(block: suspend () -> T): T {
            check(!held)
            held = true
            return try { block() } finally { held = false }
        }
    }

    private class Port(val gate: Gate, var inspection: String) : CraftVideoAssistantPort<String> {
        override val identity = CraftVideoAssistantIdentity("build", "project", "session")
        var active = true
        var failApply = false
        var applications = 0
        var commands = listOf(command("timeline.razor"), command("timeline.trim"))
        var lastEdits: List<CraftProposedEdit> = emptyList()
        var previewEdits: List<CraftProposedEdit> = emptyList()
        var lastRevision: ULong? = null
        override fun isCurrent() = active
        override suspend fun inspect(): String { check(gate.held); return inspection }
        override suspend fun commands(): List<CraftCommand> { check(gate.held); return commands }
        override suspend fun frame(time: Long): String { check(gate.held); return "before:$time" }
        override suspend fun preview(edits: List<CraftProposedEdit>, revision: ULong, time: Long): String {
            check(gate.held)
            check(revision == 4uL)
            previewEdits = edits
            return "after:${edits.joinToString(",") { it.commandId }}:$time"
        }
        override suspend fun apply(edits: List<CraftProposedEdit>, revision: ULong): String {
            check(gate.held)
            applications++
            lastEdits = edits
            lastRevision = revision
            if (failApply) error("Uncertain native result")
            return "committed"
        }
        companion object {
            fun command(id: String, enabled: Boolean = true) = CraftCommand(
                id, id, listOf("Timeline"), "{}", enabled, if (enabled) null else "Unavailable", true, true,
            )
        }
    }

    private suspend fun rejected(block: suspend () -> Unit) {
        var rejected = false
        try { block() } catch (_: IllegalArgumentException) { rejected = true }
        catch (_: IllegalStateException) { rejected = true }
        assertTrue("Expected the unsafe action to be refused", rejected)
    }

    @Test
    fun filmPresetIsOneStepAndThreeNativeCommandsEvenOnPreviouslyGradedClips() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection.replace("\"link\":null}",
            """ "link":null,"effects":[{"effect":"motion"},{"effect":"lumetri"}]}"""))
        port.commands = listOf(Port.command("effects.apply"), Port.command("effects.setParam"))
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("Give this clip a warm film look", "look-test")
        val filmLooks = offer.candidates.filter { it.id.startsWith("video.look.") }
        assertEquals(8, filmLooks.size)
        val candidate = filmLooks.single { it.id == "video.look.warm_film" }
        val steps = candidate.reviewSteps()
        assertEquals(1, steps.size)
        assertEquals(emptySet<Int>(), candidate.reviewCommandIndices(listOf(steps.single().copy(enabled = false))))
        val indices = candidate.reviewCommandIndices(steps)
        assertEquals(setOf(0, 1, 2), indices)
        rejected { coordinator.preview(offer, candidate.id, setOf(1, 2)) }
        assertTrue(port.previewEdits.isEmpty())
        val review = coordinator.preview(offer, candidate.id, indices)
        assertEquals(listOf("effects.apply", "effects.setParam", "effects.setParam"), port.previewEdits.map { it.commandId })
        assertEquals("2", port.previewEdits[1].parameters["effect"].toString())
        assertEquals(0, port.applications)
        assertEquals("committed", coordinator.apply(offer, review, true))
        assertEquals(port.previewEdits, port.lastEdits)
        rejected { coordinator.apply(offer, review, true) }
    }

    @Test
    fun rankingOfferReceivesFilteredUiContextWithoutWeakeningGate() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection)
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val ui = buildJsonObject { put("editor", "VIDEO"); put("path", "/private/video.mp4") }
        val offer = coordinator.prepare("split", "request-ui", ui)
        val context = offer.decisionOffer.request.context.toString()
        assertTrue(context.contains("VIDEO"))
        assertFalse(context.contains("private"))
        assertEquals(0, port.applications)
        port.active = false
        rejected { coordinator.preview(offer, "video.split.playhead") }
    }

    @Test
    fun effectCandidateRequiresPreviewAndExplicitApplyAndIsBoundToInspection() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection.replace("\"link\":null}", "\"link\":null,\"effects\":[]}"))
        port.commands = port.commands + Port.command("effects.apply")
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("black and white", "effect-request")
        val candidate = offer.candidates.single { it.id == "video.effect.black_white" }
        assertEquals("effects.apply", candidate.edits.single().commandId)
        val review = coordinator.preview(offer, candidate.id)
        rejected { coordinator.apply(offer, review, false) }
        assertEquals(0, port.applications)
        assertEquals("committed", coordinator.apply(offer, review, true))
        assertEquals(1, port.applications)
        rejected { coordinator.apply(offer, review, true) }

        val other = coordinator.prepare("invert", "second-effect-request")
        port.inspection = port.inspection.replace("\"effects\":[]", "\"effects\":[{\"effect\":\"invert\"}]")
        rejected { coordinator.preview(other, "video.effect.invert") }
        assertEquals(1, port.applications)
    }

    @Test
    fun combinedEditPreviewsBothCommandsAndOnlyAppliesTheReviewedOrder() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection.replace("\"link\":null}", "\"link\":null,\"effects\":[]}"))
        port.commands = port.commands + Port.command("effects.apply")
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("black and white then split", "combined-request")
        val review = coordinator.preview(offer, "video.effect_split.black_white")
        assertEquals(listOf("effects.apply", "timeline.razor"), port.previewEdits.map { it.commandId })
        assertEquals(listOf(frame * 30, frame * 60), review.impact.proposed.map { it.duration })
        rejected { coordinator.apply(offer, review, false) }
        assertEquals(0, port.applications)
        assertEquals("committed", coordinator.apply(offer, review, true))
        assertEquals(port.previewEdits, port.lastEdits)
        rejected { coordinator.apply(offer, review, true) }
        assertEquals(1, port.applications)
    }

    @Test
    fun reviewRequiresExplicitApplyAndCannotBeReplayed() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection)
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("split the selected clip", "request-1")
        assertEquals(0, port.applications)
        val review = coordinator.preview(offer, "video.split.playhead")
        assertEquals("before:${frame * 30}", review.before)
        assertEquals("after:timeline.razor:${frame * 30}", review.after)
        assertEquals(frame * 90, review.impact.before.duration)
        assertEquals(listOf(frame * 30, frame * 60), review.impact.proposed.map { it.duration })
        rejected { coordinator.apply(offer, review, false) }
        assertEquals(0, port.applications)
        assertEquals("committed", coordinator.apply(offer, review, true))
        assertEquals("timeline.razor", port.lastEdits.single().commandId)
        assertEquals(4uL, port.lastRevision)
        rejected { coordinator.apply(offer, review, true) }
        assertEquals(1, port.applications)
    }

    @Test
    fun changedTimelineOrClosedSessionRejectsPreviewAndApply() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection)
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("split", "request-1")
        val review = coordinator.preview(offer, "video.split.playhead")
        port.inspection = inspection.replace("\"playhead\":${frame * 30}", "\"playhead\":${frame * 31}")
        rejected { coordinator.preview(offer, "video.split.playhead") }
        rejected { coordinator.apply(offer, review, true) }
        port.inspection = inspection
        port.active = false
        rejected { coordinator.apply(offer, review, true) }
        assertEquals(0, port.applications)
    }

    @Test
    fun changedRegistryDifferentOfferAndUnknownCandidateAreRejected() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection)
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val first = coordinator.prepare("split", "request-1")
        val review = coordinator.preview(first, "video.split.playhead")
        val second = coordinator.prepare("split", "request-2")
        rejected { coordinator.apply(second, review, true) }
        rejected { coordinator.preview(first, "keep_current") }
        rejected { coordinator.preview(first, "model-invented-command") }
        port.commands = listOf(Port.command("timeline.razor", false), Port.command("timeline.trim"))
        rejected { coordinator.apply(first, review, true) }
        assertEquals(0, port.applications)
    }

    @Test
    fun failedNativeApplyRequiresFreshReview() = runBlocking {
        val gate = Gate()
        val port = Port(gate, inspection)
        val coordinator = CraftVideoAssistantCoordinator(gate, port)
        val offer = coordinator.prepare("split", "request-1")
        val review = coordinator.preview(offer, "video.split.playhead")
        port.failApply = true
        rejected { coordinator.apply(offer, review, true) }
        port.failApply = false
        rejected { coordinator.apply(offer, review, true) }
        assertEquals(1, port.applications)
    }
}
