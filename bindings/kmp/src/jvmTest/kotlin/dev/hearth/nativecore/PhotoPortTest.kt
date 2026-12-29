package dev.hearth.nativecore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoPortTest {
    @Test
    fun jniCropPreservesPixelsAndReportsInvalidGeometry() {
        val port = JniPhotoPort()
        val source =
            PhotoPixels(
                2,
                2,
                byteArrayOf(
                    10,
                    20,
                    30,
                    -1,
                    40,
                    50,
                    60,
                    -1,
                    70,
                    80,
                    90,
                    -1,
                    100,
                    110,
                    120,
                    -1,
                ),
            )
        val cropped = port.apply(source, PixelOperation(PixelOperation.CROP, 1, 0, 1, 2))
        assertTrue(cropped.isSuccess, cropped.error)
        assertEquals(1, cropped.value?.width)
        assertEquals(2, cropped.value?.height)
        assertEquals(40, cropped.value!!.rgba[0].toInt())
        assertEquals(100, cropped.value!!.rgba[4].toInt())

        val invalid = port.apply(source, PixelOperation(PixelOperation.CROP, 1, 0, 2, 2))
        assertEquals(1, invalid.status)
        assertTrue(invalid.error!!.contains("Crop is outside"))
    }

    @Test
    fun jniResizeUsesPremultipliedAlphaAndReportsCancellation() {
        val port: PhotoResizePort = JniPhotoPort()
        val source =
            PhotoPixels(
                2,
                1,
                byteArrayOf(
                    -1,
                    0,
                    0,
                    0,
                    0,
                    0,
                    -1,
                    -1,
                ),
            )
        val resized = port.resize(source, PhotoResize(3, 1))
        assertTrue(resized.isSuccess, resized.error)
        assertEquals(3, resized.value?.width)
        assertEquals(1, resized.value?.height)
        assertEquals(
            listOf(0, 0, 0, 0, 0, 0, 255, 128, 0, 0, 255, 255),
            resized.value!!.rgba.map { it.toInt() and 255 },
        )

        val cancelled = port.resize(source, PhotoResize(3, 1)) { fraction -> fraction < 1.0 }
        assertEquals(4, cancelled.status)
        assertNull(cancelled.value)
        assertTrue(cancelled.error!!.contains("cancelled"))

        val unsupported = port.resize(source, PhotoResize(3, 1, filter = 99))
        assertEquals(1, unsupported.status)
        assertNull(unsupported.value)
        val unknownVersion = port.resize(source, PhotoResize(3, 1, policyVersion = 99))
        assertEquals(5, unknownVersion.status)
    }
}
