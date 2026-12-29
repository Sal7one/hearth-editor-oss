package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PhotoLayerV3Test {
    private val fx = LayerFixtures
    private val identity = PhotoLayerTransform()

    private fun EditorProject.only(): PhotoLayer = photoLayers().single()

    @Test
    fun filtersAreSetReplacedAndClearedAsOneHistoryEntryEach() {
        val sepia = fx.added.setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60)
        assertEquals(emptyList(), fx.added.only().filters)
        assertEquals(listOf(fx.sepia), sepia.only().filters)
        assertEquals(fx.added.photoEdits.size + 1, sepia.photoEdits.size)
        val entry = assertNotNull(sepia.photoEdits.last().layer)
        assertEquals(PhotoLayerOp.FILTER, entry.op)
        assertEquals(sepia.only(), entry.layer)
        assertEquals(null, entry.sourceId)

        val both = sepia.setPhotoLayerFilter("l1", PhotoFilterKind.EXPOSURE, 50)
        assertEquals(listOf(fx.exposure, fx.sepia), both.only().filters)
        val weaker = both.setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 20)
        val weakSepia = PhotoLayerFilter(PhotoFilterKind.SEPIA, 20)
        assertEquals(listOf(fx.exposure, weakSepia), weaker.only().filters)
        val onlySepia = weaker.setPhotoLayerFilter("l1", PhotoFilterKind.EXPOSURE)
        assertEquals(listOf(weakSepia), onlySepia.only().filters)
        val cleared = weaker.clearPhotoLayerFilters("l1")
        assertEquals(emptyList(), cleared.only().filters)
        assertEquals(fx.added.photoLayers(), cleared.photoLayers())
        val entries = cleared.photoEdits.drop(fx.added.photoEdits.size)
        assertEquals(4, entries.size)
        assertTrue(entries.all { it.layer?.op == PhotoLayerOp.FILTER })
    }

    @Test
    fun anyLayerKindTakesFiltersAndTextAndImageLayersTakeATransform() {
        val filtered =
            fx.stacked
                .setPhotoLayerFilter("l1", PhotoFilterKind.CONTRAST, -40)
                .setPhotoLayerFilter("t1", PhotoFilterKind.HUE, 90)
                .setPhotoLayerFilter("p1", PhotoFilterKind.BLUR, 30)
        assertEquals(listOf("l1", "t1", "p1"), filtered.photoLayers().map { it.id })
        assertEquals(listOf(-40, 90, 30), filtered.photoLayers().map { it.filters.single().amount })
        val flipped = PhotoLayerTransform(flipVertical = true)
        val transformed =
            fx.stacked.setPhotoLayerTransform("l1", fx.turned).setPhotoLayerTransform("t1", flipped)
        assertEquals(listOf(fx.turned, flipped, identity), transformed.photoLayers().map { it.transform })
    }

    @Test
    fun aTransformIsOneHistoryEntryAndCanReturnToIdentity() {
        val turned = fx.added.setPhotoLayerTransform("l1", fx.turned)
        assertEquals(fx.turned, turned.only().transform)
        val entry = assertNotNull(turned.photoEdits.last().layer)
        assertEquals(PhotoLayerOp.TRANSFORM, entry.op)
        assertEquals(turned.only(), entry.layer)
        assertEquals(turned, fx.added.setPhotoLayerTransform("l1", identity, fx.turned))
        assertEquals(45 to 60, turned.only().transform.footprint(40, 30))
        val flipped = PhotoLayerTransform(flipVertical = true)
        val next = turned.setPhotoLayerTransform("l1", fx.turned, flipped)
        assertEquals(flipped, next.only().transform)
        val back = next.setPhotoLayerTransform("l1", identity)
        assertTrue(back.only().transform.isIdentity)
        assertEquals(fx.added.photoLayers(), back.photoLayers())
        assertEquals(fx.added.photoEdits.size + 3, back.photoEdits.size)
    }

    @Test
    fun aMaskWithoutStrokesAllowsATransformAndRemovingTheMaskAllowsItAgain() {
        val masked = SetPhotoLayerMask("l1", true).applyTo(fx.added)
        val turned = masked.setPhotoLayerTransform("l1", fx.turned)
        assertTrue(turned.only().masked)
        val stroked = AddLayerStroke("l1", fx.maskErase).applyTo(turned)
        assertEquals(fx.turned, stroked.only().transform)
        assertEquals(listOf(fx.maskErase), stroked.livePhotoLayers().single().maskStrokes)
        val unmasked = SetPhotoLayerMask("l1", false).applyTo(stroked)
        assertEquals(emptyList(), unmasked.livePhotoLayers().single().maskStrokes)
        assertTrue(unmasked.setPhotoLayerTransform("l1", identity).only().transform.isIdentity)
    }

    @Test
    fun aDuplicateSitsDirectlyAboveItsSourceAndSharesAnImageAsset() {
        val dup = fx.stacked.duplicatePhotoLayer("l1", "l2", 50, 60)
        assertEquals(listOf("l1", "l2", "t1", "p1"), dup.photoLayers().map { it.id })
        val copy = dup.photoLayers()[1]
        assertEquals(fx.imageLayer.copy(id = "l2", x = 50, y = 60), copy)
        assertEquals(fx.image.id, copy.assetId)
        assertEquals(fx.stacked.assets, dup.assets)
        assertEquals(fx.stacked.photoEdits.size + 1, dup.photoEdits.size)
        val entry = assertNotNull(dup.photoEdits.last().layer)
        assertEquals(PhotoLayerOp.DUPLICATE, entry.op)
        assertEquals("l1", entry.sourceId)
        assertEquals(copy, entry.layer)
        assertEquals(
            listOf("l1", "t1", "t2", "p1"),
            fx.stacked.duplicatePhotoLayer("t1", "t2", 31, 41).photoLayers().map { it.id },
        )
        assertEquals(
            listOf("l1", "t1", "p1", "p2"),
            fx.stacked.duplicatePhotoLayer("p1", "p2", 0, 0).photoLayers().map { it.id },
        )
        val edge = fx.added.duplicatePhotoLayer("l1", "l2", -16_384, 16_384).photoLayers()[1]
        assertEquals(-16_384 to 16_384, edge.x to edge.y)
    }

    @Test
    fun aPaintDuplicateKeepsThePositionOfItsSource() {
        val dup = fx.stacked.duplicatePhotoLayer("p1", "p2", 99, 99)
        assertEquals(fx.paintLayer.copy(id = "p2"), dup.photoLayers()[3])
        val inverse = DuplicatePhotoLayer("p1", "p2", 99, 99).inverse(fx.stacked)
        assertEquals(RemovePhotoLayer(fx.paintLayer.copy(id = "p2")), inverse)
    }

    @Test
    fun aDuplicateCopiesEveryPropertyOfItsSource() {
        val styled =
            fx.stacked
                .setPhotoLayerBlend("l1", PhotoBlendMode.NORMAL, PhotoBlendMode.MULTIPLY)
                .setPhotoLayerOpacity("l1", 100, 70)
                .setPhotoLayerVisibility("l1", true, false)
                .setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60)
                .setPhotoLayerFilter("l1", PhotoFilterKind.EXPOSURE, 50)
                .setPhotoLayerTransform("l1", fx.turned)
        val source = styled.photoLayers()[0]
        val dup = styled.duplicatePhotoLayer("l1", "l2", 5, 6).photoLayers()[1]
        assertEquals(source.copy(id = "l2", x = 5, y = 6), dup)
        assertEquals(PhotoBlendMode.MULTIPLY, dup.blend)
        assertEquals(70, dup.opacityPercent)
        assertEquals(false, dup.visible)
        assertEquals(listOf(fx.exposure, fx.sepia), dup.filters)
        assertEquals(fx.turned, dup.transform)
        val text = fx.stacked.duplicatePhotoLayer("t1", "t2", 0, 0)
        assertEquals(fx.title, text.photoLayers()[2].text)
        val edited =
            text.setPhotoLayerText("t2", fx.title, fx.title.copy(text = "Hegra"))
        assertEquals(fx.title, edited.photoLayers()[1].text)
        assertEquals("Hegra", edited.photoLayers()[2].text?.text)
    }

    @Test
    fun aDuplicateOfAMaskedAndPaintedLayerInheritsCopiesOfItsStrokes() {
        val live = fx.painted.livePhotoLayers()
        assertEquals(listOf("p1", "l1", "t1"), live.map { it.layer.id })
        assertEquals(listOf(fx.brush), live[0].paintStrokes)
        assertEquals(listOf(fx.maskErase), live[0].maskStrokes)

        val dup = fx.painted.duplicatePhotoLayer("p1", "p2", 0, 0)
        val copied = dup.livePhotoLayers()
        assertEquals(listOf("p1", "p2", "l1", "t1"), copied.map { it.layer.id })
        assertEquals(live[0], copied[0])
        assertEquals(live[0].copy(layer = live[0].layer.copy(id = "p2")), copied[1])
        assertEquals(live.drop(1), copied.drop(2))
        assertEquals(copied, PhotoLayers.live(dup, dup.photoEdits))
        assertEquals(copied.map { it.layer }, dup.photoLayers())
        val (layer, paintStrokes, maskStrokes) = copied[1]
        assertEquals("p2", layer.id)
        assertEquals(listOf(fx.brush), paintStrokes)
        assertEquals(listOf(fx.maskErase), maskStrokes)

        val extra = fx.maskErase.copy(points = listOf(16, 32))
        val more = AddLayerStroke("p2", extra).applyTo(dup)
        assertEquals(listOf(fx.maskErase), more.layerNamed("p1").maskStrokes)
        assertEquals(listOf(fx.maskErase, extra), more.layerNamed("p2").maskStrokes)
        assertEquals(listOf(fx.brush), more.layerNamed("p2").paintStrokes)
        val unmasked = SetPhotoLayerMask("p2", false).applyTo(more)
        assertEquals(emptyList(), unmasked.layerNamed("p2").maskStrokes)
        assertEquals(listOf(fx.brush), unmasked.layerNamed("p2").paintStrokes)
        assertEquals(listOf(fx.maskErase), unmasked.layerNamed("p1").maskStrokes)
    }

    @Test
    fun aMaskedImageDuplicateInheritsItsMaskStrokesAndSoRefusesATransform() {
        val dup = fx.maskedStroked.duplicatePhotoLayer("l1", "l2", 0, 0)
        val live = dup.livePhotoLayers()
        assertEquals(listOf("l1", "l2"), live.map { it.layer.id })
        assertTrue(live[1].layer.masked)
        assertEquals(live[0].maskStrokes, live[1].maskStrokes)
        assertEquals(listOf(fx.maskErase), live[1].maskStrokes)
        assertEquals(fx.maskedStroked.assets, dup.assets)
        val error =
            assertFailsWith<IllegalArgumentException> { dup.setPhotoLayerTransform("l2", fx.turned) }
        assertEquals("Transform a layer before painting its mask", error.message)
    }

    private fun assertUndoRedo(before: EditorProject, command: DocumentCommand) {
        val after = command.applyTo(before)
        val undone = after.undoPhotoEdit()
        assertEquals(before.livePhotoLayers(), undone.livePhotoLayers(), command.toString())
        assertEquals(before.photoEdits, undone.photoEdits)
        assertEquals(listOf(after.photoEdits.last()), undone.redoEdits)
        val redone = undone.redoPhotoEdit()
        assertEquals(after, redone, command.toString())
        assertEquals(after.livePhotoLayers(), redone.livePhotoLayers())
        undone.validate()
        redone.validate()
    }

    @Test
    fun undoAndRedoRestoreEveryNewOperation() {
        val filtered = fx.added.setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60)
        val turned = fx.added.setPhotoLayerTransform("l1", fx.turned)
        assertUndoRedo(fx.added, SetPhotoLayerFilters("l1", emptyList(), listOf(fx.exposure, fx.sepia)))
        assertUndoRedo(filtered, SetPhotoLayerFilters("l1", listOf(fx.sepia), listOf(fx.blur)))
        assertUndoRedo(filtered, SetPhotoLayerFilters("l1", listOf(fx.sepia), emptyList()))
        assertUndoRedo(fx.added, SetPhotoLayerTransform("l1", identity, fx.turned))
        assertUndoRedo(turned, SetPhotoLayerTransform("l1", fx.turned, identity))
        assertUndoRedo(fx.stacked, DuplicatePhotoLayer("l1", "l2", 50, 60))
        assertUndoRedo(fx.painted, DuplicatePhotoLayer("p1", "p2", 0, 0))
        assertUndoRedo(fx.maskedStroked, DuplicatePhotoLayer("l1", "l2", 1, 2))
        // A new edit after an Undo drops the undone entries, image layer included.
        val undone = fx.stacked.duplicatePhotoLayer("l1", "l2", 50, 60).undoPhotoEdit()
        val replaced = undone.setPhotoLayerFilter("l1", PhotoFilterKind.BLUR, 30)
        assertEquals(emptyList(), replaced.redoEdits)
        assertEquals(listOf("l1", "t1", "p1"), replaced.photoLayers().map { it.id })
        assertEquals(fx.stacked.assets, replaced.assets)
    }

    @Test
    fun everyNewCommandHasAnExactInverse() {
        val filtered = fx.added.setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60)
        val turned = fx.added.setPhotoLayerTransform("l1", fx.turned)
        val cases: List<Pair<EditorProject, DocumentCommand>> =
            listOf(
                fx.added to SetPhotoLayerFilters("l1", emptyList(), listOf(fx.exposure, fx.sepia)),
                filtered to SetPhotoLayerFilters("l1", listOf(fx.sepia), listOf(fx.blur)),
                filtered to SetPhotoLayerFilters("l1", listOf(fx.sepia), emptyList()),
                fx.added to SetPhotoLayerTransform("l1", identity, fx.turned),
                turned to SetPhotoLayerTransform("l1", fx.turned, identity),
                fx.stacked to DuplicatePhotoLayer("l1", "l2", 50, 60),
                fx.painted to DuplicatePhotoLayer("p1", "p2", 0, 0),
            )
        for ((before, command) in cases) {
            val inverse = assertIs<PhotoLayerCommand>(command).inverse(before)
            val restored = inverse.applyTo(command.applyTo(before))
            assertEquals(before.livePhotoLayers(), restored.livePhotoLayers(), command.toString())
        }
        assertEquals(
            SetPhotoLayerFilters("l1", listOf(fx.exposure, fx.sepia), emptyList()),
            SetPhotoLayerFilters("l1", emptyList(), listOf(fx.exposure, fx.sepia)).inverse(fx.added),
        )
        assertEquals(
            SetPhotoLayerTransform("l1", fx.turned, identity),
            SetPhotoLayerTransform("l1", identity, fx.turned).inverse(fx.added),
        )
        assertEquals(
            RemovePhotoLayer(fx.imageLayer.copy(id = "l2", x = 50, y = 60)),
            DuplicatePhotoLayer("l1", "l2", 50, 60).inverse(fx.stacked),
        )
        assertFailsWith<IllegalArgumentException> {
            DuplicatePhotoLayer("nope", "l2", 0, 0).inverse(fx.stacked)
        }
    }

    @Test
    fun theCommandsAndTheExtensionsBuildTheSameDocument() {
        assertEquals(
            fx.added.setPhotoLayerFilter("l1", PhotoFilterKind.SEPIA, 60),
            SetPhotoLayerFilters("l1", emptyList(), listOf(fx.sepia)).applyTo(fx.added),
        )
        assertEquals(
            fx.added.setPhotoLayerFilters("l1", emptyList(), listOf(fx.sepia, fx.blur)),
            SetPhotoLayerFilters("l1", emptyList(), listOf(fx.sepia, fx.blur)).applyTo(fx.added),
        )
        assertEquals(
            fx.added.setPhotoLayerTransform("l1", fx.turned),
            SetPhotoLayerTransform("l1", identity, fx.turned).applyTo(fx.added),
        )
        assertEquals(
            fx.stacked.duplicatePhotoLayer("l1", "l2", 50, 60),
            DuplicatePhotoLayer("l1", "l2", 50, 60).applyTo(fx.stacked),
        )
    }

    @Test
    fun theJournalReplaysTheNewCommandsAndTheirUndo() {
        val commands: List<DocumentCommand> =
            listOf(
                AddPhotoLayer(fx.image, fx.imageLayer),
                SetPhotoLayerFilters("l1", emptyList(), listOf(fx.exposure, fx.sepia)),
                SetPhotoLayerTransform("l1", identity, fx.turned),
                DuplicatePhotoLayer("l1", "l2", 50, 60),
                SetPhotoLayerFilters("l2", listOf(fx.exposure, fx.sepia), listOf(fx.sepia)),
                DocumentCommand.UndoPhotoEdit,
                DocumentCommand.UndoPhotoEdit,
                DocumentCommand.RedoPhotoEdit,
            )
        val start = ProjectCheckpoint(0, fx.base)
        var state = start
        var journal = ByteArray(0)
        for (command in commands) {
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, state.revision, command),
                    command.toString(),
                )
            journal += ready.record
            state = ready.next
        }
        val text = journal.decodeToString()
        val payloads =
            listOf(
                """"command":{"type":"photo.layer.filter","layerId":"l1","from":[],"to":[{"kind":"EXPOSURE","amount":50},{"kind":"SEPIA","amount":60}]}""",
                """"command":{"type":"photo.layer.transform","layerId":"l1","from":{},"to":{"flipHorizontal":true,"quarterTurns":1,"scalePercent":150}}""",
                """"command":{"type":"photo.layer.duplicate","sourceId":"l1","newId":"l2","x":50,"y":60}""",
            )
        payloads.forEach { assertTrue(it in text, it) }
        val replay = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, journal))
        assertEquals(state, replay.state)
        assertEquals(commands.size, replay.applied)
        val project = state.project
        assertEquals(listOf("l1", "l2"), project.photoLayers().map { it.id })
        assertEquals(listOf(fx.exposure, fx.sepia), project.photoLayers()[1].filters)
        assertEquals(fx.turned, project.photoLayers()[1].transform)
        assertEquals(1, project.redoEdits.size)
        assertEquals(listOf(fx.sepia), project.redoPhotoEdit().photoLayers()[1].filters)
    }

    @Test
    fun theLiveStackKeepsItsShape() {
        val live = fx.added.livePhotoLayers().single()
        assertEquals(LiveLayer(fx.imageLayer, emptyList(), emptyList()), live)
        val (layer, paintStrokes, maskStrokes) = live
        assertEquals(fx.imageLayer, layer)
        assertEquals(emptyList(), paintStrokes)
        assertEquals(emptyList(), maskStrokes)
        assertEquals(fx.added.photoLayers(), PhotoLayers.stack(fx.added, fx.added.photoEdits))
    }
}
