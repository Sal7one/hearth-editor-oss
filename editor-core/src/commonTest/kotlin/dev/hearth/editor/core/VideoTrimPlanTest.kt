package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class VideoTrimPlanTest {
    private val source = ProjectAsset("video", AssetKind.VIDEO, "assets/original", "Source")
    private val clip = TimelineClip("clip", "video", 0, 0, 3_000_000)
    private val project = EditorProject(id = "project", title = "Trim", kind = ProjectKind.VIDEO,
        assets = listOf(source), tracks = listOf(TimelineTrack("v1", TrackKind.VIDEO, listOf(clip))))

    @Test fun savedTrimUsesSourceTimeAndLeavesOriginalDocumentUntouched() {
        val edited = project.withVideoTrim(510_000, 1_730_000, 3_000_000)
        val reopened = ProjectCodec.decode(ProjectCodec.encode(edited))
        assertEquals(edited, reopened)
        assertEquals(VideoTrimPlan(source, 510_000, 1_730_000), reopened.singleVideoTrimPlan())
        assertEquals(1_220_000L, reopened.singleVideoTrimPlan().durationUs)
        assertEquals(0L, project.singleVideoTrimPlan().inUs)
        assertEquals(3_000_000L, project.singleVideoTrimPlan().outUs)
        assertEquals(3_000_000L, edited.withVideoTrim(0, 3_000_000, 3_000_000)
            .singleVideoTrimPlan().durationUs)
    }

    @Test fun rejectsRangesOutsideMeasuredSource() {
        listOf(-1L to 10L, 10L to 10L, 20L to 10L, 0L to 3_000_001L,
            1L to Long.MAX_VALUE).forEach { (start, end) ->
            assertFailsWith<IllegalArgumentException> { project.withVideoTrim(start, end, 3_000_000) }
        }
        assertFailsWith<IllegalArgumentException> { project.withVideoTrim(0, 1, 0) }
    }

    @Test fun unsupportedCompositionIsRejectedRatherThanSilentlyDropped() {
        val track = project.tracks.single()
        listOf(
            project.copy(tracks = emptyList()),
            project.copy(tracks = listOf(track, track.copy(id = "v2"))),
            project.copy(tracks = listOf(track.copy(muted = true))),
            project.copy(tracks = listOf(track.copy(kind = TrackKind.AUDIO))),
            project.copy(tracks = listOf(track.copy(clips = emptyList()))),
            project.copy(tracks = listOf(track.copy(clips = listOf(clip, clip.copy(id = "c2"))))),
            project.copy(tracks = listOf(track.copy(clips = listOf(clip.copy(startUs = 1))))),
            project.copy(assets = listOf(source.copy(kind = AssetKind.PHOTO))),
            project.copy(assets = emptyList()),
            project.copy(assets = listOf(source.copy(relativePath = "assets/a\u0000b"))),
        ).forEach { invalid -> assertFailsWith<IllegalArgumentException> { invalid.singleVideoTrimPlan() } }
        val locked = project.copy(tracks = listOf(track.copy(locked = true)))
        assertEquals(project.singleVideoTrimPlan(), locked.singleVideoTrimPlan())
        assertFailsWith<IllegalArgumentException> { locked.withVideoTrim(1, 10, 3_000_000) }
    }
}
