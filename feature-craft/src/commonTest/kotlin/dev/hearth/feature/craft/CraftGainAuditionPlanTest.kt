package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftGainAuditionPlanTest {
    private val second = 254_016_000_000L
    private val clip = CraftClip("7", "Audio", "A1", 2 * second, 20 * second,
        selected = true, enabled = true, trackLocked = false, trackEnabled = true)
    private val snapshot = CraftClipGainSnapshot("7", -3f, false)
    private val tool = CraftTool(CRAFT_CLIP_GAIN_COMMAND, "Gain", "Audio", "", "{}", true, null, true)
    private val raw = CraftClipGainDraft(7, -3f, -6f).parameters(-6f)
    private val state = CraftWorkspaceState(
        projectId = "project", photo = false, revision = "4", clips = listOf(clip), time = 5 * second, duration = 30 * second,
        sampleRate = 48_000, previewReady = true, timelineSeekReady = true, tools = listOf(tool),
        parameters = mapOf(CRAFT_CLIP_GAIN_COMMAND to raw), draftCount = 1,
        stagedTools = setOf(CRAFT_CLIP_GAIN_COMMAND),
    )

    @Test
    fun freezesExplicitDraftAndCapsTheRangeInsideTheClip() {
        val plan = assertNotNull(craftGainAuditionPlan(true, state, clip, snapshot, "session", 9))
        assertEquals(5 * second, plan.startTick)
        assertEquals(15 * second, plan.endTick)
        assertEquals(240_000L, plan.startSample)
        assertEquals(720_000L, plan.endSample)
        val edit = Json.parseToJsonElement(plan.draftJson).jsonArray.single().jsonObject
        assertEquals("clip.audioGain", edit.getValue("id").jsonPrimitive.content)
        val params = edit.getValue("params").jsonObject
        assertEquals(7L, params.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertEquals("set", params.getValue("mode").jsonPrimitive.content)
        assertEquals(-6f, params.getValue("db").jsonPrimitive.float)
        assertTrue(craftGainAuditionStillCurrent(plan, true, state, clip, snapshot, "session", 9))
        val nearEnd = state.copy(time = 21 * second)
        assertEquals(22 * second, assertNotNull(craftGainAuditionPlan(true, nearEnd, clip, snapshot, "session", 9)).endTick)
    }

    @Test
    fun unverifiedAmbiguousMutedOrStaleRequestsFailClosed() {
        val expected = assertNotNull(craftGainAuditionPlan(true, state, clip, snapshot, "session", 9))
        assertNull(craftGainAuditionPlan(false, state, clip, snapshot, "session", 9))
        assertNull(craftGainAuditionPlan(true, state.copy(previewReady = false), clip, snapshot, "session", 9))
        assertNull(craftGainAuditionPlan(true, state.copy(draftCount = 2), clip, snapshot, "session", 9))
        assertNull(craftGainAuditionPlan(true, state, clip, snapshot.copy(trackMuted = true), "session", 9))
        assertNull(craftGainAuditionPlan(true, state, clip.copy(trackLocked = true), snapshot, "session", 9))
        assertNull(craftGainAuditionPlan(true, state.copy(time = 22 * second), clip, snapshot, "session", 9))
        assertFalse(craftGainAuditionStillCurrent(expected, true, state, clip, snapshot, "other", 9))
        assertFalse(craftGainAuditionStillCurrent(expected, true, state.copy(revision = "5"), clip, snapshot, "session", 9))
        assertFalse(craftGainAuditionStillCurrent(expected, true, state, clip, snapshot, "session", 10))
        assertFalse(craftGainAuditionStillCurrent(expected, true, state.copy(time = 6 * second), clip, snapshot, "session", 9))
        val changedClip = clip.copy(start = 3 * second)
        assertFalse(craftGainAuditionStillCurrent(expected, true, state.copy(clips = listOf(changedClip)), clip, snapshot, "session", 9))
        assertFalse(craftGainAuditionStillCurrent(expected, true,
            state.copy(parameters = mapOf(CRAFT_CLIP_GAIN_COMMAND to CraftClipGainDraft(7, -3f, -10f).parameters(-10f))),
            clip, snapshot, "session", 9))
    }

    @Test
    fun sampleConversionUsesIntegerFloorAndRejectsInvalidRates() {
        assertEquals(0L, craftGainSampleAtTick(second / 96_000, 48_000))
        assertEquals(48_000L, craftGainSampleAtTick(second, 48_000))
        assertEquals(144_000L, craftGainSampleAtTick(3 * second, 48_000))
        assertNull(craftGainSampleAtTick(-1, 48_000))
        assertNull(craftGainSampleAtTick(second, 1))
    }

    @Test
    fun gainCannotApplyWithoutVerifiedCompletedAudition() {
        assertFalse(craftGainAllowsApply(state))
        val verified = state.copy(gainAuditionExperimentalAvailable = true)
        assertFalse(craftGainAllowsApply(verified))
        assertFalse(craftGainAllowsApply(verified.copy(gainAuditionReviewed = true, gainAuditionActive = true)))
        assertTrue(craftGainAllowsApply(verified.copy(gainAuditionReviewed = true)))
        assertTrue(craftGainAllowsApply(state.copy(stagedTools = emptySet())))
    }
}
