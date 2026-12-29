package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VideoSplitCommandTest {
    private val asset = ProjectAsset("video", AssetKind.VIDEO, "assets/original", "Source")
    private val clip = TimelineClip("clip", "video", 0, 510_000, 1_730_000)
    private val track = TimelineTrack("v1", TrackKind.VIDEO, listOf(clip))
    private val project =
        EditorProject(
            id = "video-project",
            title = "Split",
            kind = ProjectKind.VIDEO,
            assets = listOf(asset),
            tracks = listOf(track),
        )
    private val split = SplitVideoClip("v1", "clip", "clip-right", 1_010_000)
    private val undo = UndoVideoSplit("v1", clip, "clip-right", 1_010_000)

    @Test
    fun exactSplitKeepsLeftIdentityAndHalfOpenAdjacentRanges() {
        val result = split.applyTo(project)
        assertEquals(
            listOf(
                TimelineClip("clip", "video", 0, 510_000, 1_010_000),
                TimelineClip("clip-right", "video", 500_000, 1_010_000, 1_730_000),
            ),
            result.tracks.single().clips,
        )
        assertEquals(
            VideoSplitSegments(
                "clip",
                VideoTrimPlan(asset, 510_000, 1_010_000),
                "clip-right",
                VideoTrimPlan(asset, 1_010_000, 1_730_000),
            ),
            result.videoSplitSegments(),
        )
        assertEquals(result, ProjectCodec.decode(ProjectCodec.encode(result)))
        assertEquals(project, undo.applyTo(result))
    }

    @Test
    fun splitAndInverseAreStableJournalCommandsAcrossReplay() {
        val checkpoint = ProjectMigration.fromSchema1(project)
        val first =
            assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(checkpoint, 0, split))
        val second =
            assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(first.next, 1, undo))
        val third =
            assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(second.next, 2, split))
        assertTrue("\"type\":\"video.split\"" in first.record.decodeToString())
        assertTrue("\"type\":\"video.undoSplit\"" in second.record.decodeToString())
        val recovered =
            assertIs<ReplayResult.Recovered>(
                AutosaveJournal.replay(checkpoint, first.record + second.record + third.record)
            )
        assertEquals(third.next, recovered.state)
        assertEquals(3, recovered.applied)
        assertEquals(
            AppendResult.Conflict(0, 3),
            AutosaveJournal.prepareAppend(third.next, 0, undo),
        )
    }

    @Test
    fun boundaryIdAndLockedTrackFailuresNeverPrepareJournalBytes() {
        listOf(
                SplitVideoClip("v1", "clip", "right", 510_000),
                SplitVideoClip("v1", "clip", "right", 1_730_000),
                SplitVideoClip("v1", "clip", "clip", 1_010_000),
                SplitVideoClip("v1", "clip", "bad id", 1_010_000),
                SplitVideoClip("other", "clip", "right", 1_010_000),
                SplitVideoClip("v1", "other", "right", 1_010_000),
            )
            .forEach { command ->
                assertIs<AppendResult.Rejected>(
                    AutosaveJournal.prepareAppend(
                        ProjectMigration.fromSchema1(project),
                        0,
                        command,
                    ),
                    command.toString(),
                )
            }
        val locked = project.copy(tracks = listOf(track.copy(locked = true)))
        assertFailsWith<IllegalArgumentException> { split.applyTo(locked) }
        val muted = project.copy(tracks = listOf(track.copy(muted = true)))
        assertFailsWith<IllegalArgumentException> { split.applyTo(muted) }
        // A1 is independent of V1 cuts: the pair stays back to back and A1 does not move.
        val withA1 = project.copy(tracks = listOf(track, TimelineTrack("a1", TrackKind.AUDIO)))
        assertEquals(withA1.tracks[1], split.applyTo(withA1).tracks[1])
    }

    @Test
    fun inverseRefusesChangedClipsRatherThanSwallowingAnotherEdit() {
        val cut = split.applyTo(project)
        val pair = cut.tracks.single().clips
        listOf(
                cut.copy(
                    tracks =
                        listOf(track.copy(clips = listOf(pair[0].copy(outUs = 1_020_000), pair[1])))
                ),
                cut.copy(
                    tracks =
                        listOf(track.copy(clips = listOf(pair[0], pair[1].copy(startUs = 510_000))))
                ),
                cut.copy(
                    tracks =
                        listOf(track.copy(clips = listOf(pair[0], pair[1].copy(outUs = 1_720_000))))
                ),
                cut.copy(
                    tracks =
                        listOf(track.copy(clips = listOf(pair[0], pair[1].copy(assetId = "else"))))
                ),
                cut.copy(tracks = listOf(track.copy(locked = true, clips = pair))),
            )
            .forEach { changed ->
                assertFailsWith<IllegalArgumentException> { undo.applyTo(changed) }
            }
        assertFailsWith<IllegalArgumentException> { undo.applyTo(project) }
    }
}
