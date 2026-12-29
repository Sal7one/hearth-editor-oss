package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TimelineSequenceTest {
    // fixtureVideo is one clip [510000, 1730000) of "source": a 1.22 s timeline.
    private val still = ProjectAsset("still-1", AssetKind.PHOTO, "assets/still-1", "card.png")
    private val audio = ProjectAsset("audio-1", AssetKind.AUDIO, "assets/audio-1", "tone.m4a")
    private val cut = SplitVideoClip("v1", "clip-1", "clip-2", 1_010_000)
    private val addStill = AddStillClip(still, "still-clip", 1, 2_000_000)

    @Test
    fun splitThenStillThenA1BuildsOneBackToBackPlan() {
        val project =
            AddAudioClip(audio, "a1-clip", 2_000_000, 0, 1_000_000, 1_000_000)
                .applyTo(addStill.applyTo(cut.applyTo(fixtureVideo)))
        val plan = project.timelineSequencePlan()
        assertEquals(
            listOf(
                Triple(SequenceClipKind.VIDEO, 0L, 500_000L),
                Triple(SequenceClipKind.STILL, 500_000L, 2_000_000L),
                Triple(SequenceClipKind.VIDEO, 2_500_000L, 720_000L),
            ),
            plan.clips.map { Triple(it.kind, it.startUs, it.durationUs) },
        )
        assertEquals(
            listOf(510_000L to 1_010_000L, 0L to 2_000_000L, 1_010_000L to 1_730_000L),
            plan.clips.map { it.inUs to it.outUs },
        )
        assertEquals(3_220_000L, plan.durationUs)
        assertEquals(2_000_000L, plan.audio?.startUs)
        // A1 at 2.0 s is only valid because the sequence is longer than the source trim.
        assertFailsWith<IllegalArgumentException> { project.singleVideoTrimPlan() }
        assertEquals(project, ProjectCodec.decode(ProjectCodec.encode(project)))
        assertTrue(
            ProjectBundleFormat.CAPABILITY_TIMELINE_SEQUENCE in
                ProjectBundleCodec.requiredCapabilities(project)
        )
        assertTrue(
            ProjectBundleFormat.CAPABILITY_TIMELINE_SEQUENCE !in
                ProjectBundleCodec.requiredCapabilities(fixtureVideo)
        )
    }

    @Test
    fun moveAndRemoveRippleAndReplayThroughTheJournal() {
        val start = ProjectCheckpoint(0, fixtureVideo)
        val commands =
            listOf(
                cut,
                addStill,
                MoveSequenceClip("still-clip", 0),
                RemoveSequenceClip("clip-1"),
                AddVideoClip(fixtureVideo.assets[0], "clip-3", 2, 0, 300_000, 3_000_000),
            )
        var state = start
        var bytes = ByteArray(0)
        commands.forEachIndexed { revision, command ->
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, revision.toLong(), command),
                    command.toString(),
                )
            state = ready.next
            bytes += ready.record
        }
        val replayed =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, bytes)).state.project
        assertEquals(state.project, replayed)
        val plan = replayed.timelineSequencePlan()
        assertEquals(listOf("still-clip", "clip-2", "clip-3"), plan.clips.map { it.clipId })
        assertEquals(listOf(0L, 2_000_000L, 2_720_000L), plan.clips.map { it.startUs })
        // The shared source stays while clip-2/clip-3 use it; removing the still drops its asset.
        val noStill = RemoveSequenceClip("still-clip").applyTo(replayed)
        assertEquals(listOf("source"), noStill.assets.map { it.id })
    }

    @Test
    fun invalidSequenceEditsAreRefused() {
        val two = cut.applyTo(fixtureVideo)
        listOf(
                addStill.copy(durationUs = 99_999),
                addStill.copy(durationUs = 60_000_001),
                addStill.copy(index = 3),
                addStill.copy(clipId = "clip-1"),
                addStill.copy(asset = still.copy(kind = AssetKind.VIDEO)),
                addStill.copy(asset = still.copy(relativePath = "assets/original")),
                AddVideoClip(
                    fixtureVideo.assets[0].copy(displayName = "other"),
                    "clip-3",
                    0,
                    0,
                    1,
                    3_000_000,
                ),
                AddVideoClip(fixtureVideo.assets[0], "clip-3", 0, 0, 3_000_001, 3_000_000),
                MoveSequenceClip("clip-2", 1),
                MoveSequenceClip("clip-2", 2),
                MoveSequenceClip("missing", 0),
                RemoveSequenceClip("missing"),
            )
            .forEach { command ->
                assertFailsWith<IllegalArgumentException>(command.toString()) {
                    command.applyTo(two)
                }
            }
        assertFailsWith<IllegalArgumentException> {
            RemoveSequenceClip("clip-1").applyTo(fixtureVideo)
        }
        assertFailsWith<IllegalArgumentException> { addStill.applyTo(fixturePhoto) }
        val withStill = addStill.applyTo(two)
        assertFailsWith<IllegalArgumentException> {
            SplitVideoClip("v1", "still-clip", "x", 1_000_000).applyTo(withStill)
        }
        val gap =
            withStill.copy(
                tracks =
                    listOf(
                        withStill.tracks[0].let { t ->
                            t.copy(
                                clips =
                                    t.clips.mapIndexed { i, c ->
                                        if (i == 2) c.copy(startUs = c.startUs + 1) else c
                                    }
                            )
                        }
                    )
            )
        assertFailsWith<IllegalArgumentException> { gap.timelineSequencePlan() }
    }

    @Test
    fun aLinkedStillIsReplacedInPlaceAndTheOldImageLeaves() {
        val link = PhotoLinkRef("photo-1", "abc123")
        val linked = still.copy(linkedPhoto = link)
        val doc = addStill.copy(asset = linked).applyTo(cut.applyTo(fixtureVideo))
        assertEquals(doc, ProjectCodec.decode(ProjectCodec.encode(doc)))
        val newer =
            ProjectAsset(
                "still-2",
                AssetKind.PHOTO,
                "assets/still-2",
                "card.png",
                PhotoLinkRef("photo-1", "def456"),
            )
        val replaced = ReplaceStillAsset("still-clip", "still-1", newer).applyTo(doc)
        val plan = replaced.timelineSequencePlan()
        assertEquals(
            doc.timelineSequencePlan().clips.map { it.startUs to it.durationUs },
            plan.clips.map { it.startUs to it.durationUs },
        )
        assertEquals("still-2", plan.clips[1].asset.id)
        assertTrue(replaced.assets.none { it.id == "still-1" })
        assertFailsWith<IllegalArgumentException> {
            ReplaceStillAsset("still-clip", "still-1", newer).applyTo(replaced)
        }
        assertFailsWith<IllegalArgumentException> {
            ReplaceStillAsset("clip-1", "source", newer).applyTo(doc)
        }
        // Unlinked assets never encode the field.
        assertFalse("linkedPhoto" in ProjectCodec.encode(fixtureVideo))
    }
}
