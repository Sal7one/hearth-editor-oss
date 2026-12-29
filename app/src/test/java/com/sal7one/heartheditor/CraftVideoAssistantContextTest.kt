package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftBackend
import dev.hearth.craft.CraftCommand
import org.junit.Assert.*
import org.junit.Test

class CraftVideoAssistantContextTest {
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

    private fun command(id: String, enabled: Boolean = true) = CraftCommand(
        id, id, listOf("Timeline"), "{}", enabled, if (enabled) null else "Unavailable", true, true,
    )
    private fun capture(
        raw: String = inspection,
        commands: List<CraftCommand> = listOf(command("timeline.razor"), command("timeline.trim")),
        session: String = "session-1",
        project: String = "project-1",
        engine: String = "build-1",
    ) = CraftVideoAssistantContextAdapter.capture(engine, project, session, raw, commands, raw)
    private fun ready(result: CraftVideoContextCapture) = (result as CraftVideoContextCapture.Ready).context

    @Test
    fun capturesTimelineIdentityAndNativeCapabilityStatus() {
        val context = ready(capture(commands = listOf(command("timeline.trim", false), command("timeline.razor"))))
        assertEquals(CraftBackend.VIDEO, context.catalog.backend)
        assertEquals("4", context.catalog.revision)
        assertTrue(context.catalog.contextToken.contains(":23:2:100:101:"))
        assertEquals(64, context.inspectionDigest.length)
        assertFalse(context.catalog.capabilities.single { it.id == "timeline.trim" }.enabled)
    }

    @Test
    fun rejectsInconsistentUnsafeAndInvalidCaptures() {
        assertTrue(CraftVideoAssistantContextAdapter.capture("b", "p", "s", inspection,
            listOf(command("timeline.trim")), "$inspection ") is CraftVideoContextCapture.Blocked)
        assertTrue(capture(raw = inspection.replace("\"link\":null", "\"link\":7")) is CraftVideoContextCapture.Blocked)
        assertTrue(capture(raw = inspection.replace("\"locked\":false", "\"locked\":true")) is CraftVideoContextCapture.Blocked)
        assertTrue(capture(commands = listOf(command("timeline.trim"), command("timeline.trim"))) is CraftVideoContextCapture.Blocked)
        assertTrue(capture(session = "") is CraftVideoContextCapture.Blocked)
    }

    @Test
    fun rejectsChangedProjectSessionPlayheadDocumentAndCapabilities() {
        val before = ready(capture())
        CraftVideoAssistantContextAdapter.requireCurrent(before, ready(capture()))
        val changes = listOf(
            ready(capture(session = "session-2")),
            ready(capture(project = "project-2")),
            ready(capture(engine = "build-2")),
            ready(capture(raw = inspection.replace("\"revision\":4", "\"revision\":5"))),
            ready(capture(raw = inspection.replace("\"playhead\":${frame * 30}", "\"playhead\":${frame * 31}"))),
            ready(capture(commands = listOf(command("timeline.razor"), command("timeline.trim", false)))),
            // Even native changes outside the selected clip are not silently ignored.
            ready(capture(raw = inspection.replace("\"id\":23,\"settings\"", "\"id\":23,\"otherNativeField\":true,\"settings\""))),
        )
        changes.forEach { current ->
            try {
                CraftVideoAssistantContextAdapter.requireCurrent(before, current)
                fail("Expected changed native context to be rejected")
            } catch (_: IllegalArgumentException) {}
        }
    }

    @Test
    fun rejectsEffectParameterChangesEvenWhenRevisionAndEffectIdsAreUnchanged() {
        val first = inspection.replace("\"link\":null", "\"link\":null,\"effects\":[{\"effect\":\"gaussian_blur\",\"amount\":1}]")
        val second = first.replace("\"amount\":1", "\"amount\":2")
        val before = ready(capture(raw = first))
        val after = ready(capture(raw = second))
        assertEquals(before.catalog.contextToken, after.catalog.contextToken)
        assertNotEquals(before.inspectionDigest, after.inspectionDigest)
        try {
            CraftVideoAssistantContextAdapter.requireCurrent(before, after)
            fail("Expected changed effect parameters to invalidate the full inspection")
        } catch (_: IllegalArgumentException) {}
    }
}
