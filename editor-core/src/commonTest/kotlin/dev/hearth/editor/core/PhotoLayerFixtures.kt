package dev.hearth.editor.core

/** Shared documents and records for the layers-v3 tests. */
internal object LayerFixtures {
    val base = fixturePhoto.copy(redoEdits = emptyList())
    val image = ProjectAsset("layer-a", AssetKind.PHOTO, "assets/layer-a", "sticker.png")
    val imageLayer = PhotoLayer("l1", image.id, 10, 20, 100, true)
    val title = PhotoTextStyle("AlUla", 48, 0xFFFFFFFF.toInt(), bold = true)
    val textLayer =
        PhotoLayer("t1", null, 30, 40, 100, true, kind = PhotoLayerKind.TEXT, text = title)
    val paintLayer =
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
    val brush =
        LayerStroke(
            PhotoStrokeTarget.PAINT,
            PhotoStrokeMode.PAINT,
            listOf(160, 160, 800, 160),
            radiusPx16 = 64,
            hardnessPercent = 50,
            opacityPercent = 100,
            rgba = 0xFF8000FF.toInt(),
        )
    val maskErase =
        LayerStroke(PhotoStrokeTarget.MASK, PhotoStrokeMode.ERASE, listOf(0, 0), 160, 100, 100)
    val sepia = PhotoLayerFilter(PhotoFilterKind.SEPIA, 60)
    val blur = PhotoLayerFilter(PhotoFilterKind.BLUR, 30)
    val exposure = PhotoLayerFilter(PhotoFilterKind.EXPOSURE, 50)
    val turned = PhotoLayerTransform(flipHorizontal = true, quarterTurns = 1, scalePercent = 150)

    /** One image layer, "l1". */
    val added: EditorProject = AddPhotoLayer(image, imageLayer).applyTo(base)

    /** Bottom to top: image "l1", text "t1", paint "p1". */
    val stacked: EditorProject =
        AddGeneratedPhotoLayer(paintLayer).applyTo(AddGeneratedPhotoLayer(textLayer).applyTo(added))

    /**
     * Bottom to top: paint "p1" (a brush stroke, a mask with one erase stroke), image "l1", text
     * "t1".
     */
    val painted: EditorProject =
        listOf(
                ReorderPhotoLayer("p1", 2, 0),
                AddLayerStroke("p1", brush),
                SetPhotoLayerMask("p1", true),
                AddLayerStroke("p1", maskErase),
            )
            .fold(stacked) { doc, command -> command.applyTo(doc) }

    /** The image layer with its mask on and one mask stroke. */
    val maskedStroked: EditorProject =
        AddLayerStroke("l1", maskErase).applyTo(SetPhotoLayerMask("l1", true).applyTo(added))
}

internal fun EditorProject.layerNamed(id: String): LiveLayer =
    livePhotoLayers().first { it.layer.id == id }

/** This project with [change] appended to its applied history, without any rule check. */
internal fun EditorProject.withForgedLayerEdit(change: PhotoLayerEdit): EditorProject =
    copy(photoEdits = photoEdits + PhotoEdit(PhotoEditKind.LAYER, layer = change))
