package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class CraftTimelineFadeHandlesTest {
    private val frame = 8_467_200_000L
    private val clip = CraftClip("9", "Music", "A2", frame * 5, frame * 150, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)
    private val context = CraftAudioFadeContext(
        CraftAudioTrackMuteContext("7", 3, "A2", "Music", clip.id, clip.start, clip.duration, false,
            Json.parseToJsonElement("""{
              "items":[{"clip":8,"start":0,"duration":${clip.start}},
                       {"clip":9,"start":${clip.start},"duration":${clip.duration}}],
              "transitions":[{"start":${frame * 125},"duration":${frame * 10}}]
            }""").jsonObject),
        frame,
    )

    @Test
    fun blocksSharedCutAndStopsAtTheNearestExistingTransition() {
        assertEquals(0, context.maxDragFrames(CraftAudioFadeEdge.IN))
        assertEquals(20, context.maxDragFrames(CraftAudioFadeEdge.OUT))
        val legal = CraftAudioFadeDraft("9", CraftAudioFadeEdge.OUT, 20)
        assertEquals(frame * 135 until frame * 155, craftAudioFadeRange(context, legal))
        assertNull(craftAudioFadeRange(context, legal.copy(frames = 21)))
        val raw = craftAudioFadeParams(legal)!!
        assertTrue(craftAudioFadeValid(context, "7", listOf(clip), clip.start, raw))
        assertEquals(legal, craftAudioFadeDraft(raw, "9"))
    }

    @Test
    fun exactTickRoundingKeepsShortDragsAndCapsLongOnes() {
        assertEquals(0, fadeFrames(frame / 2 - 1, frame, 20))
        assertEquals(1, fadeFrames(frame / 2, frame, 20))
        assertEquals(19, fadeFrames(19 * frame + 1, frame, 20))
        assertEquals(20, fadeFrames(Long.MAX_VALUE, frame, 20))
        assertEquals(0, fadeFrames(-1, frame, 20))
        assertEquals(0, fadeFrames(frame, 0, 20))
    }

    @Test
    fun onlyShowsOnAnEditableAuditionableTargetInSound() {
        val state = CraftWorkspaceState(photo = false, panel = CraftPanel.AUDIO, revision = "7",
            time = clip.start, clips = listOf(clip), gainAuditionExperimentalAvailable = true,
            tools = listOf(CraftTool(CRAFT_AUDIO_FADE_COMMAND, "Fade", "", "", "", true, null, true)))
        assertTrue(state.canDragAudioFade(context))
        for (blocked in listOf(state.copy(revision = "8"), state.copy(playing = true),
            state.copy(panel = CraftPanel.TIMELINE), state.copy(gainAuditionActive = true),
            state.copy(draftCount = 1), state.copy(time = clip.start + clip.duration),
            state.copy(gainAuditionExperimentalAvailable = false))) {
            assertFalse(blocked.canDragAudioFade(context))
        }
    }

    @Test
    fun inspectorChoosesTheFreeEdgeAndIncludesExactLimit() {
        val choices = AudioFadeChoices(context)
        val preferred = CraftAudioFadeDraft("9", CraftAudioFadeEdge.IN, 48)
        assertNull(choices.choice(preferred))
        val fallback = assertNotNull(choices.choice(preferred, fallback = true))
        assertEquals(CraftAudioFadeDraft("9", CraftAudioFadeEdge.OUT, 20), fallback)
        assertEquals(listOf(1, 4, 8, 12, 20), choices.presets(fallback.edge, fallback.frames))
        assertNull(AudioFadeChoices(null).choice(preferred, fallback = true))
    }

    @Test
    fun unorderedSharedCutsAndStaleInspectionCannotOfferFades() {
        val reordered = context.copy(track = context.track.copy(inspectedTrack = Json.parseToJsonElement("""{
            "items":[{"clip":9,"start":${clip.start},"duration":${clip.duration}},
                     {"clip":8,"start":0,"duration":${clip.start}}],
            "transitions":[]
        }""").jsonObject))
        assertEquals(0, reordered.maxDragFrames(CraftAudioFadeEdge.IN))
        assertEquals(120, reordered.maxDragFrames(CraftAudioFadeEdge.OUT))
        val stale = reordered.copy(track = reordered.track.copy(clipDuration = frame))
        assertEquals(0, stale.maxDragFrames(CraftAudioFadeEdge.OUT))
    }
}
