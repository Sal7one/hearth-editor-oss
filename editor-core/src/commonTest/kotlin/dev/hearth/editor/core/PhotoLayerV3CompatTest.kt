package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Everything written before layers v3 decodes and encodes to the same bytes it always did. */
class PhotoLayerV3CompatTest {
    private val fx = LayerFixtures
    private val document = "document.schema.2"
    private val edit = "photo.edit.v1"
    private val olderReader =
        ProjectBundleFormat.READABLE_CAPABILITIES -
            setOf("photo.layers.v3", "photo.filters.v1", "photo.undo-groups.v2")
    private val newKeys =
        listOf(
                "filters",
                "transform",
                "sourceId",
                "flipHorizontal",
                "flipVertical",
                "quarterTurns",
                "scalePercent",
            )
            .map { "\"$it\"" }

    private fun layerEdit(op: PhotoLayerOp, layer: PhotoLayer, stroke: LayerStroke? = null) =
        PhotoEdit(PhotoEditKind.LAYER, layer = PhotoLayerEdit(op, layer, stroke))

    private val dimmed = fx.imageLayer.copy(opacityPercent = 80)
    private val layersV1 =
        fx.base.copy(
            assets = fx.base.assets + fx.image,
            photoEdits =
                fx.base.photoEdits +
                    listOf(
                        layerEdit(PhotoLayerOp.ADD, fx.imageLayer),
                        layerEdit(PhotoLayerOp.OPACITY, dimmed),
                        layerEdit(PhotoLayerOp.VISIBILITY, dimmed.copy(visible = false)),
                    ),
        )
    private val layersV2 =
        listOf<DocumentCommand>(
                AddPhotoLayer(fx.image, fx.imageLayer),
                AddGeneratedPhotoLayer(fx.textLayer),
                AddGeneratedPhotoLayer(fx.paintLayer),
                SetPhotoLayerBlend("t1", PhotoBlendMode.NORMAL, PhotoBlendMode.MULTIPLY),
                SetPhotoLayerMask("l1", true),
                AddLayerStroke("l1", fx.maskErase),
                ReorderPhotoLayer("p1", 2, 0),
                AddLayerStroke("p1", fx.brush),
            )
            .fold(fx.base) { doc, command -> command.applyTo(doc) }
            .undoPhotoEdit()
    private val journalCommands: List<DocumentCommand> =
        listOf(
            AddPhotoLayer(fx.image, fx.imageLayer),
            AddGeneratedPhotoLayer(fx.textLayer),
            SetPhotoLayerMask("l1", true),
            AddLayerStroke("l1", fx.maskErase),
            SetPhotoLayerBlend("t1", PhotoBlendMode.NORMAL, PhotoBlendMode.MULTIPLY),
            DocumentCommand.UndoPhotoEdit,
        )
    private val journalBytes = LAYERS_V2_JOURNAL.joinToString("") { it + "\n" }.encodeToByteArray()

