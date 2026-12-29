package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class VideoClipEditsTest {
    private val photo = ProjectAsset("still", AssetKind.PHOTO, "assets/still", "photo.png")
    private val audio = ProjectAsset("sound", AssetKind.AUDIO, "assets/sound", "sound.m4a")
    private val second = ProjectAsset("second", AssetKind.VIDEO, "assets/second", "second.mp4")

    private fun sequence(): EditorProject =
        AddAudioClip(audio, "sound-clip", 2_000_000, 0, 1_000_000, 1_000_000)
            .applyTo(
                AddVideoClip(second, "second-clip", 2, 100_000, 2_100_000, 4_000_000)
                    .applyTo(AddStillClip(photo, "still-clip", 1, 3_000_000).applyTo(fixtureVideo))
            )

    @Test
    fun trimTargetsSecondSourceAndRipplesOnlyV1() {
        val base = sequence()
        val trimmed = TrimSequenceClip("clip-1", 700_000, 1_400_000, 3_000_000).applyTo(base)
        val plan = trimmed.timelineSequencePlan()
        assertEquals(listOf(0L, 700_000L, 3_700_000L), plan.clips.map { it.startUs })
        assertEquals(2_000_000L, plan.audio!!.startUs)
        assertEquals(second, plan.clips.last().asset)
        val longer = TrimSequenceClip("second-clip", 500_000, 3_500_000, 4_000_000).applyTo(trimmed)
        assertEquals(6_700_000L, longer.timelineSequencePlan().durationUs)
        assertEquals(500_000L, longer.timelineSequencePlan().clips.last().inUs)
    }

    @Test
    fun holdDurationIsSavedReopenedAndJournalReplayed() {
        val base = ProjectCheckpoint(0, sequence())
        val command = SetStillDuration("still-clip", 500_001)
        val ready = assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(base, 0, command))
        val replayed =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(base, ready.record))
                .state
                .project
        assertEquals(1_720_001L, replayed.timelineSequencePlan().clips.last().startUs)
        assertEquals(500_001L, replayed.timelineSequencePlan().clips[1].durationUs)
        assertEquals(replayed, ProjectCodec.decode(ProjectCodec.encode(replayed)))
    }

    @Test
    fun invalidRangesKindsLocksAndTimelineOverflowAreRefusedWithoutMutation() {
        val base = sequence()
        val encoded = ProjectCodec.encode(base)
        val invalid =
            listOf(
                TrimSequenceClip("missing", 0, 1, 3_000_000),
                TrimSequenceClip("still-clip", 0, 1, 3_000_000),
                TrimSequenceClip("clip-1", 0, 3_000_001, 3_000_000),
                TrimSequenceClip("clip-1", 10, 10, 3_000_000),
                TrimSequenceClip("clip-1", -1, 10, 3_000_000),
                SetStillDuration("still-clip", 99_999),
                SetStillDuration("still-clip", 60_000_001),
                SetStillDuration("clip-1", 1_000_000),
                TrimSequenceClip("clip-1", 0, 600_000_000, 600_000_000),
            )
        invalid.forEach { command ->
            assertFailsWith<IllegalArgumentException>(command.toString()) { command.applyTo(base) }
        }
        val locked =
            base.copy(
                tracks =
                    base.tracks.map {
                        if (it.kind == TrackKind.VIDEO) it.copy(locked = true) else it
                    }
            )
        assertFailsWith<IllegalArgumentException> {
            SetStillDuration("still-clip", 500_000).applyTo(locked)
        }
        assertEquals(encoded, ProjectCodec.encode(base))
    }
}
