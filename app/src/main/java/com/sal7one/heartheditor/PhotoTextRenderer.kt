package com.sal7one.heartheditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.hearth.editor.core.PhotoTextStyle
import dev.hearth.nativecore.JniPhotoPipelinePort
import dev.hearth.nativecore.PhotoPixels
import kotlin.math.ceil

/**
 * Draws a text layer with the platform text engine (shaping, fallback fonts, RTL) into straight
 * RGBA8888; the native engine then composites it like any other layer. Lines break only at the
 * text's own newlines, so the drawn size depends on the text style alone.
 */
internal object PhotoTextRenderer {
    private const val MAX_EDGE = 16_384
    private val bitmaps = PhotoBitmaps(JniPhotoPipelinePort())

    private fun layout(style: PhotoTextStyle): StaticLayout {
        val paint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = style.sizePx.toFloat()
                color = style.argb
                typeface = if (style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        val width =
            ceil(StaticLayout.getDesiredWidth(style.text, paint)).toInt().coerceIn(1, MAX_EDGE)
        return StaticLayout.Builder.obtain(style.text, 0, style.text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .build()
    }

    /** The drawn text's pixel size. */
    fun size(style: PhotoTextStyle): Pair<Int, Int> {
        val layout = layout(style)
        return layout.width.coerceIn(1, MAX_EDGE) to layout.height.coerceIn(1, MAX_EDGE)
    }

    fun render(style: PhotoTextStyle): PhotoPixels {
        val layout = layout(style)
        val width = layout.width.coerceIn(1, MAX_EDGE)
        val height = layout.height.coerceIn(1, MAX_EDGE)
        require(width.toLong() * height <= 12_000_000L) { "This text layer is larger than 12 MP" }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            layout.draw(Canvas(bitmap))
            // getPixels returns unpremultiplied ARGB, which is the straight alpha the engine uses.
            return bitmaps.read(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