    @Test
    fun aLayersV1Schema1DocumentKeepsItsBytes() {
        val decoded = ProjectCodec.decode(LAYERS_V1_SCHEMA1)
        assertEquals(layersV1, decoded)
        assertEquals(LAYERS_V1_SCHEMA1, ProjectCodec.encode(decoded))
        assertEquals(LAYERS_V1_SCHEMA1, ProjectCodec.encode(layersV1))
        val layer = decoded.photoLayers().single()
        assertEquals(dimmed.copy(visible = false), layer)
        assertEquals(emptyList(), layer.filters)
        assertTrue(layer.transform.isIdentity)
        assertFalse(PhotoLayers.usesLayersV2(decoded))
        assertFalse(PhotoLayers.usesLayersV3(decoded))

        val migrated = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(LAYERS_V1_SCHEMA1))
        assertEquals(ProjectCheckpoint(0, layersV1), migrated.checkpoint)
        assertEquals(1, migrated.migratedFrom)
        val current = ProjectDocumentCodec.encode(migrated.checkpoint)
        newKeys.forEach { assertFalse(it in current, it) }
        assertEquals(
            DocumentRead.Opened(migrated.checkpoint, null),
            ProjectDocumentCodec.read(current),
        )
    }

    @Test
    fun aLayersV2Schema2DocumentKeepsItsBytes() {
        val checkpoint = ProjectCheckpoint(9, layersV2)
        assertEquals(LAYERS_V2_DOCUMENT, ProjectDocumentCodec.encode(checkpoint))
        val opened = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(LAYERS_V2_DOCUMENT))
        assertEquals(checkpoint, opened.checkpoint)
        assertNull(opened.migratedFrom)
        assertEquals(LAYERS_V2_DOCUMENT, ProjectDocumentCodec.encode(opened.checkpoint))

        val project = opened.checkpoint.project
        val live = project.livePhotoLayers()
        assertEquals(listOf("p1", "l1", "t1"), live.map { it.layer.id })
        assertEquals(listOf(fx.maskErase), live[1].maskStrokes)
        assertEquals(PhotoBlendMode.MULTIPLY, live[2].layer.blend)
        assertEquals(listOf(fx.brush), project.redoPhotoEdit().livePhotoLayers()[0].paintStrokes)
        assertTrue(live.all { it.layer.filters.isEmpty() && it.layer.transform.isIdentity })
        assertFalse(PhotoLayers.usesLayersV3(project))
        val mirror = ProjectCodec.encode(project)
        assertEquals(project, ProjectCodec.decode(mirror))
        assertEquals(mirror, ProjectCodec.encode(ProjectCodec.decode(mirror)))
    }

    @Test
    fun aJournalWrittenBeforeLayersV3KeepsItsBytesAndReplays() {
        val start = ProjectCheckpoint(0, fx.base)
        var state = start
        journalCommands.forEachIndexed { index, command ->
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, index.toLong(), command),
                    command.toString(),
                )
            assertEquals(LAYERS_V2_JOURNAL[index] + "\n", ready.record.decodeToString())
            state = ready.next
        }
        val replay = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, journalBytes))
        assertEquals(state, replay.state)
        assertEquals(6, replay.applied)
        assertEquals(0, replay.superseded)
        assertNull(replay.discardedTail)
        assertEquals(JournalSize(journalBytes.size, 6), replay.valid)
        assertEquals(6L, state.revision)

        val live = state.project.livePhotoLayers()
        assertEquals(listOf("l1", "t1"), live.map { it.layer.id })
        assertEquals(listOf(fx.maskErase), live[0].maskStrokes)
        assertEquals(PhotoBlendMode.NORMAL, live[1].layer.blend)
        assertEquals(PhotoBlendMode.MULTIPLY, state.project.redoPhotoEdit().photoLayers()[1].blend)
        assertEquals(
            listOf(document, edit, "photo.layers.v1", "photo.layers.v2"),
            ProjectBundleCodec.requiredCapabilities(state.project),
        )
    }

    @Test
    fun anOldJournalContinuesWithTheNewCommandsUnderTheNewRules() {
        val start = ProjectCheckpoint(0, fx.base)
        val replayed = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, journalBytes))
        val filter = SetPhotoLayerFilters("l1", emptyList(), listOf(fx.sepia))
        val ready =
            assertIs<AppendResult.Ready>(AutosaveJournal.prepareAppend(replayed.state, 6, filter))
        assertEquals(7L, ready.next.revision)
        val extended = AutosaveJournal.replay(start, journalBytes + ready.record)
        assertEquals(ready.next, assertIs<ReplayResult.Recovered>(extended).state)
        assertEquals(listOf(fx.sepia), ready.next.project.photoLayers()[0].filters)

        // "l1" already has a mask stroke; "t1" has none.
        val turn = { id: String -> SetPhotoLayerTransform(id, PhotoLayerTransform(), fx.turned) }
        val refused = AutosaveJournal.prepareAppend(replayed.state, 6, turn("l1"))
        assertEquals(
            "Transform a layer before painting its mask",
            assertIs<AppendResult.Rejected>(refused).reason,
        )
        val turned =
            assertIs<AppendResult.Ready>(
                AutosaveJournal.prepareAppend(replayed.state, 6, turn("t1"))
            )
        assertEquals(fx.turned, turned.next.project.photoLayers()[1].transform)
    }

    @Test
    fun oldShapesNeverEncodeAnyLayersV3Key() {
        val documents =
            listOf(fx.added, fx.stacked, fx.painted, fx.maskedStroked, layersV1, layersV2)
        val texts =
            documents.flatMap {
                listOf(
                    ProjectCodec.encode(it),
                    ProjectDocumentCodec.encode(ProjectCheckpoint(3, it)),
                )
            } + listOf(LAYERS_V1_SCHEMA1, LAYERS_V2_DOCUMENT) + LAYERS_V2_JOURNAL
        texts.forEach { text -> newKeys.forEach { assertFalse(it in text, it) } }

        val explicit =
            fx.imageLayer.copy(
                filters = emptyList(),
                transform = PhotoLayerTransform(false, false, 0, 100),
            )
        assertEquals(fx.imageLayer, explicit)
        val everything =
            fx.added
                .setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60)
                .setPhotoLayerTransform("l1", PhotoLayerTransform(true, true, 1, 150))
                .duplicatePhotoLayer("l1", "l2", 5, 6)
        val text = ProjectCodec.encode(everything)
        newKeys.forEach { assertTrue(it in text, it) }
    }

    @Test
    fun theNewFieldsEncodeOnlyWhenTheyDifferFromTheirDefaults() {
        val partial =
            listOf(
                PhotoLayerTransform(flipHorizontal = true) to
                    "\"transform\":{\"flipHorizontal\":true}",
                PhotoLayerTransform(flipVertical = true) to "\"transform\":{\"flipVertical\":true}",
                PhotoLayerTransform(quarterTurns = 3) to "\"transform\":{\"quarterTurns\":3}",
                PhotoLayerTransform(scalePercent = 10) to "\"transform\":{\"scalePercent\":10}",
            )
        for ((transform, expected) in partial) {
            val turned = fx.added.setPhotoLayerTransform("l1", transform)
            val encoded = ProjectDocumentCodec.encode(ProjectCheckpoint(2, turned))
            assertTrue(expected in encoded, expected)
            assertEquals(1, Regex("\"transform\"").findAll(encoded).count())
        }

        val head =
            "\"id\":\"l1\",\"assetId\":\"layer-a\",\"x\":10,\"y\":20,\"opacityPercent\":100,\"visible\":true"
        val filters =
            "\"filters\":[{\"kind\":\"EXPOSURE\",\"amount\":50},{\"kind\":\"SEPIA\",\"amount\":60}]"
        val transform =
            "\"transform\":{\"flipHorizontal\":true,\"quarterTurns\":1,\"scalePercent\":150}"
        val doc =
            fx.added
                .setPhotoLayerFilters("l1", emptyList(), listOf(fx.exposure, fx.sepia))
                .setPhotoLayerTransform("l1", fx.turned)
                .duplicatePhotoLayer("l1", "l2", 50, 60)
        val text = ProjectDocumentCodec.encode(ProjectCheckpoint(3, doc))
        listOf(
                "{\"op\":\"FILTER\",\"layer\":{${head},${filters}}}",
                "{\"op\":\"TRANSFORM\",\"layer\":{${head},${filters},${transform}}}",
                "{\"op\":\"DUPLICATE\",\"layer\":{\"id\":\"l2\",\"assetId\":\"layer-a\",\"x\":50,\"y\":60," +
                    "\"opacityPercent\":100,\"visible\":true,${filters},${transform}},\"sourceId\":\"l1\"}",
            )
            .forEach { assertTrue(it in text, it) }
        val opened = assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(text))
        assertEquals(ProjectCheckpoint(3, doc), opened.checkpoint)
        assertEquals(text, ProjectDocumentCodec.encode(opened.checkpoint))
    }

    @Test
    fun oldShapesKeepTheirCapabilitiesAndStayReadableByAnOlderReader() {
        val layersV1Needs = listOf(document, edit, "photo.layers.v1")
        val layersV2Needs = listOf(document, edit, "photo.layers.v1", "photo.layers.v2")
        val toned =
            fx.base
                .addPhotoEdit(PhotoAdjustments.exposure(10))
                .addPhotoEdit(PhotoAdjustments.straighten(600, 488, 300))
                .addPhotoEdit(PhotoEdit(PhotoEditKind.GRAYSCALE_OFF))
        val cases =
            listOf(
                fx.base to listOf(document, edit),
                fx.added to layersV1Needs,
                layersV1 to layersV1Needs,
                fx.stacked to layersV2Needs,
                fx.painted to layersV2Needs,
                fx.maskedStroked to layersV2Needs,
                layersV2 to layersV2Needs,
                toned to
                    listOf(
                        document,
                        edit,
                        "photo.filter-choice.v1",
                        "photo.adjust.v1",
                        "photo.straighten.v1",
                    ),
            )
        cases.forEachIndexed { index, (project, needs) ->
            assertEquals(needs, ProjectBundleCodec.requiredCapabilities(project), "case $index")
            val (manifest, entries) = photoManifestFor(project, 4)
            assertEquals(needs, manifest.requiredCapabilities)
            ProjectBundleCodec.validate(manifest, ProjectCheckpoint(4, project), entries)
            ProjectBundleCodec.validate(
                manifest,
                ProjectCheckpoint(4, project),
                entries,
                olderReader,
            )
        }
        val names =
            setOf(
                "document.schema.2",
                "photo.edit.v1",
                "photo.resize.v1",
                "photo.layers.v1",
                "photo.layers.v2",
                "photo.filter-choice.v1",
                "photo.adjust.v1",
                "photo.straighten.v1",
            )
        assertTrue(ProjectBundleFormat.READABLE_CAPABILITIES.containsAll(names))
        assertEquals(
            names +
                setOf(
                    "photo.layers.v3",
                    "photo.filters.v1",
                    "photo.undo-groups.v1",
                    "photo.undo-groups.v2",
                    "video.history.v1",
                ),
            ProjectBundleFormat.READABLE_CAPABILITIES,
        )
    }
}
