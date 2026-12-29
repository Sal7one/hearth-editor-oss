package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProjectMigrationTest {
    @Test fun schema1MigratesInMemoryAtRevisionZeroAndRoundTripsAsSchema2() {
        listOf(SCHEMA1_PHOTO to fixturePhoto, SCHEMA1_VIDEO to fixtureVideo).forEach { (legacy, project) ->
            val opened = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(legacy))
            assertEquals(DocumentSchema.LEGACY, opened.migratedFrom)
            assertEquals(ProjectCheckpoint(0, project), opened.checkpoint)
            val current = ProjectDocumentCodec.encode(opened.checkpoint)
            assertTrue(current.startsWith("{\"schemaVersion\":2,\"revision\":0,"))
            assertEquals(DocumentRead.Opened(opened.checkpoint, null), ProjectDocumentCodec.read(current))
        }
        val unversioned = SCHEMA1_PHOTO.replace("    \"schemaVersion\": 1,\n", "")
        assertEquals(DocumentRead.Opened(ProjectCheckpoint(0, fixturePhoto), 1), ProjectDocumentCodec.read(unversioned))
    }

    @Test fun schema2PreservesRevisionRelativeAssetsAndMicroseconds() {
        val checkpoint = ProjectCheckpoint(41, fixtureVideo)
        val reopened = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(ProjectDocumentCodec.encode(checkpoint)))
        assertEquals(checkpoint, reopened.checkpoint)
        assertEquals("assets/original", reopened.checkpoint.project.assets.single().relativePath)
        assertEquals(VideoTrimPlan(fixtureVideo.assets.single(), 510_000, 1_730_000), reopened.checkpoint.project.singleVideoTrimPlan())
    }

    @Test fun newerSchemaIsLeftUntouched() {
        val current = ProjectDocumentCodec.encode(ProjectCheckpoint(1, fixturePhoto))
        assertEquals(DocumentRead.Unsupported(3), ProjectDocumentCodec.read(current.replace("\"schemaVersion\":2", "\"schemaVersion\":3")))
    }

    @Test fun malformedOrOversizedDocumentsAreInvalid() {
        val current = ProjectDocumentCodec.encode(ProjectCheckpoint(1, fixturePhoto))
        listOf(
            "", "[]", "{", "null",
            current.replace("\"schemaVersion\":2", "\"schemaVersion\":\"2\""),
            current.replace("\"schemaVersion\":2", "\"schemaVersion\":0"),
            current.replace("\"schemaVersion\":2", "\"schemaVersion\":2.5"),
            current.replace("\"revision\":1,", ""),
            current.replace("\"revision\":1", "\"revision\":-1"),
            current.replace("\"revision\":1", "\"revision\":1,\"extra\":true"),
            current.replace("\"relativePath\":\"assets/original\"", "\"relativePath\":\"../original\""),
            current.replace("\"relativePath\":\"assets/original\"", "\"relativePath\":\"/data/original\""),
            SCHEMA1_VIDEO.replace("\"assetId\": \"source\"", "\"assetId\": \"missing\""),
            SCHEMA1_PHOTO.replace("\"relativePath\": \"assets/original\"", "\"relativePath\": \"assets/../x\""),
            " ".repeat(DocumentSchema.MAX_DOCUMENT_BYTES + 1),
        ).forEach { text -> assertIs<DocumentRead.Invalid>(ProjectDocumentCodec.read(text), text.take(80)) }
    }

    /** Schema 1 accepted these; schema 2 refuses them, and the legacy reader still decides. */
    @Test fun strictRulesRefuseMigrationWithoutRewritingTheLegacyDocument() {
        val clip = fixtureVideo.tracks.single().clips.single()
        listOf(
            fixturePhoto.copy(assets = listOf(fixturePhoto.assets.single().copy(id = "my asset"))),
            fixturePhoto.copy(assets = fixturePhoto.assets + fixturePhoto.assets.single().copy(id = "copy", relativePath = "ASSETS/original")),
            fixturePhoto.copy(title = "line\nbreak"),
            fixturePhoto.copy(photoEdits = listOf(PhotoEdit(PhotoEditKind.CROP, Int.MAX_VALUE - 1, 0, 10, 10))),
            fixturePhoto.copy(photoEdits = listOf(PhotoEdit(PhotoEditKind.ROTATE_90, x = 5))),
            fixturePhoto.copy(redoEdits = List(DocumentSchema.MAX_PHOTO_HISTORY) { PhotoEdit(PhotoEditKind.GRAYSCALE) }),
            fixtureVideo.copy(tracks = listOf(fixtureVideo.tracks.single().copy(
                clips = listOf(clip.copy(startUs = Long.MAX_VALUE - 10))))),
            fixtureVideo.copy(tracks = listOf(fixtureVideo.tracks.single(), TimelineTrack("a1", TrackKind.AUDIO, listOf(clip)))),
        ).forEach { project ->
            val legacy = ProjectCodec.encode(project)
            assertIs<DocumentRead.MigrationRefused>(ProjectDocumentCodec.read(legacy))
            assertEquals(project, ProjectCodec.decode(legacy))
        }
    }

    @Test fun stableIdsUseABoundedPortableAlphabet() {
        listOf("source", "clip-1", "v1", "a.b_c", "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70", "x".repeat(128))
            .forEach { assertTrue(DocumentSchema.isValidId(it), it) }
        listOf("", "-a", ".hidden", "a b", "a/b", "a\\b", "é", "x".repeat(129))
            .forEach { assertFalse(DocumentSchema.isValidId(it), it) }
    }
}
