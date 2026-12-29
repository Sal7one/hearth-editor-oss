package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import dev.hearth.core.automation.PhotoFrame
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.LiveLayer
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.basePhotoEdits
import dev.hearth.editor.core.livePhotoLayers
import dev.hearth.editor.core.photoLayers
import dev.hearth.feature.photo.LayerBox
import dev.hearth.nativecore.JniPhotoPipelinePort
import dev.hearth.nativecore.NativeResult
import dev.hearth.nativecore.PhotoLayerRender
import dev.hearth.nativecore.PhotoPipelineAbi
import dev.hearth.nativecore.PhotoPipelinePort
import dev.hearth.nativecore.PhotoPixels
import dev.hearth.nativecore.PhotoProgress
import java.util.concurrent.CancellationException

/**
 * Renders a photo project. This class decodes files, reads EXIF, draws text and hands pixels to the
 * platform; every operation on a pixel is native: one `hearth_photo_run` for the whole base program
 * (EXIF upright, crop, rotate, flip, resize, straighten, every filter), then one
 * `hearth_photo_render_layer` per visible layer (brush strokes, transform, filters, mask strokes,
 * blend), then the ARGB conversion. Preview, export, the bundle's merged preview and the video
 * snapshot all come from this one path.
 */
internal class PhotoPipeline(
    private val store: ProjectStore,
    private val native: PhotoPipelinePort = JniPhotoPipelinePort(),
) {
    private val bitmaps = PhotoBitmaps(native)

    /** The finished photo as a bitmap; see [renderPixels]. */
    fun render(project: EditorProject, isCancelled: () -> Boolean = { false }): Bitmap =
        withinMemory {
            bitmaps.write(renderPixels(project, isCancelled))
        }

    /**
     * The finished photo as straight RGBA8888 at full resolution: the base program, then each
     * visible layer bottom to top. Oversized input is refused explicitly; cancellation throws.
     */
    fun renderPixels(project: EditorProject, isCancelled: () -> Boolean = { false }): PhotoPixels =
        withinMemory {
            renderAll(project, isCancelled)
        }

    private fun renderAll(project: EditorProject, isCancelled: () -> Boolean): PhotoPixels {
        fun checkCancelled() {
            if (isCancelled()) throw CancellationException("Photo render cancelled")
        }
        val progress = PhotoProgress { !isCancelled() }
        checkCancelled()
        // The decoded source leaves scope here, so a 12 MP photo is not held through the layers.
        val current = run {
            val base = decode(project, project.assets.first())
            val program = PhotoProgram.base(base.orientation, project.basePhotoEdits())
            if (program.isEmpty()) {
                base.pixels
            } else {
                native.run(base.pixels, program, progress).valueOrThrow("Native photo error")
            }
        }
        checkCancelled()
        for (live in project.livePhotoLayers()) {
            val layer = live.layer
            // Hidden and 0% layers are exact identities in the native contract; skip their work.
            if (!layer.visible || layer.opacityPercent == 0) continue
            checkCancelled()
            native
                .renderLayer(current, layerRender(project, live), progress)
                .valueOrThrow("Native photo layer error")
            checkCancelled()
        }
        return current
    }

    private fun layerRender(project: EditorProject, live: LiveLayer): PhotoLayerRender {
        val layer = live.layer
        val content =
            when (layer.kind) {
                PhotoLayerKind.IMAGE ->
                    decode(project, project.assets.single { it.id == layer.assetId })
                PhotoLayerKind.TEXT ->
                    Decoded(PhotoTextRenderer.render(checkNotNull(layer.text)), UPRIGHT)
                PhotoLayerKind.PAINT -> null
            }
        val paint = layer.kind == PhotoLayerKind.PAINT
        return PhotoLayerRender(
            content = content?.pixels,
            canvasWidth = if (paint) layer.width else 0,
            canvasHeight = if (paint) layer.height else 0,
            paintStrokes = if (paint) live.paintStrokes.map(PhotoProgram::stroke) else emptyList(),
            steps = PhotoProgram.layer(layer, content?.orientation ?: UPRIGHT),
            maskStrokes =
                if (layer.masked) live.maskStrokes.map(PhotoProgram::stroke) else emptyList(),
            blendMode = layer.blend.native,
            opacityPercent = layer.opacityPercent,
            x = layer.x,
            y = layer.y,
        )
    }

    /**
     * Each live layer's placed box in base pixels, after its transform, for the Layers canvas
     * tools.
     */
    fun layerBoxes(project: EditorProject): Map<String, LayerBox> =
        project.photoLayers().associate { layer ->
            layer.id to
                when (layer.kind) {
                    PhotoLayerKind.IMAGE -> {
                        val size =
                            orientedSize(project, project.assets.single { it.id == layer.assetId })
                        placed(layer, size.width, size.height)
                    }
                    PhotoLayerKind.TEXT -> {
                        val (width, height) = PhotoTextRenderer.size(checkNotNull(layer.text))
                        placed(layer, width, height)
                    }
                    PhotoLayerKind.PAINT -> LayerBox(layer.x, layer.y, layer.width, layer.height)
                }
        }

    private fun placed(layer: PhotoLayer, width: Int, height: Int): LayerBox {
        val (finalWidth, finalHeight) = layer.transform.footprint(width, height)
        return LayerBox(layer.x, layer.y, finalWidth, finalHeight, width, height)
    }

    /** Oriented pixel size of a stored photo, from decoded bounds and EXIF only. */
    fun orientedSize(project: EditorProject, asset: ProjectAsset): PhotoFrame {
        val path = store.assetFile(project, asset).absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Cannot decode photo: $path" }
        return if (PhotoProgram.swapsAxes(exifOrientation(path))) {
            PhotoFrame(bounds.outHeight, bounds.outWidth)
        } else {
            PhotoFrame(bounds.outWidth, bounds.outHeight)
        }
    }

    /** Pixel size [render] produces, from decoded bounds, EXIF orientation and the saved edits. */
    fun frame(project: EditorProject): PhotoFrame =
        orientedSize(project, project.assets.first()).after(project.photoEdits)

    /** A decoded photo still in its stored orientation; the native ORIENT step makes it upright. */
    private class Decoded(val pixels: PhotoPixels, val orientation: Int)

    private fun decode(project: EditorProject, asset: ProjectAsset): Decoded {
        val path = store.assetFile(project, asset).absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Cannot decode photo: $path" }
        require(
            bounds.outWidth <= PhotoPipelineAbi.MAX_SIDE &&
                bounds.outHeight <= PhotoPipelineAbi.MAX_SIDE &&
                bounds.outWidth.toLong() * bounds.outHeight <= PhotoPipelineAbi.MAX_PIXELS
        ) {
            "Photo exceeds the current 12 MP or 16,384 px per side limit; no edit was applied"
        }
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: error("Cannot decode photo: $path")
        val pixels =
            try {
                bitmaps.read(bitmap)
            } finally {
                bitmap.recycle()
            }
        return Decoded(pixels, exifOrientation(path))
    }

    /**
     * ExifInterface's orientation constants are the EXIF codes 1..8 the native ORIENT step takes.
     */
    private fun exifOrientation(path: String): Int =
        ExifInterface(path)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

    // A 12 MP photo needs several 48 MB buffers; running out of memory is a refusal, not a crash.
    private inline fun <T> withinMemory(block: () -> T): T =
        try {
            block()
        } catch (_: OutOfMemoryError) {
            throw IllegalStateException("Not enough memory to process this photo")
        }

    private fun <T> NativeResult<T>.valueOrThrow(what: String): T {
        if (status == PhotoPipelineAbi.STATUS_CANCELLED) {
            throw CancellationException("Photo render cancelled")
        }
        return value ?: throw IllegalStateException("$what $status: ${error.orEmpty()}")
    }

    private companion object {
        const val UPRIGHT = 1
    }
}
