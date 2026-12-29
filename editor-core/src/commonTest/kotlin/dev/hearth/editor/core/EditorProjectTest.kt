package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EditorProjectTest {
    @Test fun photoHistoryRoundTripsAndNewEditClearsRedo() {
        val source = EditorProject(id = "p1", title = "Photo", kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("a1", AssetKind.PHOTO, "assets/original.png", "original.png")))
        val first = source.addPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90))
        val second = first.addPhotoEdit(PhotoEdit(PhotoEditKind.CROP, 1, 2, 10, 11))
        assertEquals(first.photoEdits, second.undoPhotoEdit().photoEdits)
        assertEquals(second.photoEdits, second.undoPhotoEdit().redoPhotoEdit().photoEdits)
        assertEquals(emptyList(), second.undoPhotoEdit().addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE)).redoEdits)
        assertEquals(second, ProjectCodec.decode(ProjectCodec.encode(second)))
    }

    @Test fun timelineReferencesAndPathsAreValidated() {
        val asset = ProjectAsset("a1", AssetKind.VIDEO, "assets/clip.mp4", "clip.mp4")
        val clip = TimelineClip("c1", "a1", 0, 100, 1100)
        val project = EditorProject(id = "v1", title = "Video", kind = ProjectKind.VIDEO,
            assets = listOf(asset), tracks = listOf(TimelineTrack("t1", TrackKind.VIDEO, listOf(clip))))
        assertEquals(1000, ProjectCodec.decode(ProjectCodec.encode(project)).tracks.single().clips.single().durationUs)
        assertFailsWith<IllegalArgumentException> { ProjectAsset("bad", AssetKind.PHOTO, "../secret", "bad") }
        assertFailsWith<IllegalArgumentException> {
            project.copy(tracks = listOf(TimelineTrack("t1", TrackKind.VIDEO,
                listOf(clip.copy(assetId = "missing"))))).validate()
        }
    }
}
