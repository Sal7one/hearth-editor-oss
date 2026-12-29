package dev.hearth.nativecore

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Real JNI → `hearth_photo_adjust` / `hearth_photo_straighten` path. Expected codes come from an
 * independent exact-arithmetic evaluation of the photo.h definitions (60-digit Decimal for
 * exposure, exact fractions for the integer kinds), not from the native code.
 */
class PhotoAdjustStraightenPortTest {
    private val port = JniPhotoPort()
    private val adjust: PhotoAdjustPort = port
    private val straighten: PhotoStraightenPort = port

    private fun PhotoPixels.values() = rgba.map { it.toInt() and 255 }

    /** A grey ramp of [codes], one pixel each, with alpha 255 - index. */
    private fun greys(codes: List<Int>) =
        PhotoPixels(
            codes.size,
            1,
            ByteArray(codes.size * 4) { i ->
                (if (i % 4 == 3) 255 - i / 4 else codes[i / 4]).toByte()
            },
        )

    private fun adjusted(kind: Int, amount: Int, codes: List<Int>): List<Int> {
        val image = greys(codes)
        val result = adjust.adjustInPlace(image, PhotoAdjust(kind, amount))
        assertTrue(result.isSuccess, result.error)
        assertEquals(Unit, result.value)
        val values = image.values()
        for (index in codes.indices) {
            assertEquals(255 - index, values[index * 4 + 3], "alpha must not change")
            assertEquals(values[index * 4], values[index * 4 + 1])
            assertEquals(values[index * 4], values[index * 4 + 2])
        }
        return codes.indices.map { values[it * 4] }
    }

    @Test
    fun exposureAndContrastMatchExactReferenceCodes() {
        val codes = listOf(0, 1, 7, 64, 128, 200, 254, 255)
        assertEquals(
            listOf(0, 2, 14, 90, 176, 255, 255, 255),
            adjusted(PhotoAdjust.EXPOSURE, 100, codes),
        )
        // v = 7 at -100 is an exact 3.5 tie that rounds up.
        assertEquals(
            listOf(0, 1, 4, 44, 92, 146, 187, 188),
            adjusted(PhotoAdjust.EXPOSURE, -100, codes),
        )
        assertEquals(
            listOf(0, 4, 23, 125, 239, 255, 255, 255),
            adjusted(PhotoAdjust.EXPOSURE, 200, codes),
        )
        val contrast = listOf(0, 1, 64, 100, 127, 128, 155, 200, 254, 255)
        assertEquals(
            listOf(0, 0, 0, 66, 126, 129, 189, 255, 255, 255),
            adjusted(PhotoAdjust.CONTRAST, 50, contrast),
        )
        assertEquals(
            listOf(96, 96, 112, 121, 127, 128, 134, 146, 159, 159),
            adjusted(PhotoAdjust.CONTRAST, -50, contrast),
        )
        assertEquals(List(contrast.size) { 128 }, adjusted(PhotoAdjust.CONTRAST, -100, contrast))
    }

    @Test
    fun highlightsShadowsAndSaturationMatchExactReferenceCodes() {
        val high = listOf(0, 127, 128, 129, 160, 200, 230, 254, 255)
        assertEquals(
            listOf(0, 127, 128, 129, 166, 218, 246, 255, 255),
            adjusted(PhotoAdjust.HIGHLIGHTS, 100, high),
        )
        assertEquals(
            listOf(0, 127, 128, 129, 158, 177, 164, 130, 128),
            adjusted(PhotoAdjust.HIGHLIGHTS, -100, high),
        )
        val low = listOf(0, 1, 30, 64, 100, 126, 127, 128, 255)
        assertEquals(
            listOf(128, 126, 87, 80, 101, 126, 127, 128, 255),
            adjusted(PhotoAdjust.SHADOWS, 100, low),
        )
        assertEquals(
            listOf(0, 1, 24, 58, 98, 126, 127, 128, 255),
            adjusted(PhotoAdjust.SHADOWS, -37, low),
        )

        fun colours() =
            PhotoPixels(
                3,
                1,
                byteArrayOf(
                    200.toByte(),
                    100,
                    50,
                    255.toByte(),
                    10,
                    250.toByte(),
                    60,
                    0,
                    1,
                    2,
                    3,
                    9,
                ),
            )
        val muted = colours()
        assertTrue(adjust.adjustInPlace(muted, PhotoAdjust(PhotoAdjust.SATURATION, -50)).isSuccess)
        assertEquals(listOf(162, 112, 87, 255, 83, 203, 108, 0, 2, 2, 3, 9), muted.values())
        val grey = colours()
        assertTrue(adjust.adjustInPlace(grey, PhotoAdjust(PhotoAdjust.SATURATION, -100)).isSuccess)
        val gray = port.apply(colours(), PixelOperation(PixelOperation.GRAYSCALE))
        assertContentEquals(gray.value!!.rgba, grey.rgba)
        assertEquals(listOf(124, 124, 124, 255), grey.values().take(4))
        val vivid = colours()
        assertTrue(adjust.adjustInPlace(vivid, PhotoAdjust(PhotoAdjust.SATURATION, 100)).isSuccess)
        assertEquals(listOf(255, 76, 0, 255, 0, 255, 0, 0, 0, 2, 4, 9), vivid.values())
    }

