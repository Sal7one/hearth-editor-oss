package com.sal7one.heartheditor

import android.net.Uri
import dev.hearth.core.automation.PhotoFrame
import dev.hearth.editor.core.AddPhotoLayer
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayers
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.photoLayers
import java.util.UUID

/**
 * P03 “Add layer” adapter. A picked local image is copied (bounded, like a photo import) into the
 * project's `assets/` and turned into one [AddPhotoLayer] command, placed centered on the edited
 * base. The copy is **not** in the document: the caller renders and commits the command through the
 * journal, or calls [ProjectStore.discardPhotoLayerImage] when it does not.
 */
internal class PhotoLayerIntake(private val store: ProjectStore, private val photo: PhotoPipeline) {
    fun prepare(base: EditorProject, uri: Uri, progress: (Long) -> Unit = {}): AddPhotoLayer {
        require(base.kind == ProjectKind.PHOTO) { "Layers need a photo project" }
        require(base.photoLayers().size < PhotoLayers.MAX_LAYERS) {
            "Remove the current layer before adding another"
        }
        val canvas = photo.frame(base)
        val asset = store.importPhotoLayerImage(base, uri, progress)
        try {
            val size = photo.orientedSize(base.copy(assets = base.assets + asset), asset)
            val (x, y) = centeredLayerPosition(canvas, size)
            return AddPhotoLayer(
                asset,
                PhotoLayer(UUID.randomUUID().toString(), asset.id, x, y, 100, true),
            )
        } catch (error: Throwable) {
            store.discardPhotoLayerImage(base.id, asset)
            throw error
        }
    }
}

/**
 * Integer top-left that centers [layer] on [canvas], rounding toward negative infinity like the
 * Compositor import path traced in the layers source gate. May be negative for a larger layer.
 */
internal fun centeredLayerPosition(canvas: PhotoFrame, layer: PhotoFrame): Pair<Int, Int> =
    Math.floorDiv(canvas.width - layer.width, 2) to Math.floorDiv(canvas.height - layer.height, 2)

/** A document-safe layer name from a provider display name: no control characters, bounded. */
internal fun layerImageName(provided: String?): String =
    provided
        ?.map { if (it < ' ' || it == '\u007f') '_' else it }
        ?.joinToString("")
        ?.trim()
        ?.take(200)
        ?.takeIf { it.isNotBlank() } ?: "Layer"
