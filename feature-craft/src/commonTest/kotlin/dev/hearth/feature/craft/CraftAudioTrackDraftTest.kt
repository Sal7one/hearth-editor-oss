package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftAudioTrackDraftTest {
    private val second = 254_016_000_000L
    private val solo = """{"track":42,"solo":true}"""
    private val mute = """{"track":42,"muted":true}"""
    private val clip = CraftClip("9", "music", "A2", second, 15 * second,
        selected = true, enabled = true, trackLocked = false, trackEnabled = true)

    private fun state(
        raw: String = solo,
        muted: Boolean = false,
        soloed: Boolean = false,
        otherSolo: String = "false",
    ): CraftWorkspaceState {
        val sequence = Json.parseToJsonElement("""{
            "id":5,"selection":[9],"transitionSelection":[],"gapSelection":null,
            "audio":[
                {"id":3,"locked":false,"enabled":true,"muted":false,"solo":$otherSolo,"items":[]},
                {"id":42,"locked":false,"enabled":true,"muted":$muted,"solo":$soloed,
                    "items":[{"clip":9,"start":$second,"duration":${15 * second},"enabled":true}]}
            ]
        }""").jsonObject
        return CraftWorkspaceState(
            photo = false, projectId = "p", revision = "7", clips = listOf(clip), activeVideoSequenceId = "5",
            duration = 16 * second, time = 2 * second, sampleRate = 48_000,
            audioTrackMuteContext = craftAudioTrackMuteContext(sequence, "7"),
            audioTrackSoloContext = craftAudioTrackSoloContext(sequence, "7"),
            draftCount = 1, stagedTools = setOf(CRAFT_AUDIO_TRACK_COMMAND),
            parameters = mapOf(CRAFT_AUDIO_TRACK_COMMAND to raw),
            tools = listOf(CraftTool(CRAFT_AUDIO_TRACK_COMMAND, "", "", "", "", true, null, true)),
            previewReady = true, gainAuditionExperimentalAvailable = true,
        )
    }

    private fun plan(s: CraftWorkspaceState) = craftAudioTrackAuditionPlan(true, s, "session", 4)

    @Test
    fun bothTrackSettingsRequireCompletedAuditionToApply() {
        for (raw in listOf(solo, mute)) {
            val unreviewed = state(raw)
            assertFalse(craftCanApply(unreviewed))
            val reviewed = unreviewed.copy(gainAuditionReviewed = true)
            assertTrue(craftCanApply(reviewed))
            assertFalse(craftCanApply(reviewed.copy(gainAuditionActive = true)))
            assertFalse(craftCanApply(reviewed.copy(previewBusy = true)))
        }
    }

    @Test
    fun routesSharedCommandToExactlyOneInspectorAndAudition() {
        val s = state()
        assertEquals(CraftSoundTool.SOLO, stagedSoundTool(s))
        assertEquals(solo, craftAudioTrackSoloParameters(assertNotNull(s.audioTrackSoloContext)))
        val draft = assertNotNull(plan(s))
        assertIs<CraftAudioTrackSoloContext>(draft.context)
        assertEquals("""[{"id":"timeline.setTrack","params":$solo}]""", draft.draftJson)
        assertEquals(96_000L, draft.startSample)
        assertEquals(576_000L, draft.endSample)
        assertEquals(16 * second, assertNotNull(plan(s.copy(time = 15 * second))).endTick)
        val m = state(mute)
        assertEquals(CraftSoundTool.MUTE, stagedSoundTool(m))
        assertIs<CraftAudioTrackMuteContext>(assertNotNull(plan(m)).context)
        assertNotNull(plan(state("""{"track":42,"solo":false}""", soloed = true)))
        assertNotNull(plan(state("""{"track":42,"muted":false}""", muted = true)))
    }

    @Test
    fun rejectsMixedKeysBlindTogglesAndUnreviewableTargets() {
        for (raw in listOf(
            """{"track":42,"solo":true,"muted":false}""", """{"track":42,"pan":0}""",
            """{"track":42,"solo":"true"}""", """{"track":"A2","solo":true}""",
            """{"track":3,"solo":true}""", """{"track":42,"solo":false}""",
        )) assertNull(plan(state(raw)), raw)
        assertNull(plan(state(muted = true)))
        assertNull(plan(state(otherSolo = "null")))
        val s = state()
        assertNull(plan(s.copy(revision = "8")))
        assertNull(plan(s.copy(activeVideoSequenceId = "6")))
        assertNull(plan(s.copy(clips = listOf(clip.copy(trackLocked = true)))))
        assertNull(plan(s.copy(clips = listOf(clip, clip.copy(id = "10")))))
        assertNull(plan(s.copy(time = s.duration)))
        assertNull(plan(s.copy(previewBusy = true)))
        assertNull(plan(s.copy(draftCount = 2)))
    }

    @Test
    fun fullMixReceiptBindsOtherTracksPlayheadAndGenerationAndGatesApply() {
        val s = state()
        val receipt = assertNotNull(plan(s))
        assertNotEquals(receipt, plan(state(otherSolo = "true")))
        assertNotEquals(receipt, plan(s.copy(time = s.time + 1)))
        assertNotEquals(receipt, craftAudioTrackAuditionPlan(true, s, "session", 5))
        assertFalse(craftCanApply(s))
        assertFalse(craftCanApply(s.copy(gainAuditionReviewed = true, gainAuditionActive = true)))
        assertTrue(craftCanApply(s.copy(gainAuditionReviewed = true)))
    }
}
