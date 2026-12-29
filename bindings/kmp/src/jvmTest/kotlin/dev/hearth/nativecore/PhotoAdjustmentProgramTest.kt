package dev.hearth.nativecore

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.*

/** Real JNI programs, literal tone references and an independent host PNG encoder/decoder. */
class PhotoAdjustmentProgramTest {
    private val native: PhotoPipelinePort = JniPhotoPipelinePort()
    private val steps =
        listOf(
            PhotoStep.filter(PhotoFilterId.EXPOSURE, 100),
            PhotoStep.filter(PhotoFilterId.CONTRAST, -50),
        )

    private fun greys(vararg codes: Int): PhotoPixels =
        PhotoPixels(
            codes.size,
            1,
            ByteArray(codes.size * 4) {
                if (it % 4 == 3) -1 else codes[it / 4].toByte()
            },
        )

    @Test
    fun temporaryAndSavedProgramsMatchLiteralExposureContrastValues() {
        val source = greys(0, 1, 7, 64, 128, 200, 254, 255)
        val untouched = source.rgba.copyOf()
        // Exposure +1 EV gives 0,2,14,90,176,255,255,255; contrast -50 uses slope .25.
        val expected = greys(96, 96, 99, 118, 140, 159, 159, 159)
        val preview = native.run(source, steps)
        assertTrue(preview.isSuccess, preview.error)
        assertContentEquals(expected.rgba, preview.value!!.rgba)
        val reopenedProgram = native.run(source, steps.toList())
        assertTrue(reopenedProgram.isSuccess, reopenedProgram.error)
        assertContentEquals(preview.value!!.rgba, reopenedProgram.value!!.rgba)
        assertContentEquals(untouched, source.rgba)
        val reverse = native.run(source, steps.reversed())
        assertTrue(reverse.isSuccess, reverse.error)
        assertFalse(
            preview.value!!.rgba.contentEquals(reverse.value!!.rgba),
            "Order affects pixels",
        )
    }

    @Test
    fun adjustedLayerMutatesBaseAndHostPngRetainsItsExactPixels() {
        val base = native.run(greys(64, 128, 200), steps).value!!
        val layer = PhotoLayerRender(greys(64), steps = steps, x = 1)
        val composed = native.renderLayer(base, layer)
        assertTrue(composed.isSuccess, composed.error)
        assertEquals(Unit, composed.value)
        // renderLayer returns Unit: its observable result is the destination array mutation.
        assertContentEquals(greys(118, 118, 159).rgba, base.rgba)
        val argb = native.rgbaToArgb(base).value!!
        val bitmap = BufferedImage(base.width, base.height, BufferedImage.TYPE_INT_ARGB)
        bitmap.setRGB(0, 0, base.width, base.height, argb, 0, base.width)
        val png = ByteArrayOutputStream()
        assertTrue(ImageIO.write(bitmap, "PNG", png))
        val decoded = ImageIO.read(ByteArrayInputStream(png.toByteArray()))
        assertEquals(3, decoded.width)
        assertEquals(1, decoded.height)
        val read = decoded.getRGB(0, 0, decoded.width, decoded.height, null, 0, decoded.width)
        assertContentEquals(argb, read)
        assertContentEquals(base.rgba, native.argbToRgba(read, 3, 1).value!!.rgba)
    }

    @Test
    fun cancellingAdjustmentProgramNeverReturnsPartialPreviewOrWritesSource() {
        val source = greys(64, 128, 200)
        val untouched = source.rgba.copyOf()
        var calls = 0
        val result = native.run(source, steps) { ++calls < 2 }
        assertEquals(PhotoPipelineAbi.STATUS_CANCELLED, result.status)
        assertNull(result.value)
        assertContentEquals(untouched, source.rgba)
        assertTrue(native.run(source, steps).isSuccess)
    }

    @Test
    fun combinedPartialFiltersRenderEveryStepAndLeaveTheOriginalUntouched() {
        val source =
            PhotoPixels(
                16,
                12,
                ByteArray(16 * 12 * 4) { i ->
                    when (i % 4) {
                        0 -> ((i / 4 * 17) % 256).toByte()
                        1 -> ((i / 4 * 31) % 256).toByte()
                        2 -> ((i / 4 * 7) % 256).toByte()
                        else -> -1
                    }
                },
            )
        val original = source.rgba.copyOf()
        val all =
            listOf(
                    PhotoFilterId.GRAYSCALE,
                    PhotoFilterId.EXPOSURE,
                    PhotoFilterId.CONTRAST,
                    PhotoFilterId.HIGHLIGHTS,
                    PhotoFilterId.SHADOWS,
                    PhotoFilterId.SATURATION,
                    PhotoFilterId.HUE,
                    PhotoFilterId.SEPIA,
                    PhotoFilterId.INVERT,
                    PhotoFilterId.BLUR,
                    PhotoFilterId.SHARPEN,
                )
                .map { PhotoStep.filter(it, 10) }
        val preview = native.run(source, all)
        assertTrue(preview.isSuccess, preview.error)
        val separate =
            all.fold(source) { pixels, step ->
                val result = native.run(pixels, listOf(step))
                assertTrue(result.isSuccess, result.error)
                assertNotNull(result.value)
            }
        assertContentEquals(separate.rgba, preview.value!!.rgba)
        assertContentEquals(preview.value!!.rgba, native.run(source, all.toList()).value!!.rgba)
        assertContentEquals(original, source.rgba)
        assertEquals(16 to 12, preview.value!!.width to preview.value!!.height)
    }
}
