package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*
import kotlin.math.roundToInt

/** Normalized selection is independent of the viewport and applies to original pixel bounds. */
data class CropSelection(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    init {
        require(
            left >= 0f && top >= 0f && right <= 1f && bottom <= 1f && right > left && bottom > top
        )
    }

    fun move(dx: Float, dy: Float): CropSelection {
        val x = dx.coerceIn(-left, 1f - right)
        val y = dy.coerceIn(-top, 1f - bottom)
        return copy(left = left + x, right = right + x, top = top + y, bottom = bottom + y)
    }

    fun resize(
        handle: CropHandle,
        dx: Float,
        dy: Float,
        minWidth: Float,
        minHeight: Float,
    ): CropSelection {
        require(minWidth > 0 && minWidth <= 1 && minHeight > 0 && minHeight <= 1)
        return when (handle) {
            CropHandle.MOVE -> move(dx, dy)
            CropHandle.TOP_LEFT ->
                copy(
                    left = (left + dx).coerceIn(0f, right - minWidth),
                    top = (top + dy).coerceIn(0f, bottom - minHeight),
                )
            CropHandle.TOP -> copy(top = (top + dy).coerceIn(0f, bottom - minHeight))
            CropHandle.TOP_RIGHT ->
                copy(
                    right = (right + dx).coerceIn(left + minWidth, 1f),
                    top = (top + dy).coerceIn(0f, bottom - minHeight),
                )
            CropHandle.RIGHT -> copy(right = (right + dx).coerceIn(left + minWidth, 1f))
            CropHandle.BOTTOM_LEFT ->
                copy(
                    left = (left + dx).coerceIn(0f, right - minWidth),
                    bottom = (bottom + dy).coerceIn(top + minHeight, 1f),
                )
            CropHandle.BOTTOM -> copy(bottom = (bottom + dy).coerceIn(top + minHeight, 1f))
            CropHandle.BOTTOM_RIGHT ->
                copy(
                    right = (right + dx).coerceIn(left + minWidth, 1f),
                    bottom = (bottom + dy).coerceIn(top + minHeight, 1f),
                )
            CropHandle.LEFT -> copy(left = (left + dx).coerceIn(0f, right - minWidth))
        }
    }

    fun toEdit(width: Int, height: Int): PhotoEdit {
        val x = (left * width).roundToInt().coerceIn(0, width - 1)
        val y = (top * height).roundToInt().coerceIn(0, height - 1)
        val rightPixel = (right * width).roundToInt().coerceIn(x + 1, width)
        val bottomPixel = (bottom * height).roundToInt().coerceIn(y + 1, height)
        return PhotoEdit(
            PhotoEditKind.CROP,
            x,
            y,
            rightPixel - x,
            bottomPixel - y,
        )
    }

    companion object {
        fun fromPixels(
            imageWidth: Int,
            imageHeight: Int,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
        ): CropSelection {
            require(imageWidth > 0 && imageHeight > 0)
            require(x >= 0 && y >= 0 && width > 0 && height > 0)
            require(x <= imageWidth && y <= imageHeight)
            require(width <= imageWidth - x && height <= imageHeight - y)
            return CropSelection(
                x.toFloat() / imageWidth,
                y.toFloat() / imageHeight,
                (x + width).toFloat() / imageWidth,
                (y + height).toFloat() / imageHeight,
            )
        }

        val Saver =
            androidx.compose.runtime.saveable.listSaver<CropSelection, Float>(
                save = { listOf(it.left, it.top, it.right, it.bottom) },
                restore = { CropSelection(it[0], it[1], it[2], it[3]) },
            )

        fun aspect(width: Int, height: Int, x: Int, y: Int): CropSelection {
            val w = minOf(width.toFloat(), height.toFloat() * x / y) / width
            val h = minOf(height.toFloat(), width.toFloat() * y / x) / height
            return CropSelection((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
        }
    }
}
