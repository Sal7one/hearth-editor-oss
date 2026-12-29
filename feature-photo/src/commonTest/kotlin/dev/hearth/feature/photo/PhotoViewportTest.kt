package dev.hearth.feature.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class PhotoViewportTest {
    @Test
    fun gestureAndButtonsShareTheSameBounds() {
        val fromGesture = PhotoViewport().gesture(1.25f, 40f, -40f, 400, 400)
        assertEquals(PhotoViewport(1.25f, .1f, -.1f), fromGesture)
        assertEquals(fromGesture, PhotoViewport().zoomBy(1.25f).panBy(.1f, -.1f))
        assertEquals(.125f, fromGesture.panBy(100f, 0f).panX)
        assertEquals(-.125f, fromGesture.panBy(0f, -100f).panY)
        assertEquals(PhotoViewport(), fromGesture.zoomBy(.8f))
    }

    @Test
    fun fitCannotPanAndInvalidGesturesCannotCorruptTheViewport() {
        assertEquals(PhotoViewport(), PhotoViewport().panBy(.1f, -.1f))
        assertEquals(
            PhotoViewport(),
            PhotoViewport().gesture(Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, 0, 0),
        )
        val atMaximum = PhotoViewport().zoomBy(100f).panBy(100f, -100f)
        assertEquals(PhotoViewport(5f, 2f, -2f), atMaximum)
        assertEquals(atMaximum, atMaximum.panBy(.1f, -.1f))
        assertEquals(PhotoViewport(), atMaximum.fit())
    }

    @Test
    fun panUsesCanvasFractionsSoRotationKeepsTheSameRelativePosition() {
        val viewport = PhotoViewport().zoomBy(2f).gesture(1f, 100f, -25f, 400, 200)
        assertEquals(.25f, viewport.panX)
        assertEquals(-.125f, viewport.panY)
        // The same viewport translates by .25 of whatever width it is drawn at.
        assertEquals(200f, viewport.panX * 800f)
    }

    @Test
    fun narrowImageCannotPanIntoItsLetterboxedSides() {
        val geometry = PhotoViewportGeometry(400, 400, 100, 400)
        val twice = PhotoViewport().zoomBy(2f, geometry).panBy(.4f, .4f, geometry)
        assertEquals(0f, twice.panX)
        assertEquals(.4f, twice.panY)
        val wider = twice.zoomBy(2.5f, geometry).panBy(.4f, 100f, geometry)
        assertEquals(5f, wider.zoom)
        assertEquals(.125f, wider.panX)
        assertEquals(2f, wider.panY)
    }
}
