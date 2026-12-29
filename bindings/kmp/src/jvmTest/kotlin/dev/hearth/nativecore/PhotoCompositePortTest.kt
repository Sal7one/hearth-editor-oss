package dev.hearth.nativecore

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Real JNI → `hearth_photo_composite` path. Expected pixels come from an independent exact-fraction
 * implementation of the OpenJDK AlphaComposite SRC_OVER equations (see
 * docs/research/photo-layers-source-gate-2026-09-27.md), not from the native formula.
 */
class PhotoCompositePortTest {
    private val port: PhotoCompositePort = JniPhotoPort()

    private fun pixels(width: Int, height: Int, vararg rgba: Int) =
        PhotoPixels(width, height, ByteArray(rgba.size) { rgba[it].toByte() })

    private fun PhotoPixels.values() = rgba.map { it.toInt() and 255 }

    @Test
    fun jniCompositesStraightAlphaInPlaceAndClipsToTheDestination() {
        val destination = pixels(3, 1, 0, 0, 255, 255, 0, 0, 0, 0, 1, 2, 3, 77)
        val layer = pixels(2, 1, 255, 0, 0, 128, 255, 0, 0, 128)

        val full = port.compositeInto(destination, layer, PhotoLayerComposite(0, 0, 100))
        assertTrue(full.isSuccess, full.error)
        assertEquals(Unit, full.value)
        assertEquals(
            listOf(128, 0, 127, 255, 255, 0, 0, 128, 1, 2, 3, 77),
            destination.values(),
        )

        // Only the layer's first pixel overlaps destination pixel 2 at x = 2.
        val clipped = port.compositeInto(destination, layer, PhotoLayerComposite(2, 0, 60))
        assertTrue(clipped.isSuccess, clipped.error)
        assertEquals(listOf(150, 1, 1, 131), destination.values().subList(8, 12))
        assertEquals(listOf(128, 0, 127, 255, 255, 0, 0, 128), destination.values().take(8))

        val opaque = pixels(1, 1, 200, 100, 0, 255)
        assertTrue(
            port
                .compositeInto(opaque, pixels(1, 1, 20, 40, 60, 255), PhotoLayerComposite(0, 0, 40))
                .isSuccess
        )
        assertEquals(listOf(128, 76, 24, 255), opaque.values())
        val translucent = pixels(1, 1, 0, 0, 255, 128)
        assertTrue(
            port
                .compositeInto(
                    translucent,
                    pixels(1, 1, 255, 255, 0, 255),
                    PhotoLayerComposite(0, 0, 70),
                )
                .isSuccess
        )
        assertEquals(listOf(210, 210, 45, 217), translucent.values())
    }

    @Test
    fun zeroOpacityAndLayersOutsideTheCanvasLeaveBytesUnchanged() {
        val destination = pixels(2, 1, 9, 8, 7, 6, 5, 4, 3, 2)
        val before = destination.rgba.copyOf()
        val layer = pixels(1, 1, 255, 255, 255, 255)
        for (request in
            listOf(
                PhotoLayerComposite(0, 0, 0),
                PhotoLayerComposite(2, 0, 100),
                PhotoLayerComposite(-1, 0, 100),
                PhotoLayerComposite(0, 1, 100),
                PhotoLayerComposite(Int.MIN_VALUE, Int.MAX_VALUE, 100),
            )) {
            val result = port.compositeInto(destination, layer, request)
            assertTrue(result.isSuccess, result.error)
            assertContentEquals(before, destination.rgba)
        }
    }

    @Test
    fun invalidPolicyOrAliasingFailsWithoutChangingTheDestination() {
        val destination = pixels(1, 1, 1, 2, 3, 4)
        val before = destination.rgba.copyOf()
        val layer = pixels(1, 1, 255, 255, 255, 255)

        val opacity = port.compositeInto(destination, layer, PhotoLayerComposite(0, 0, 101))
        assertEquals(1, opacity.status)
        assertNull(opacity.value)
        assertTrue(opacity.error!!.contains("Unsupported composite"))
        assertEquals(
            1,
            port.compositeInto(destination, layer, PhotoLayerComposite(0, 0, 50, mode = 2)).status,
        )
        assertEquals(
            1,
            port.compositeInto(destination, layer, PhotoLayerComposite(0, 0, -1)).status,
        )
        assertEquals(
            5,
            port
                .compositeInto(destination, layer, PhotoLayerComposite(0, 0, 50, abiVersion = 2))
                .status,
        )
        val aliased = port.compositeInto(destination, destination, PhotoLayerComposite(0, 0, 50))
        assertEquals(1, aliased.status)
        val short = PhotoPixels(2, 1, ByteArray(4))
        assertEquals(1, port.compositeInto(short, layer, PhotoLayerComposite(0, 0, 50)).status)
        assertContentEquals(before, destination.rgba)
    }
}
