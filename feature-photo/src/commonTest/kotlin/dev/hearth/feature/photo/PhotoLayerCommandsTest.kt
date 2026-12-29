package dev.hearth.feature.photo

import dev.hearth.core.model.AppLanguage
import dev.hearth.editor.core.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoLayerCommandsTest {
    private val base =
        EditorProject(
            id = "p1",
            title = "Photo",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "a.png")),
        )
    private val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
    private val layer = PhotoLayer("l1", image.id, 0, 0, 70, true)
    private val layered = AddPhotoLayer(image, layer).applyTo(base)

    private fun state(project: EditorProject, intake: Boolean = true, busy: Boolean = false) =
        PhotoState(project, 10, 10, busy = busy, layerIntakeAvailable = intake)

    @Test
    fun addIsEnabledOnlyWithAnIntakeAFreeSlotAndNoWork() {
        assertTrue(state(base).canAddLayer())
        assertFalse(state(base, intake = false).canAddLayer())
        assertFalse(state(base, busy = true).canAddLayer())
        assertTrue(state(layered).canAddLayer())
        val full =
            (1..PhotoLayers.MAX_LAYERS).fold(base) { doc, i ->
                AddGeneratedPhotoLayer(
                        PhotoLayer(
                            "p$i",
                            null,
                            0,
                            0,
                            100,
                            true,
                            kind = PhotoLayerKind.PAINT,
                            width = 10,
                            height = 10,
                        )
                    )
                    .applyTo(doc)
            }
        assertFalse(state(full).canAddLayer())
        assertFalse(state(full).canAddGeneratedLayer())
        assertTrue(state(layered).canAddGeneratedLayer())
        assertEquals(listOf(layer), state(layered).layersTopFirst())
        assertEquals(emptyList(), state(base).layersTopFirst())
    }

    @Test
    fun controlsBuildExactCommandsFromTheSavedRecord() {
        assertNull(opacityCommand(layer, 70))
        assertEquals(SetPhotoLayerOpacity("l1", 70, 40), opacityCommand(layer, 40))
        assertEquals(SetPhotoLayerOpacity("l1", 70, 100), opacityCommand(layer, 140))
        assertEquals(SetPhotoLayerOpacity("l1", 70, 0), opacityCommand(layer, -3))
        assertEquals(SetPhotoLayerVisibility("l1", true, false), visibilityCommand(layer))
        assertEquals(
            SetPhotoLayerVisibility("l1", false, true),
            visibilityCommand(layer.copy(visible = false)),
        )
        assertEquals(RemovePhotoLayer(layer), removeCommand(layer))
        // Each command applies to the document the controls were built from.
        listOf(opacityCommand(layer, 40)!!, visibilityCommand(layer), removeCommand(layer))
            .forEach {
                assertTrue(it.applyTo(layered) != layered, it.toString())
            }
    }

    @Test
    fun theNoticeStatesTheLimitInEveryLanguage() {
        val full =
            (1..PhotoLayers.MAX_LAYERS).fold(base) { doc, i ->
                AddGeneratedPhotoLayer(
                        PhotoLayer(
                            "p$i",
                            null,
                            0,
                            0,
                            100,
                            true,
                            kind = PhotoLayerKind.PAINT,
                            width = 10,
                            height = 10,
                        )
                    )
                    .applyTo(doc)
            }
        for (language in AppLanguage.entries) {
            val open = photoLayerNotice(state(layered).copy(language = language))
            val limit = photoLayerNotice(state(full).copy(language = language))
            assertTrue(open.isNotBlank() && limit.isNotBlank() && open != limit, language.name)
        }
        assertTrue(photoLayerNotice(state(full)).contains("${PhotoLayers.MAX_LAYERS}"))
    }

    @Test
    fun newToolsBuildExactCommands() {
        assertNull(blendCommand(layer, PhotoBlendMode.NORMAL))
        assertEquals(
            SetPhotoLayerBlend("l1", PhotoBlendMode.NORMAL, PhotoBlendMode.SCREEN),
            blendCommand(layer, PhotoBlendMode.SCREEN),
        )
        assertNull(moveCommand(layer, 0, 0))
        assertEquals(MovePhotoLayer("l1", 0, 0, 5, -3), moveCommand(layer, 5, -3))
        val paint =
            PhotoLayer(
                "p1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
            )
        assertNull(moveCommand(paint, 4, 4))
        assertEquals(SetPhotoLayerMask("l1", true), maskCommand(layer))
        // The list is top-first; the document index is bottom-first.
        val two = AddGeneratedPhotoLayer(paint).applyTo(layered)
        assertEquals(listOf("p1", "l1"), state(two).layersTopFirst().map { it.id })
        assertEquals(ReorderPhotoLayer("p1", 1, 0), state(two).reorderCommand(paint, 1))
        assertNull(state(two).reorderCommand(paint, 0))
        val cmd = state(two).newPaintLayerCommand()
        assertEquals(PhotoLayerKind.PAINT, cmd.layer.kind)
        assertEquals(10 to 10, cmd.layer.width to cmd.layer.height)
    }

    @Test
    fun strokesTargetThePaintOrTheMaskInTheirOwnSpace() {
        val paint =
            PhotoLayer(
                "p1",
                null,
                0,
                0,
                100,
                true,
                kind = PhotoLayerKind.PAINT,
                width = 10,
                height = 10,
            )
        assertEquals(PhotoStrokeTarget.PAINT, strokeTarget(paint, maskEditing = false))
        assertNull(strokeTarget(layer, maskEditing = true))
        val masked = layer.copy(x = 3, y = 4, masked = true)
        assertEquals(PhotoStrokeTarget.MASK, strokeTarget(masked, maskEditing = false))
        assertEquals(
            PhotoStrokeTarget.MASK,
            strokeTarget(paint.copy(masked = true), maskEditing = true),
        )
        val brush = BrushSettings(radiusPx = 8, argb = 0xFF102030.toInt())
        // Points closer than a quarter radius (2 px) are thinned; the last point is kept.
        val stroke =
            strokeCommand(
                    paint,
                    PhotoStrokeTarget.PAINT,
                    PhotoStrokeMode.PAINT,
                    brush,
                    listOf(1f to 1f, 1.5f to 1f, 4f to 1f, 4.5f to 1f),
                )!!
                .stroke
        assertEquals(listOf(16, 16, 64, 16, 72, 16), stroke.points)
        assertEquals(128, stroke.radiusPx16)
        assertEquals(0x102030FF, stroke.rgba)
        // A mask stroke is in its layer's space: base (5, 6) on a layer at (3, 4) is (2, 2).
        val mask =
            strokeCommand(
                    masked,
                    PhotoStrokeTarget.MASK,
                    PhotoStrokeMode.ERASE,
                    brush,
                    listOf(5f to 6f),
                )!!
                .stroke
        assertEquals(listOf(32, 32), mask.points)
        assertEquals(0, mask.rgba)
        assertNull(
            strokeCommand(paint, PhotoStrokeTarget.PAINT, PhotoStrokeMode.PAINT, brush, emptyList())
        )
    }

    @Test
    fun toneAndStraightenValuesReadAsDesigned() {
        assertEquals("+0.35 EV", filterValueText(PhotoFilterKind.EXPOSURE, 35))
        assertEquals("−1.05 EV", filterValueText(PhotoFilterKind.EXPOSURE, -105))
        assertEquals("+20", filterValueText(PhotoFilterKind.CONTRAST, 20))
        assertEquals("−2.5°", straightenText(-250))
        assertEquals("+10.0°", straightenText(1000))
        assertEquals("0.0°", straightenText(0))
    }
}
