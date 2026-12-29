package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProjectBundleRoundTripTest {
    private val checkpoint = ProjectCheckpoint(7, fixturePhoto)
    private val hash = "a".repeat(64)
    private val payload = BundlePayload("assets/$hash", 2348, hash, "image/png")

    private val manifest =
        ProjectBundleManifest(
            format = ProjectBundleFormat.FORMAT,
            formatVersion = 1,
            minReaderVersion = 1,
            writer = BundleWriter("com.sal7one.heartheditor", "0.1.0"),
            project = BundleProject(fixturePhoto.id, 7, ProjectKind.PHOTO),
            document = BundleDocument(ProjectBundleFormat.DOCUMENT, 2, 512, "b".repeat(64)),
            requiredCapabilities = ProjectBundleCodec.requiredCapabilities(fixturePhoto),
            optionalCapabilities = emptyList(),
            payloads = listOf(payload),
            assets =
                listOf(BundleAsset("source", AssetKind.PHOTO, payload.path, BundleMedia(600, 600))),
            previews =
                listOf(
                    BundlePreview(
                        "thumbnail",
                        ProjectBundleFormat.THUMBNAIL,
                        900,
                        "c".repeat(64),
                        256,
                        256,
                    ),
                    BundlePreview(
                        "merged",
                        ProjectBundleFormat.MERGED,
                        2441,
                        "d".repeat(64),
                        480,
                        600,
                    ),
                ),
            provenance = BundleProvenance(fixturePhoto.id, 7),
        )
    private val entries =
        setOf(
            "mimetype",
            ProjectBundleFormat.MANIFEST,
            ProjectBundleFormat.DOCUMENT,
            payload.path,
            ProjectBundleFormat.THUMBNAIL,
            ProjectBundleFormat.MERGED,
        )

    @Test
    fun manifestRoundTripsCanonicallyAndValidates() {
        val text = ProjectBundleCodec.encode(manifest)
        assertTrue(
            text.startsWith(
                "{\"format\":\"hearthproj\",\"formatVersion\":1,\"minReaderVersion\":1,"
            ),
            text,
        )
        assertEquals(manifest, ProjectBundleCodec.decode(text))
        assertEquals(text, ProjectBundleCodec.encode(ProjectBundleCodec.decode(text)))
        ProjectBundleCodec.validate(manifest, checkpoint, entries)
        assertEquals(listOf("document.schema.2", "photo.edit.v1"), manifest.requiredCapabilities)
        assertEquals(
            listOf("document.schema.2", "video.trim.single.v1"),
            ProjectBundleCodec.requiredCapabilities(fixtureVideo),
        )
    }

    @Test
    fun optionalExtensionsDecodeButUnknownTopLevelFieldsDoNot() {
        val text = ProjectBundleCodec.encode(manifest)
        val extended = text.replace("\"extensions\":{}", "\"extensions\":{\"future\":{\"x\":1}}")
        ProjectBundleCodec.validate(ProjectBundleCodec.decode(extended), checkpoint, entries)
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.decode(
                text.replace("\"extensions\":{}", "\"extensions\":{},\"surprise\":1")
            )
        }
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.decode("[".repeat(40) + "]".repeat(40))
        }
        assertFailsWith<BundleFormatException> { ProjectBundleCodec.decode("{") }
    }

    @Test
    fun missingReaderCapabilityIsReportedAsSuch() {
        val video =
            manifest.copy(requiredCapabilities = manifest.requiredCapabilities + "layers.v1")
        val error =
            assertFailsWith<BundleCapabilityException> {
                ProjectBundleCodec.validate(video, checkpoint, entries)
            }
        assertEquals(setOf("layers.v1"), error.missing)
    }

    @Test
    fun allFilterUndoGroupRequiresV2EvenAfterUndoAndLegacyReaderRefusesIt() {
        val combined =
            PhotoEditBatch(List(11) { PhotoAdjustments.contrast(1) }).applyTo(fixturePhoto)
        for (project in listOf(combined, combined.undoPhotoEdit())) {
            val required = ProjectBundleCodec.requiredCapabilities(project)
            val expanded = manifest.copy(requiredCapabilities = required)
            val state = ProjectCheckpoint(7, project)
            ProjectBundleCodec.validate(expanded, state, entries)
            val error =
                assertFailsWith<BundleCapabilityException> {
                    ProjectBundleCodec.validate(
                        expanded,
                        state,
                        entries,
                        ProjectBundleFormat.READABLE_CAPABILITIES -
                            ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS_V2,
                    )
                }
            assertEquals(setOf("photo.undo-groups.v2"), error.missing)
        }
    }

    @Test
    fun validationUsesTheReadersSuppliedCapabilitySet() {
        val future = "photo.future.v1"
        val futureManifest =
            manifest.copy(requiredCapabilities = manifest.requiredCapabilities + future)
        assertFailsWith<BundleCapabilityException> {
            ProjectBundleCodec.validate(futureManifest, checkpoint, entries)
        }
        ProjectBundleCodec.validate(
            futureManifest,
            checkpoint,
            entries,
            ProjectBundleFormat.READABLE_CAPABILITIES + future,
        )
    }

    @Test
    fun resizeIsRequiredEvenInRedoAndAReaderWithoutItRefuses() {
        val resize =
            PhotoEdit(
                PhotoEditKind.RESIZE,
                width = 301,
                height = 201,
                resizePolicy = PhotoResizePolicy(),
            )
        val applied = fixturePhoto.copy(photoEdits = listOf(resize), redoEdits = emptyList())
        val required = ProjectBundleCodec.requiredCapabilities(applied)
        assertEquals(
            listOf("document.schema.2", "photo.edit.v1", "photo.resize.v1"),
            required,
        )
        assertEquals(
            required,
            ProjectBundleCodec.requiredCapabilities(
                applied.copy(photoEdits = emptyList(), redoEdits = listOf(resize))
            ),
        )
        val resizedManifest = manifest.copy(requiredCapabilities = required)
        ProjectBundleCodec.validate(resizedManifest, ProjectCheckpoint(7, applied), entries)
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(
                resizedManifest.copy(requiredCapabilities = required - "photo.resize.v1"),
                ProjectCheckpoint(7, applied),
                entries,
            )
        }
        val olderReader =
            ProjectBundleFormat.READABLE_CAPABILITIES - ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE
        val refusal =
            assertFailsWith<BundleCapabilityException> {
                ProjectBundleCodec.checkCapabilities(resizedManifest, olderReader)
            }
        assertEquals(setOf("photo.resize.v1"), refusal.missing)
    }

    @Test
    fun structuralMismatchesAreRejected() {
        val other = "e".repeat(64)
        listOf(
                manifest.copy(minReaderVersion = 2, formatVersion = 2),
                manifest.copy(format = "zip"),
                manifest.copy(requiredCapabilities = listOf("document.schema.2")),
                manifest.copy(project = manifest.project.copy(revision = 8)),
                manifest.copy(
                    project = manifest.project.copy(id = "0b5f3c9e-0000-4c1e-9f4b-2a6d8e1c3b70")
                ),
                manifest.copy(document = manifest.document.copy(schemaVersion = 1)),
                manifest.copy(document = manifest.document.copy(path = "doc.json")),
                manifest.copy(payloads = listOf(payload.copy(path = "assets/original"))),
                manifest.copy(payloads = listOf(payload.copy(sha256 = other))),
                manifest.copy(
                    payloads = listOf(payload.copy(bytes = ProjectBundleFormat.MAX_PHOTO_BYTES + 1))
                ),
                manifest.copy(assets = emptyList()),
                manifest.copy(
                    assets = manifest.assets + manifest.assets.single().copy(assetId = "extra")
                ),
                manifest.copy(
                    assets = listOf(manifest.assets.single().copy(kind = AssetKind.VIDEO))
                ),
                manifest.copy(
                    assets = listOf(manifest.assets.single().copy(payload = "assets/$other"))
                ),
                manifest.copy(previews = manifest.previews.drop(1)),
                manifest.copy(previews = listOf(manifest.previews.first().copy(width = 257))),
                manifest.copy(
                    previews = manifest.previews + manifest.previews.first().copy(role = "poster")
                ),
            )
            .forEach { invalid ->
                assertFailsWith<BundleFormatException>(invalid.toString().take(120)) {
                    ProjectBundleCodec.validate(invalid, checkpoint, entries)
                }
            }
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(manifest, checkpoint, entries + "extra.bin")
        }
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(manifest, checkpoint, entries - ProjectBundleFormat.MERGED)
        }
    }

    @Test
    fun unsafeEntryNamesAreRejected() {
        listOf(
                "",
                "/abs",
                "../x",
                "a/../b",
                "a/./b",
                "a//b",
                "a\\b",
                "c:x",
                "a\u0000b",
                "x".repeat(256),
            )
            .forEach { name ->
                assertFailsWith<BundleFormatException>(name) {
                    ProjectBundleCodec.checkEntryName(name)
                }
            }
        assertEquals("assets/abc", ProjectBundleCodec.checkEntryName("Assets/ABC"))
        assertEquals("previews/", ProjectBundleCodec.checkEntryName("previews/"))
    }

    @Test
    fun projectMetadataPathsAndMissingPhotoSourcesAreRejected() {
        listOf(
                "project.json",
                "document.checkpoint.json",
                "document.journal",
                "recovery/saved.json",
            )
            .forEach { path ->
                val unsafe =
                    fixturePhoto.copy(
                        assets = listOf(fixturePhoto.assets.single().copy(relativePath = path))
                    )
                assertFailsWith<BundleFormatException>(path) {
                    ProjectBundleCodec.validate(manifest, ProjectCheckpoint(7, unsafe), entries)
                }
            }
        val empty =
            fixturePhoto.copy(
                assets = emptyList(),
                photoEdits = emptyList(),
                redoEdits = emptyList(),
            )
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(
                manifest.copy(assets = emptyList(), payloads = emptyList()),
                ProjectCheckpoint(7, empty),
                entries - payload.path,
            )
        }
    }
}
