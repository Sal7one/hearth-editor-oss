package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhotoLayerCommandTest {
    private val base = fixturePhoto.copy(redoEdits = emptyList())
    private val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
    private val layer = PhotoLayer("l1", image.id, 10, -5, 100, true)
    private val add = AddPhotoLayer(image, layer)
    private val added = add.applyTo(base)

    @Test
    fun documentsWithoutLayersKeepTheirBytes() {
        assertEquals(SCHEMA1_PHOTO, ProjectCodec.encode(fixturePhoto))
        assertEquals(fixturePhoto, ProjectCodec.decode(SCHEMA1_PHOTO))
        assertFalse(ProjectCodec.encode(fixturePhoto).contains("\"layer\""))
        val checkpoint = ProjectCheckpoint(4, fixturePhoto)
        assertFalse(ProjectDocumentCodec.encode(checkpoint).contains("\"layer\""))
        assertEquals(emptyList(), fixturePhoto.photoLayers())
        assertFalse(PhotoLayers.usesLayers(fixturePhoto))
        assertEquals(fixturePhoto.photoEdits, fixturePhoto.basePhotoEdits())
    }

    @Test
    fun layerChangesAreHistoryEntriesThatFoldIntoTheStack() {
        assertEquals(listOf(layer), added.photoLayers())
        assertEquals(base.assets + image, added.assets)
        assertEquals(base.photoEdits, added.basePhotoEdits())
        val entry = added.photoEdits.last()
        assertEquals(PhotoEditKind.LAYER, entry.kind)
        assertEquals(PhotoLayerEdit(PhotoLayerOp.ADD, layer), entry.layer)

        val mirror = ProjectCodec.encode(added)
        assertTrue(mirror.contains("\"kind\": \"LAYER\""), mirror)
        assertTrue(mirror.contains("\"op\": \"ADD\""), mirror)
        assertEquals(added, ProjectCodec.decode(mirror))
        val checkpoint = ProjectCheckpoint(9, added)
        assertEquals(
            DocumentRead.Opened(checkpoint, null),
            ProjectDocumentCodec.read(ProjectDocumentCodec.encode(checkpoint)),
        )

        val faded = SetPhotoLayerOpacity("l1", 100, 40).applyTo(added)
        assertEquals(listOf(layer.copy(opacityPercent = 40)), faded.photoLayers())
        val hidden = SetPhotoLayerVisibility("l1", true, false).applyTo(faded)
        assertEquals(listOf(layer.copy(opacityPercent = 40, visible = false)), hidden.photoLayers())
        val removed = RemovePhotoLayer(hidden.photoLayers().single()).applyTo(hidden)
        assertEquals(emptyList(), removed.photoLayers())
        // The removed layer's image stays while the history still names it.
        assertEquals(base.assets + image, removed.assets)
        assertEquals(base.photoEdits, removed.basePhotoEdits())
        assertEquals(removed, ProjectCodec.decode(ProjectCodec.encode(removed)))
    }

    @Test
    fun undoRedoAndExplicitInversesRestoreTheLayerStack() {
        val faded = SetPhotoLayerOpacity("l1", 100, 40).applyTo(added)
        val steps: List<Pair<EditorProject, DocumentCommand>> =
            listOf(
                base to add,
                added to SetPhotoLayerOpacity("l1", 100, 40),
                added to SetPhotoLayerVisibility("l1", true, false),
                faded to RemovePhotoLayer(faded.photoLayers().single()),
            )
        for ((before, command) in steps) {
            val after = command.applyTo(before)
            assertTrue(after != before)
            val undone = DocumentCommand.UndoPhotoEdit.applyTo(after)
            assertEquals(before.photoEdits, undone.photoEdits, command.toString())
            assertEquals(before.photoLayers(), undone.photoLayers(), command.toString())
            assertEquals(listOf(after.photoEdits.last()), undone.redoEdits)
            assertEquals(after, DocumentCommand.RedoPhotoEdit.applyTo(undone))

            val inverse = (command as PhotoLayerCommand).inverse(before)
            val restored = inverse.applyTo(after)
            assertEquals(before.photoLayers(), restored.photoLayers(), command.toString())
            assertEquals(before.basePhotoEdits(), restored.basePhotoEdits())
        }
        assertEquals(RemovePhotoLayer(layer), add.inverse(base))
        assertEquals(
            SetPhotoLayerOpacity("l1", 40, 100),
            SetPhotoLayerOpacity("l1", 100, 40).inverse(added),
        )
        assertEquals(
            AddPhotoLayer(image, layer),
            RemovePhotoLayer(layer).inverse(added),
        )
    }

    @Test
    fun staleOrInvalidCommandsAreRejectedWithoutChangingTheDocument() {
        val rejected: List<Pair<EditorProject, DocumentCommand>> =
            listOf(
                added to SetPhotoLayerOpacity("l1", 50, 40),
                added to SetPhotoLayerOpacity("l1", 100, 100),
                added to SetPhotoLayerOpacity("l1", 100, 101),
                added to SetPhotoLayerOpacity("missing", 100, 40),
                added to SetPhotoLayerVisibility("l1", false, true),
                added to SetPhotoLayerVisibility("l1", true, true),
                added to RemovePhotoLayer(layer.copy(opacityPercent = 50)),
                base to RemovePhotoLayer(layer),
                // Two live layers may not share one image.
                added to AddPhotoLayer(image, layer.copy(id = "l2")),
                base to AddPhotoLayer(base.assets.first(), layer.copy(assetId = "source")),
                base to AddPhotoLayer(image.copy(kind = AssetKind.VIDEO), layer),
                base to AddPhotoLayer(image, layer.copy(assetId = "other")),
                added to
                    AddPhotoLayer(image.copy(displayName = "changed.png"), layer.copy(id = "l2")),
                base to AddPhotoLayer(image.copy(relativePath = "assets/original"), layer),
                fixtureVideo to add,
            )
        for ((document, command) in rejected) {
            assertFailsWith<IllegalArgumentException>(command.toString()) {
                DocumentSchema.requireRules(command.applyTo(document))
            }
        }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("", "a", 0, 0, 1, true) }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("l", "a/b", 0, 0, 1, true) }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("l", "a", 16_385, 0, 1, true) }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("l", "a", 0, -16_385, 1, true) }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("l", "a", 0, 0, -1, true) }
        assertFailsWith<IllegalArgumentException> { PhotoLayer("l", "a", 0, 0, 101, true) }
        assertFailsWith<IllegalArgumentException> {
            PhotoEdit(
                PhotoEditKind.LAYER,
                1,
                0,
                0,
                0,
                layer = PhotoLayerEdit(PhotoLayerOp.ADD, layer),
            )
        }
        assertFailsWith<IllegalArgumentException> { PhotoEdit(PhotoEditKind.LAYER) }
        assertFailsWith<IllegalArgumentException> {
            PhotoEdit(PhotoEditKind.GRAYSCALE, layer = PhotoLayerEdit(PhotoLayerOp.ADD, layer))
        }
    }

    @Test
    fun journalReplaysLayerCommandsAndRefusesAStaleRevision() {
        val start = ProjectCheckpoint(3, base)
        val commands =
            listOf(
                add,
                SetPhotoLayerOpacity("l1", 100, 70),
                SetPhotoLayerVisibility("l1", true, false),
                DocumentCommand.UndoPhotoEdit,
                DocumentCommand.RedoPhotoEdit,
                RemovePhotoLayer(layer.copy(opacityPercent = 70, visible = false)),
            )
        var state = start
        var journal = ByteArray(0)
        for (command in commands) {
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, state.revision, command)
                )
            journal += ready.record
            state = ready.next
        }
        assertEquals(9, state.revision)
        assertEquals(emptyList(), state.project.photoLayers())
        val text = journal.decodeToString()
        listOf(
                "photo.layer.add",
                "photo.layer.opacity",
                "photo.layer.visibility",
                "photo.layer.remove",
            )
            .forEach { assertTrue(text.contains("\"type\":\"$it\""), it) }
        val replay = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, journal))
        assertEquals(state, replay.state)
        assertEquals(commands.size, replay.applied)

        val stale =
            AutosaveJournal.prepareAppend(state, state.revision - 1, DocumentCommand.UndoPhotoEdit)
        assertEquals(AppendResult.Conflict(8, 9), stale)
        val staleValue =
            AutosaveJournal.prepareAppend(
                ProjectCheckpoint(4, add.applyTo(base)),
                4,
                SetPhotoLayerOpacity("l1", 70, 50),
            )
        assertIs<AppendResult.Rejected>(staleValue)
    }

    @Test
    fun strictRulesRejectDamagedLayerHistory() {
        val good = ProjectCodec.encode(added)
        // The layer image is missing, is not a photo, or the entry names another image.
        listOf(
                good.replace(
                    "\"id\": \"layer-a\",\n            \"kind\": \"PHOTO\"",
                    "\"id\": \"layer-a\",\n            \"kind\": \"VIDEO\"",
                ),
                good.replace("\"assetId\": \"layer-a\"", "\"assetId\": \"source\""),
                good.replace("\"opacityPercent\": 100", "\"opacityPercent\": 101"),
                good.replace("\"op\": \"ADD\"", "\"op\": \"REMOVE\""),
                good.replace("\"op\": \"ADD\"", "\"op\": \"GROW\""),
            )
            .forEach { damaged ->
                assertTrue(damaged != good)
                assertFailsWith<IllegalArgumentException>(damaged.takeLast(400)) {
                    ProjectCodec.decode(damaged)
                }
            }
        // In a layered document, an image no history entry names cannot hide.
        val stray = image.copy(id = "stray", relativePath = "assets/stray")
        assertFailsWith<IllegalArgumentException> {
            added.copy(assets = added.assets + stray).validate()
        }
        // Pre-layer leniency is unchanged: the legacy reader still accepts an extra asset in a
        // document with no layer change, and adding a base edit never drops it.
        val legacyExtra = base.copy(assets = base.assets + stray)
        assertEquals(legacyExtra, ProjectCodec.decode(ProjectCodec.encode(legacyExtra)))
        assertEquals(
            legacyExtra.assets,
            legacyExtra.addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE)).assets,
        )
        assertFalse(PhotoLayers.usesLayers(legacyExtra))
        // Redo must still fold: an opacity change for a layer that never existed is refused.
        val danglingRedo =
            base.copy(
                redoEdits =
                    listOf(
                        PhotoEdit(
                            PhotoEditKind.LAYER,
                            layer =
                                PhotoLayerEdit(
                                    PhotoLayerOp.OPACITY,
                                    layer.copy(opacityPercent = 5),
                                ),
                        )
                    )
            )
        assertFailsWith<IllegalArgumentException> { danglingRedo.validate() }
        // Two live layers sharing one image cannot be forged into the history.
        val forged =
            added.copy(
                photoEdits =
                    added.photoEdits +
                        PhotoEdit(
                            PhotoEditKind.LAYER,
                            layer =
                                PhotoLayerEdit(
                                    PhotoLayerOp.ADD,
                                    layer.copy(id = "l2"),
                                ),
                        )
            )
        assertFailsWith<IllegalArgumentException> { forged.validate() }
        assertFailsWith<IllegalArgumentException> { ProjectCheckpoint(1, forged) }
    }

    @Test
    fun discardingRedoPrunesLayerImagesTheHistoryNoLongerNames() {
        val undone = added.undoPhotoEdit()
        assertEquals(emptyList(), undone.photoLayers())
        assertEquals(base.assets + image, undone.assets, "Redo still needs the image")
        val edited = undone.addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE))
        assertEquals(base.assets, edited.assets)
        assertEquals(emptyList(), edited.redoEdits)
        DocumentSchema.requireRules(edited)
        val readded = AddPhotoLayer(image, layer).applyTo(undone)
        assertEquals(base.assets + image, readded.assets)
        assertEquals(listOf(layer), readded.photoLayers())
    }

    @Test
    fun layeredBundlesRequireTheLayerCapabilityEvenForRedo() {
        val required = ProjectBundleCodec.requiredCapabilities(added)
        assertEquals(
            listOf("document.schema.2", "photo.edit.v1", "photo.layers.v1"),
            required,
        )
        assertEquals(required, ProjectBundleCodec.requiredCapabilities(added.undoPhotoEdit()))
        assertFalse(
            ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS in
                ProjectBundleCodec.requiredCapabilities(fixturePhoto)
        )

        val hashes = listOf("a".repeat(64), "f".repeat(64))
        val payloads = hashes.map { BundlePayload("assets/$it", 2348, it, "image/png") }
        val manifest =
            ProjectBundleManifest(
                format = ProjectBundleFormat.FORMAT,
                formatVersion = 1,
                minReaderVersion = 1,
                writer = BundleWriter("com.sal7one.heartheditor", "0.1.0"),
                project = BundleProject(added.id, 7, ProjectKind.PHOTO),
                document = BundleDocument(ProjectBundleFormat.DOCUMENT, 2, 512, "b".repeat(64)),
                requiredCapabilities = required,
                optionalCapabilities = emptyList(),
                payloads = payloads,
                assets =
                    listOf(
                        BundleAsset(
                            "source",
                            AssetKind.PHOTO,
                            payloads[0].path,
                            BundleMedia(600, 600),
                        ),
                        BundleAsset(
                            image.id,
                            AssetKind.PHOTO,
                            payloads[1].path,
                            BundleMedia(40, 30),
                        ),
                    ),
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
                            488,
                            600,
                        ),
                    ),
            )
        val entries =
            setOf(
                "mimetype",
                ProjectBundleFormat.MANIFEST,
                ProjectBundleFormat.DOCUMENT,
                ProjectBundleFormat.THUMBNAIL,
                ProjectBundleFormat.MERGED,
            ) + payloads.map { it.path }
        val checkpoint = ProjectCheckpoint(7, added)
        ProjectBundleCodec.validate(manifest, checkpoint, entries)
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(
                manifest.copy(requiredCapabilities = required - "photo.layers.v1"),
                checkpoint,
                entries,
            )
        }
        val olderReader =
            ProjectBundleFormat.READABLE_CAPABILITIES - ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS
        val refusal =
            assertFailsWith<BundleCapabilityException> {
                ProjectBundleCodec.checkCapabilities(manifest, olderReader)
            }
        assertEquals(setOf("photo.layers.v1"), refusal.missing)
        // Without layer changes a second asset is still refused, as before layers existed.
        val noLayers = base.copy(assets = base.assets + image)
        assertFailsWith<BundleFormatException> {
            ProjectBundleCodec.validate(
                manifest.copy(
                    requiredCapabilities = ProjectBundleCodec.requiredCapabilities(noLayers)
                ),
                ProjectCheckpoint(7, noLayers),
                entries,
            )
        }
        // A layer image outside assets/ is refused.
        assertFailsWith<IllegalArgumentException> {
            ProjectBundleCodec.validate(
                manifest,
                ProjectCheckpoint(
                    7,
                    added.copy(
                        assets = listOf(added.assets[0], image.copy(relativePath = "layer-a"))
                    ),
                ),
                entries,
            )
        }
    }
}
