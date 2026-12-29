package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhotoLayerV2Test {
    private val base = fixturePhoto.copy(redoEdits = emptyList())
    private val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
    private val imageLayer = PhotoLayer("l1", image.id, 10, 20, 100, true)
    private val title = PhotoTextStyle("AlUla", 48, 0xFFFFFFFF.toInt(), bold = true)
    private val textLayer =
        PhotoLayer("t1", null, 30, 40, 100, true, kind = PhotoLayerKind.TEXT, text = title)
    private val paintLayer =
        PhotoLayer(
            "p1",
            null,
            0,
            0,
            65,
            true,
            kind = PhotoLayerKind.PAINT,
            width = 480,
            height = 600,
        )
    private val brush =
        LayerStroke(
            PhotoStrokeTarget.PAINT,
            PhotoStrokeMode.PAINT,
            listOf(160, 160, 800, 160),
            radiusPx16 = 64,
            hardnessPercent = 50,
            opacityPercent = 100,
            rgba = 0xFF8000FF.toInt(),
        )
    private val maskErase =
        LayerStroke(PhotoStrokeTarget.MASK, PhotoStrokeMode.ERASE, listOf(0, 0), 160, 100, 100)

    private val commands: List<DocumentCommand> =
        listOf(
            AddPhotoLayer(image, imageLayer),
            AddGeneratedPhotoLayer(textLayer),
            AddGeneratedPhotoLayer(paintLayer),
            MovePhotoLayer("l1", 10, 20, -5, 7),
            SetPhotoLayerBlend("l1", PhotoBlendMode.NORMAL, PhotoBlendMode.SCREEN),
            SetPhotoLayerOpacity("l1", 100, 80),
            ReorderPhotoLayer("p1", 2, 0),
            SetPhotoLayerMask("l1", true),
            AddLayerStroke("l1", maskErase),
            AddLayerStroke("p1", brush),
            SetPhotoLayerText("t1", title, title.copy(text = "AlUla 2026")),
        )

    private fun applyAll(): EditorProject =
        commands.fold(base) { doc, command -> command.applyTo(doc) }

    @Test
    fun everyLayerFeatureFoldsIntoOneLiveStack() {
        val doc = applyAll()
        val live = doc.livePhotoLayers()
        assertEquals(listOf("p1", "l1", "t1"), live.map { it.layer.id })
        val moved = live[1].layer
        assertEquals(-5 to 7, moved.x to moved.y)
        assertEquals(PhotoBlendMode.SCREEN, moved.blend)
        assertEquals(80, moved.opacityPercent)
        assertTrue(moved.masked)
        assertEquals(listOf(maskErase), live[1].maskStrokes)
        assertEquals(listOf(brush), live[0].paintStrokes)
        assertEquals("AlUla 2026", live[2].layer.text?.text)
        assertEquals(doc, ProjectCodec.decode(ProjectCodec.encode(doc)))
        val required = ProjectBundleCodec.requiredCapabilities(doc)
        assertTrue(ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS_V2 in required)
        assertTrue(
            ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS_V2 in
                ProjectBundleFormat.READABLE_CAPABILITIES
        )
    }

    @Test
    fun theJournalReplaysAndUndoRemovesOneEntryAtATime() {
        val start = ProjectCheckpoint(0, base)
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
        val replayed = assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(start, bytes))
        assertEquals(state.project, replayed.state.project)
        // Undo the text edit and the paint stroke; Redo restores the stroke exactly.
        val undone = state.project.undoPhotoEdit().undoPhotoEdit()
        assertEquals(
            emptyList(),
            undone.livePhotoLayers().first { it.layer.id == "p1" }.paintStrokes,
        )
        assertEquals(
            "AlUla",
            undone.livePhotoLayers().first { it.layer.id == "t1" }.layer.text?.text,
        )
        val redone = undone.redoPhotoEdit()
        assertEquals(
            listOf(brush),
            redone.livePhotoLayers().first { it.layer.id == "p1" }.paintStrokes,
        )
    }

    @Test
    fun removingAMaskDiscardsItsStrokesAndTheOriginalSliceKeepsItsBytes() {
        val doc = applyAll()
        val unmasked = SetPhotoLayerMask("l1", false).applyTo(doc)
        val live = unmasked.livePhotoLayers().first { it.layer.id == "l1" }
        assertFalse(live.layer.masked)
        assertEquals(emptyList(), live.maskStrokes)
        val remasked = SetPhotoLayerMask("l1", true).applyTo(unmasked)
        assertEquals(
            emptyList(),
            remasked.livePhotoLayers().first { it.layer.id == "l1" }.maskStrokes,
        )
        // A first-slice document (one normal image layer) needs only photo.layers.v1 and encodes
        // none of the new fields.
        val firstSlice = AddPhotoLayer(image, imageLayer).applyTo(base)
        assertFalse(PhotoLayers.usesLayersV2(firstSlice))
        val mirror = ProjectCodec.encode(firstSlice)
        listOf("\"blend\"", "\"masked\"", "\"kind\": \"IMAGE\"", "\"stroke\"", "\"text\"").forEach {
            assertFalse(it in mirror, it)
        }
    }

    @Test
    fun invalidLayerChangesAreRefused() {
        val doc = applyAll()
        listOf(
                // A stroke on a layer that cannot take it, or on a missing mask.
                AddLayerStroke("t1", brush),
                AddLayerStroke("p1", maskErase),
                // Stale expectations.
                MovePhotoLayer("l1", 10, 20, 0, 0),
                MovePhotoLayer("l1", -5, 7, -5, 7),
                MovePhotoLayer("p1", 0, 0, 5, 5),
                SetPhotoLayerBlend("l1", PhotoBlendMode.NORMAL, PhotoBlendMode.MULTIPLY),
                SetPhotoLayerBlend("l1", PhotoBlendMode.SCREEN, PhotoBlendMode.SCREEN),
                ReorderPhotoLayer("l1", 0, 2),
                ReorderPhotoLayer("l1", 1, 3),
                SetPhotoLayerMask("l1", true),
                SetPhotoLayerMask("t1", false),
                SetPhotoLayerText("l1", title, title.copy(text = "x")),
                SetPhotoLayerText("t1", title, title.copy(text = "x")),
                AddGeneratedPhotoLayer(textLayer),
            )
            .forEach { command ->
                assertFailsWith<IllegalArgumentException>(command.toString()) {
                    command.applyTo(doc)
                }
            }
        assertFailsWith<IllegalArgumentException> {
            PhotoLayer("t", "img", 0, 0, 100, true, kind = PhotoLayerKind.TEXT, text = title)
        }
        assertFailsWith<IllegalArgumentException> {
            PhotoLayer("p", null, 0, 0, 100, true, kind = PhotoLayerKind.PAINT)
        }
        assertFailsWith<IllegalArgumentException> { PhotoTextStyle(" ", 12, 0) }
        assertFailsWith<IllegalArgumentException> { PhotoTextStyle("a\u0007", 12, 0) }
        assertFailsWith<IllegalArgumentException> {
            LayerStroke(
                PhotoStrokeTarget.MASK,
                PhotoStrokeMode.PAINT,
                listOf(0, 0),
                64,
                50,
                100,
                rgba = 5,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            LayerStroke(
                PhotoStrokeTarget.PAINT,
                PhotoStrokeMode.PAINT,
                List(1026) { 0 },
                64,
                50,
                100,
            )
        }
    }

    @Test
    fun atMostEightLayersLive() {
        val full =
            (1..PhotoLayers.MAX_LAYERS).fold(base) { doc, i ->
                AddGeneratedPhotoLayer(textLayer.copy(id = "t$i")).applyTo(doc)
            }
        assertEquals(PhotoLayers.MAX_LAYERS, full.photoLayers().size)
        assertFailsWith<IllegalArgumentException> {
            AddGeneratedPhotoLayer(textLayer.copy(id = "t9")).applyTo(full)
        }
        val removed = RemovePhotoLayer(full.photoLayers().first()).applyTo(full)
        assertEquals(
            PhotoLayers.MAX_LAYERS,
            AddGeneratedPhotoLayer(textLayer.copy(id = "t9")).applyTo(removed).photoLayers().size,
        )
    }
}
