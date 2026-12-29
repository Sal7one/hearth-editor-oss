package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineAudioTest {
    private val audio = ProjectAsset("audio-1", AssetKind.AUDIO, "assets/audio-1", "voice.m4a")
    // fixtureVideo is trimmed to [510000, 1730000): a 1.22 s output.
    private val add = AddAudioClip(audio, "a1-clip", 200_000, 100_000, 900_000, 2_000_000)
    private val withAudio = add.applyTo(fixtureVideo)

    @Test fun addingPlacesOneA1ClipWithoutChangingTheVideoPlan() {
        assertEquals(listOf(TrackKind.VIDEO, TrackKind.AUDIO), withAudio.tracks.map { it.kind })
        assertEquals(fixtureVideo.singleVideoTrimPlan(), withAudio.singleVideoTrimPlan())
        val plan = withAudio.timelineRenderPlan()
        assertEquals(AudioClipPlan(audio, "a1-clip", 200_000, 100_000, 900_000), plan.audio)
        assertEquals(false, plan.audioOutsideOutput)
        assertEquals(TimelineRenderPlan(fixtureVideo.singleVideoTrimPlan(), null, false), fixtureVideo.timelineRenderPlan())
        // Older builds still decode the schema-1 mirror; the legacy codec round-trips it.
        assertEquals(withAudio, ProjectCodec.decode(ProjectCodec.encode(withAudio)))
    }

    @Test fun removeIsTheExactInverseAndBothReplayThroughTheJournal() {
        assertEquals(fixtureVideo, RemoveAudioClip("a1-clip").applyTo(withAudio))
        val start = ProjectCheckpoint(3, fixtureVideo)
        val first = assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(start, 3, add))
        val second = assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(first.next, 4, RemoveAudioClip("a1-clip")))
        val third = assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(second.next, 5, add))
        val replay = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, first.record + second.record + third.record))
        assertEquals(ProjectCheckpoint(6, withAudio), replay.state)
        assertTrue("\"type\":\"audio.add\"" in first.record.decodeToString())
        assertEquals(AppendResult.Conflict(3, 4), AutosaveJournal.prepareAppend(first.next, 3, RemoveAudioClip("a1-clip")))
    }

    @Test fun invalidAudioPlacementsAreRefused() {
        val photo = fixturePhoto
        listOf(
            fixtureVideo to add.copy(inUs = 900_000),
            fixtureVideo to add.copy(outUs = 2_000_001),
            fixtureVideo to add.copy(startUs = -1),
            fixtureVideo to add.copy(startUs = 1_220_000),
            fixtureVideo to add.copy(asset = audio.copy(kind = AssetKind.VIDEO)),
            fixtureVideo to add.copy(asset = audio.copy(id = "source")),
            fixtureVideo to add.copy(asset = audio.copy(relativePath = "assets/original")),
            fixtureVideo to add.copy(clipId = "clip-1"),
            fixtureVideo to add.copy(clipId = "bad id"),
            withAudio to add.copy(asset = audio.copy(id = "audio-2", relativePath = "assets/audio-2"), clipId = "a1-other"),
            photo to add,
        ).forEach { (project, command) ->
            assertFailsWith<IllegalArgumentException>(command.toString()) { command.applyTo(project) }
        }
        assertFailsWith<IllegalArgumentException> { RemoveAudioClip("a1-other").applyTo(withAudio) }
        assertFailsWith<IllegalArgumentException> { RemoveAudioClip("a1-clip").applyTo(fixtureVideo) }
    }

    @Test fun trimmingV1KeepsA1AndReportsWhenItFallsOutsideTheOutput() {
        val retrimmed = withAudio.withVideoTrim(510_000, 1_730_000, 3_000_000)
        assertEquals(withAudio.audioTrack(), retrimmed.audioTrack())
        val short = withAudio.withVideoTrim(0, 150_000, 3_000_000)
        val plan = short.timelineRenderPlan()
        assertNull(plan.audio)
        assertEquals(true, plan.audioOutsideOutput)
        assertEquals(withAudio.audioTrack(), short.audioTrack())
    }

    @Test fun splitKeepsA1AndMismatchedTracksAreRefused() {
        val cut = withAudio.splitVideoClip("v1", "clip-1", "clip-2", 1_000_000)
        assertEquals(withAudio.audioTrack(), cut.audioTrack())
        assertEquals(withAudio.timelineSequencePlan().audio, cut.timelineSequencePlan().audio)
        val videoOnAudioTrack = withAudio.copy(
            tracks = listOf(withAudio.tracks[0], withAudio.tracks[1].copy(clips = listOf(withAudio.tracks[1].clips[0].copy(assetId = "source")))),
        )
        assertFailsWith<IllegalArgumentException> { DocumentSchema.requireRules(videoOnAudioTrack) }
        assertTrue(ProjectBundleFormat.CAPABILITY_TIMELINE_AUDIO in ProjectBundleCodec.requiredCapabilities(withAudio))
        assertTrue(ProjectBundleFormat.CAPABILITY_TIMELINE_AUDIO !in ProjectBundleFormat.READABLE_CAPABILITIES)
    }
}
