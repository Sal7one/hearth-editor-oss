package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/*
 * Legacy schema-1 `project.json` bytes in the shape ProjectStore.import and the photo/trim routes
 * write. Captured for the unchanged ProjectCodec on 27 September 2026 before schema 2 existed.
 * The IDs and values are synthetic QA data, not bytes pulled from a device.
 */
internal val SCHEMA1_PHOTO = """
{
    "schemaVersion": 1,
    "id": "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
    "title": "red-qa",
    "kind": "PHOTO",
    "assets": [
        {
            "id": "source",
            "kind": "PHOTO",
            "relativePath": "assets/original",
            "displayName": "red-qa.png"
        }
    ],
    "photoEdits": [
        {
            "kind": "ROTATE_90",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0
        },
        {
            "kind": "CROP",
            "x": 0,
            "y": 56,
            "width": 600,
            "height": 488
        }
    ],
    "redoEdits": [
        {
            "kind": "GRAYSCALE",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0
        }
    ],
    "tracks": []
}
""".trimIndent()

internal val SCHEMA1_VIDEO = """
{
    "schemaVersion": 1,
    "id": "5d1e8a42-93c7-4b0f-a6e2-7c4f1b9d0e36",
    "title": "qa-clip",
    "kind": "VIDEO",
    "assets": [
        {
            "id": "source",
            "kind": "VIDEO",
            "relativePath": "assets/original",
            "displayName": "qa-clip.mp4"
        }
    ],
    "photoEdits": [],
    "redoEdits": [],
    "tracks": [
        {
            "id": "v1",
            "kind": "VIDEO",
            "clips": [
                {
                    "id": "clip-1",
                    "assetId": "source",
                    "startUs": 0,
                    "inUs": 510000,
                    "outUs": 1730000
                }
            ],
            "muted": false,
            "locked": false
        }
    ]
}
""".trimIndent()

internal val fixturePhoto: EditorProject = EditorProject(
    id = "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70", title = "red-qa", kind = ProjectKind.PHOTO,
    assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "red-qa.png")),
).addPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90))
    .addPhotoEdit(PhotoEdit(PhotoEditKind.CROP, 0, 56, 600, 488))
    .addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE))
    .undoPhotoEdit()

internal val fixtureVideo: EditorProject = EditorProject(
    id = "5d1e8a42-93c7-4b0f-a6e2-7c4f1b9d0e36", title = "qa-clip", kind = ProjectKind.VIDEO,
    assets = listOf(ProjectAsset("source", AssetKind.VIDEO, "assets/original", "qa-clip.mp4")),
    tracks = listOf(TimelineTrack("v1", TrackKind.VIDEO, listOf(TimelineClip("clip-1", "source", 0, 0, 3_000_000)))),
).withVideoTrim(510_000, 1_730_000, 3_000_000)

class Schema1FixtureTest {
    @Test fun legacyEncoderStaysByteIdentical() {
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
        assertEquals(SCHEMA1_VIDEO, ProjectCodec.encode(fixtureVideo))
    }

    @Test fun legacyDecoderReadsFixturesUnchanged() {
        assertEquals(fixturePhoto, ProjectCodec.decode(SCHEMA1_PHOTO))
        assertEquals(fixtureVideo, ProjectCodec.decode(SCHEMA1_VIDEO))
        assertEquals(fixturePhoto, ProjectCodec.decode(SCHEMA1_PHOTO.replace("    \"schemaVersion\": 1,\n", "")))
    }

    /** A legacy reader that accepted schema 2 would drop its revision on the next legacy save. */
    @Test fun legacyDecoderRejectsSchema2() {
        val current = ProjectDocumentCodec.encode(ProjectCheckpoint(3, fixturePhoto))
        assertFailsWith<IllegalArgumentException> { ProjectCodec.decode(current) }
    }
}
