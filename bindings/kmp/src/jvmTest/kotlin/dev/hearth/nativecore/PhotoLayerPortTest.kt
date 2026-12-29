package dev.hearth.nativecore

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Real JNI → `hearth_photo_blend` / `hearth_photo_stroke_*` path. Expected pixels were derived
 * independently from the formulas in `photo/include/hearth/photo_layers.h` with exact rationals
 * (see tests/photo_layers_contract_test.cpp for the arithmetic).
 */
class PhotoLayerPortTest {
    private val port: PhotoLayerPort = JniPhotoLayerPort()

    private fun pixels(width: Int, height: Int, vararg rgba: Int) =
        PhotoPixels(width, height, ByteArray(rgba.size) { rgba[it].toByte() })

    private fun PhotoPixels.values() = rgba.map { it.toInt() and 255 }

    private fun PhotoMask.at(x: Int, y: Int) = values[y * width + x].toInt() and 255

    private fun centre(pixel: Int) = 16 * pixel + 8

    @Test
    fun blendModesAndMaskMatchHandComputedPixels() {
        // Multiply over an opaque backdrop: round(200*120/255, 100*60/255, 30*220/255).
        val multiply = pixels(1, 1, 120, 60, 220, 255)
        val layer = pixels(1, 1, 200, 100, 30, 255)
        val result = port.blendInto(multiply, layer, PhotoBlend(PhotoBlend.MULTIPLY, 100, 0, 0))
        assertTrue(result.isSuccess, result.error)
        assertEquals(Unit, result.value)
        assertEquals(listOf(94, 24, 26, 255), multiply.values())

        val soft = pixels(1, 1, 120, 60, 220, 255)
        assertTrue(
            port.blendInto(soft, layer, PhotoBlend(PhotoBlend.SOFT_LIGHT, 100, 0, 0)).isSuccess
        )
        assertEquals(listOf(151, 50, 197, 255), soft.values())

        // Mask 128: S = 12800, half of full coverage; red over blue gives (128, 0, 127).
        val masked = pixels(2, 1, 0, 0, 255, 255, 0, 0, 255, 255)
        val red = pixels(2, 1, 255, 0, 0, 255, 255, 0, 0, 255)
        val mask = PhotoMask(2, 1, byteArrayOf(128.toByte(), 0))
        assertTrue(
            port.blendInto(masked, red, PhotoBlend(PhotoBlend.NORMAL, 100, 0, 0), mask).isSuccess
        )
        assertEquals(listOf(128, 0, 127, 255, 0, 0, 255, 255), masked.values())
    }

    @Test
    fun normalBlendIsByteIdenticalToTheCompositePort() {
        var seed = 20260929
        fun next(): Int {
            seed = seed * 1664525 + 1013904223
            return (seed ushr 8) and 255
        }
        val destination = PhotoPixels(7, 5, ByteArray(7 * 5 * 4) { next().toByte() })
        val layer = PhotoPixels(4, 3, ByteArray(4 * 3 * 4) { next().toByte() })
        for (index in layer.rgba.indices step 8) layer.rgba[index + 3] = 0
        val composited = destination.copy(rgba = destination.rgba.copyOf())
        for ((x, y, opacity) in listOf(Triple(-1, 2, 63), Triple(4, -1, 100), Triple(2, 1, 1))) {
            val expected =
                JniPhotoPort().compositeInto(composited, layer, PhotoLayerComposite(x, y, opacity))
            assertTrue(expected.isSuccess, expected.error)
            val blended =
                port.blendInto(destination, layer, PhotoBlend(PhotoBlend.NORMAL, opacity, x, y))
            assertTrue(blended.isSuccess, blended.error)
            assertContentEquals(composited.rgba, destination.rgba)
        }
    }

