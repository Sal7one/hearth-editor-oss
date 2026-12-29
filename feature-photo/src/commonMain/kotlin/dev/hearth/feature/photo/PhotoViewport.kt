package dev.hearth.feature.photo

import androidx.compose.runtime.saveable.listSaver
import kotlin.math.min

/** The visible bounds of ContentScale.Fit, expressed relative to the whole canvas. */
internal data class PhotoViewportGeometry(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
) {
    private fun fitScale(): Float =
        if (canvasWidth > 0 && canvasHeight > 0 && imageWidth > 0 && imageHeight > 0)
            min(canvasWidth.toFloat() / imageWidth, canvasHeight.toFloat() / imageHeight)
        else 0f

    fun maxPanX(zoom: Float): Float =
        if (fitScale() == 0f) 0f
        else ((imageWidth * fitScale() * zoom / canvasWidth - 1f) / 2f).coerceAtLeast(0f)

    fun maxPanY(zoom: Float): Float =
        if (fitScale() == 0f) 0f
        else ((imageHeight * fitScale() * zoom / canvasHeight - 1f) / 2f).coerceAtLeast(0f)
}

/** Canvas-relative viewport state shared by touch gestures and labelled controls. */
internal data class PhotoViewport(
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    fun zoomBy(factor: Float, geometry: PhotoViewportGeometry? = null): PhotoViewport {
        if (!factor.isFinite() || factor <= 0f) return this
        return bounded((zoom * factor).coerceIn(1f, 5f), panX, panY).constrain(geometry)
    }

    fun panBy(dx: Float, dy: Float, geometry: PhotoViewportGeometry? = null): PhotoViewport =
        bounded(zoom, panX + dx, panY + dy).constrain(geometry)

    fun gesture(
        scale: Float,
        dxPixels: Float,
        dyPixels: Float,
        width: Int,
        height: Int,
        geometry: PhotoViewportGeometry? = null,
    ): PhotoViewport {
        val nextZoom = if (scale.isFinite() && scale > 0f) (zoom * scale).coerceIn(1f, 5f) else zoom
        val dx = if (width > 0 && dxPixels.isFinite()) dxPixels / width else 0f
        val dy = if (height > 0 && dyPixels.isFinite()) dyPixels / height else 0f
        return bounded(nextZoom, panX + dx, panY + dy).constrain(geometry)
    }

    fun fit(): PhotoViewport = PhotoViewport()

    fun constrain(geometry: PhotoViewportGeometry?): PhotoViewport {
        if (geometry == null || geometry.canvasWidth <= 0 || geometry.canvasHeight <= 0) return this
        val maxX = geometry.maxPanX(zoom)
        val maxY = geometry.maxPanY(zoom)
        return copy(
            panX = if (maxX == 0f) 0f else panX.coerceIn(-maxX, maxX),
            panY = if (maxY == 0f) 0f else panY.coerceIn(-maxY, maxY),
        )
    }

    private fun bounded(nextZoom: Float, nextX: Float, nextY: Float): PhotoViewport {
        val boundedZoom = if (nextZoom.isFinite()) nextZoom.coerceIn(1f, 5f) else 1f
        if (boundedZoom <= 1f) return PhotoViewport()
        val limit = (boundedZoom - 1f) / 2f
        return PhotoViewport(
            boundedZoom,
            if (nextX.isFinite()) nextX.coerceIn(-limit, limit) else 0f,
            if (nextY.isFinite()) nextY.coerceIn(-limit, limit) else 0f,
        )
    }

    companion object {
        val Saver =
            listSaver<PhotoViewport, Float>(
                save = { listOf(it.zoom, it.panX, it.panY) },
                restore = { PhotoViewport().bounded(it[0], it[1], it[2]) },
            )
    }
}