    @Test
    fun invalidAdjustmentsFailWithoutChangingTheImage() {
        val image = greys(listOf(10, 20, 30))
        val before = image.rgba.copyOf()
        for (request in
            listOf(
                PhotoAdjust(PhotoAdjust.EXPOSURE, 0),
                PhotoAdjust(PhotoAdjust.EXPOSURE, 201),
                PhotoAdjust(PhotoAdjust.CONTRAST, -101),
                PhotoAdjust(PhotoAdjust.HIGHLIGHTS, 101),
                PhotoAdjust(PhotoAdjust.SHADOWS, 0),
                PhotoAdjust(PhotoAdjust.SATURATION, 101),
                PhotoAdjust(6, 10),
                PhotoAdjust(0, 10),
            )) {
            val result = adjust.adjustInPlace(image, request)
            assertEquals(1, result.status, request.toString())
            assertNull(result.value)
            assertTrue(result.error!!.isNotEmpty())
            assertContentEquals(before, image.rgba)
        }
        val abi = adjust.adjustInPlace(image, PhotoAdjust(PhotoAdjust.CONTRAST, 10, abiVersion = 2))
        assertEquals(5, abi.status)
        assertEquals(
            1,
            adjust.adjustInPlace(PhotoPixels(2, 1, ByteArray(4)), PhotoAdjust(2, 10)).status,
        )
        assertContentEquals(before, image.rgba)
    }

    @Test
    fun straightenIsClockwisePositiveAndReturnsTheRequestedWindow() {
        // A 3x3 red dot 11 px right of the centre of a 41x41 opaque black image.
        val size = 41
        val source =
            PhotoPixels(
                size,
                size,
                ByteArray(size * size * 4) { i ->
                    val x = (i / 4) % size
                    val y = (i / 4) / size
                    when (i % 4) {
                        0 -> if (x in 30..32 && y in 19..21) 255.toByte() else 0
                        3 -> 255.toByte()
                        else -> 0
                    }
                },
            )
        for (angle in listOf(1000, -1000)) {
            val result = straighten.straighten(source, PhotoStraighten(angle, size, size))
            assertTrue(result.isSuccess, result.error)
            val out = result.value!!
            assertEquals(size, out.width)
            assertEquals(size, out.height)
            var weight = 0.0
            var cx = 0.0
            var cy = 0.0
            val values = out.values()
            for (y in 0 until size) for (x in 0 until size) {
                val red = values[(y * size + x) * 4]
                weight += red
                cx += red * (x + 0.5)
                cy += red * (y + 0.5)
            }
            cx /= weight
            cy /= weight
            val t = angle * Math.PI / 18000.0
            assertEquals(20.5 + 11 * cos(t), cx, 0.25)
            assertEquals(20.5 + 11 * sin(t), cy, 0.25)
            // Positive = clockwise on screen: a dot right of centre moves DOWN.
            assertTrue(if (angle > 0) cy > 21.5 else cy < 19.5, "centroid y $cy for $angle")
        }

        // 90x60 at 10 degrees with the aspect-preserving no-corner size 72x48.
        val wide = PhotoPixels(90, 60, ByteArray(90 * 60 * 4) { if (it % 4 == 3) -1 else 77 })
        val window = straighten.straighten(wide, PhotoStraighten(1000, 72, 48))
        assertTrue(window.isSuccess, window.error)
        assertEquals(72, window.value!!.width)
        assertEquals(48, window.value!!.height)
        assertEquals(72 * 48 * 4, window.value!!.rgba.size)
        assertTrue(
            window.value!!.values().withIndex().all { (i, v) -> v == if (i % 4 == 3) 255 else 77 }
        )
    }

    @Test
    fun invalidStraightenRequestsFailWithoutPixels() {
        val source = PhotoPixels(4, 3, ByteArray(48) { -1 })
        for (request in
            listOf(
                PhotoStraighten(0, 4, 3),
                PhotoStraighten(4501, 4, 3),
                PhotoStraighten(-4501, 4, 3),
                PhotoStraighten(1000, 5, 3),
                PhotoStraighten(1000, 4, 0),
                PhotoStraighten(1000, -1, 3),
                PhotoStraighten(1000, 4, 3, pixelFormat = 2),
            )) {
            val result = straighten.straighten(source, request)
            assertEquals(1, result.status, request.toString())
            assertNull(result.value)
            assertTrue(result.error!!.isNotEmpty())
        }
        assertEquals(
            5,
            straighten.straighten(source, PhotoStraighten(1000, 4, 3, abiVersion = 2)).status,
        )
        assertTrue(straighten.straighten(source, PhotoStraighten(4500, 4, 3)).isSuccess)
        assertTrue(straighten.straighten(source, PhotoStraighten(-4500, 1, 1)).isSuccess)
    }
}