    @Test
    fun strokesPaintMasksAndEraseRgbaInPlace() {
        // Disc radius 4 px, hardness 0 at pixel (10,10)'s centre: f = (4 - d)/4.
        val mask = PhotoMask(21, 21, ByteArray(21 * 21))
        val paint = PhotoStroke(PhotoStroke.PAINT, intArrayOf(centre(10), centre(10)), 64, 0, 100)
        val painted = port.strokeInto(mask, paint)
        assertTrue(painted.isSuccess, painted.error)
        assertEquals(255, mask.at(10, 10))
        assertEquals(128, mask.at(12, 10)) // d = 2: 127.5 rounds half up
        assertEquals(64, mask.at(10, 13)) // d = 3: 63.75
        assertEquals(75, mask.at(12, 12)) // d = 2.83: 74.69
        assertEquals(0, mask.at(14, 10)) // d = r
        // Erase from 200 at coverage 128 (hardness 100, opacity 50): (200*127 + 127)/255 = 100.
        val hide = PhotoStroke(PhotoStroke.ERASE, intArrayOf(centre(10), centre(10)), 8, 100, 50)
        assertTrue(port.strokeInto(mask, hide).isSuccess)
        // Mask erase at coverage 128 from 255: (255*127 + 127) / 255 = 127.
        assertEquals(127, mask.at(10, 10))

        val layer = pixels(3, 1, 10, 20, 30, 200, 10, 20, 30, 200, 10, 20, 30, 200)
        val erase = PhotoStroke(PhotoStroke.ERASE, intArrayOf(centre(1), centre(0)), 8, 100, 50)
        assertTrue(port.strokeInto(layer, erase).isSuccess)
        assertEquals(listOf(10, 20, 30, 200, 10, 20, 30, 100, 10, 20, 30, 200), layer.values())
        // RGBA paint: brush 0xFF0000FF at coverage 128 over blue gives the mask-128 result.
        val blue = pixels(1, 1, 0, 0, 255, 255)
        val brush =
            PhotoStroke(
                PhotoStroke.PAINT,
                intArrayOf(centre(0), centre(0)),
                8,
                100,
                50,
                rgba = 0xFF0000FF.toInt(),
            )
        assertTrue(port.strokeInto(blue, brush).isSuccess)
        assertEquals(listOf(128, 0, 127, 255), blue.values())
    }

    @Test
    fun refusalsLeaveTargetsUnchangedAndCarryTheNativeMessage() {
        val destination = pixels(1, 1, 1, 2, 3, 4)
        val before = destination.rgba.copyOf()
        val layer = pixels(1, 1, 255, 255, 255, 255)
        val mode = port.blendInto(destination, layer, PhotoBlend(8, 50, 0, 0))
        assertEquals(1, mode.status)
        assertNull(mode.value)
        assertTrue(mode.error!!.contains("Unknown blend mode"))
        val abi = port.blendInto(destination, layer, PhotoBlend(1, 50, 0, 0, abiVersion = 2))
        assertEquals(5, abi.status)
        val wrongMask = PhotoMask(2, 1, ByteArray(2) { -1 })
        val sized = port.blendInto(destination, layer, PhotoBlend(1, 50, 0, 0), wrongMask)
        assertTrue(sized.error!!.contains("layer-sized mask"))
        val aliased = port.blendInto(destination, destination, PhotoBlend(1, 50, 0, 0))
        assertTrue(aliased.error!!.contains("share memory"))
        assertEquals(1, port.blendInto(destination, layer, PhotoBlend(1, -1, 0, 0)).status)
        assertContentEquals(before, destination.rgba)

        val mask = PhotoMask(2, 2, byteArrayOf(9, 9, 9, 9))
        val odd =
            port.strokeInto(mask, PhotoStroke(PhotoStroke.PAINT, intArrayOf(8, 8, 8), 16, 0, 50))
        assertEquals(1, odd.status)
        assertTrue(odd.error!!.contains("points"))
        val radius =
            port.strokeInto(mask, PhotoStroke(PhotoStroke.PAINT, intArrayOf(8, 8), 7, 0, 50))
        assertTrue(radius.error!!.contains("radius"))
        val opacity =
            port.strokeInto(destination, PhotoStroke(PhotoStroke.ERASE, intArrayOf(8, 8), 16, 0, 0))
        assertTrue(opacity.error!!.contains("opacity"))
        val strokeAbi =
            port.strokeInto(
                mask,
                PhotoStroke(PhotoStroke.PAINT, intArrayOf(8, 8), 16, 0, 50, abiVersion = 9),
            )
        assertEquals(5, strokeAbi.status)
        assertContentEquals(byteArrayOf(9, 9, 9, 9), mask.values)
        assertContentEquals(before, destination.rgba)
    }
}
