package dev.hearth.nativecore

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Real JNI -> hearth_photo_plan / _run / _render_layer / _convert. The pipeline owns no pixel
 * arithmetic, so most checks compare it with the same operations made one call at a time through
 * the single-purpose ports; orientation, scale and flatten expectations are literal.
 */
class PhotoPipelinePortTest {
    private val port: PhotoPipelinePort = JniPhotoPipelinePort()
    private val photo = JniPhotoPort()
    private val layers = JniPhotoLayerPort()

    private fun noise(width: Int, height: Int, seed: Int = 20260929): PhotoPixels {
        var state = seed
        return PhotoPixels(
            width,
            height,
            ByteArray(width * height * 4) {
                state = state * 1664525 + 1013904223
                (state ushr 16).toByte()
            },
        )
    }

    // Not named copy(): the data class's own copy() wins over an extension and shares the array.
    private fun PhotoPixels.duplicate() = PhotoPixels(width, height, rgba.copyOf())

    private fun PhotoPixels.red() = List(width * height) { rgba[it * 4].toInt() and 255 }

    private fun ok(result: NativeResult<PhotoPixels>): PhotoPixels {
        assertTrue(result.isSuccess, result.error)
        return checkNotNull(result.value)
    }

    private fun centre(pixel: Int) = 16 * pixel + 8

    @Test
    fun planReturnsTheFinalSizeOfEveryStepKind() {
        fun size(width: Int, height: Int, vararg steps: PhotoStep): PhotoSize {
            val result = port.plan(width, height, steps.toList())
            assertTrue(result.isSuccess, result.error)
            return checkNotNull(result.value)
        }
        for (exif in listOf(1, 2, 3, 4)) assertEquals(
            PhotoSize(4, 2),
            size(4, 2, PhotoStep.orient(exif)),
        )
        for (exif in listOf(5, 6, 7, 8)) assertEquals(
            PhotoSize(2, 4),
            size(4, 2, PhotoStep.orient(exif)),
        )
        assertEquals(PhotoSize(2, 2), size(4, 2, PhotoStep.crop(1, 0, 2, 2)))
        assertEquals(PhotoSize(2, 4), size(4, 2, PhotoStep.rotate(1)))
        assertEquals(PhotoSize(4, 2), size(4, 2, PhotoStep.rotate(2)))
        assertEquals(PhotoSize(4, 2), size(4, 2, PhotoStep.flip(horizontal = true)))
        assertEquals(PhotoSize(8, 3), size(4, 2, PhotoStep.resize(8, 3)))
        // (4*150+50)/100 = 6 and (2*150+50)/100 = 3; 10 percent of a 4x2 image floors to 0 and
        // clamps to 1.
        assertEquals(PhotoSize(6, 3), size(4, 2, PhotoStep.scale(150)))
        assertEquals(PhotoSize(1, 1), size(4, 2, PhotoStep.scale(10)))
        assertEquals(PhotoSize(3, 2), size(4, 2, PhotoStep.straighten(1000, 3, 2)))
        assertEquals(PhotoSize(4, 2), size(4, 2, PhotoStep.filter(PhotoFilterId.BLUR, 5)))
        assertEquals(
            PhotoSize(2, 6),
            size(
                4,
                2,
                PhotoStep.orient(6),
                PhotoStep.crop(0, 0, 1, 3),
                PhotoStep.scale(200),
                PhotoStep.grayscale(),
            ),
        )
        assertEquals(PhotoSize(4, 2), size(4, 2))
    }

    @Test
    fun planRefusesBadProgramsWithTheStepNumberAndNativeText() {
        fun refusal(width: Int, height: Int, vararg steps: PhotoStep): String {
            val result = port.plan(width, height, steps.toList())
            assertEquals(1, result.status)
            assertNull(result.value)
            return checkNotNull(result.error)
        }
        assertEquals("Step 1: Crop is outside the image", refusal(4, 2, PhotoStep.crop(3, 0, 2, 1)))
        assertEquals(
            "Step 2: Rotate must be 1 to 3 quarter turns",
            refusal(4, 2, PhotoStep.grayscale(), PhotoStep.rotate(0)),
        )
        assertEquals("Step 1: Orientation must be 1 to 8", refusal(4, 2, PhotoStep.orient(9)))
        assertEquals(
            "Step 1: Unknown photo filter kind",
            refusal(4, 2, PhotoStep.filter(99, 5)),
        )
        assertEquals(
            "Step 1: Filter amount is out of range",
            refusal(4, 2, PhotoStep.filter(PhotoFilterId.SEPIA, 0)),
        )
        assertEquals(
            "Step 1: Scale must be 10 to 400 percent",
            refusal(4, 2, PhotoStep.scale(9)),
        )
        assertEquals(
            "Step 1: Unused step parameters must be zero",
            refusal(4, 2, PhotoStep(PhotoStep.GRAYSCALE, 1)),
        )
        assertEquals("Step 1: Unknown photo step kind", refusal(4, 2, PhotoStep(42)))
        assertTrue(refusal(4, 2, PhotoStep.resize(20_000, 1)).startsWith("Step 1: Resize must be"))
        assertTrue(refusal(4000, 3000, PhotoStep.scale(200)).contains("outside 12,000,000 pixels"))
        assertTrue(refusal(4001, 3000).contains("outside 12,000,000 pixels"))
        assertEquals(
            "Invalid photo step list",
            refusal(4, 2, *Array(PhotoPipelineAbi.STEP_LIMIT + 1) { PhotoStep.grayscale() }),
        )
    }

    @Test
    fun orientProducesTheStandardExifTransforms() {
        // a b c
        // d e f      pixel i carries red = i
        val source =
            PhotoPixels(
                3,
                2,
                ByteArray(24) {
                    if (it % 4 == 0) (it / 4 + 1).toByte() else if (it % 4 == 3) -1 else 0
                },
            )
        val expected =
            mapOf(
                1 to (3 to listOf(1, 2, 3, 4, 5, 6)),
                2 to (3 to listOf(3, 2, 1, 6, 5, 4)),
                3 to (3 to listOf(6, 5, 4, 3, 2, 1)),
                4 to (3 to listOf(4, 5, 6, 1, 2, 3)),
                5 to (2 to listOf(1, 4, 2, 5, 3, 6)),
                6 to (2 to listOf(4, 1, 5, 2, 6, 3)),
                7 to (2 to listOf(6, 3, 5, 2, 4, 1)),
                8 to (2 to listOf(3, 6, 2, 5, 1, 4)),
            )
        for ((exif, want) in expected) {
            val upright = ok(port.run(source, listOf(PhotoStep.orient(exif))))
            assertEquals(want.first, upright.width, "orientation $exif width")
            assertEquals(6 / want.first, upright.height, "orientation $exif height")
            assertEquals(want.second, upright.red(), "orientation $exif")
        }
    }

    @Test
    fun runEqualsTheSameStepsMadeOneCallAtATime() {
        val source = noise(9, 7)
        val untouched = source.duplicate()
        val program =
            listOf(
                PhotoStep.crop(1, 1, 7, 5),
                PhotoStep.rotate(1),
                PhotoStep.flip(horizontal = true),
                PhotoStep.filter(PhotoFilterId.EXPOSURE, 40),
                PhotoStep.filter(PhotoFilterId.SATURATION, -30),
                PhotoStep.grayscale(),
                PhotoStep.resize(6, 4),
                PhotoStep.straighten(150, 5, 3),
            )
        val viaPipeline = ok(port.run(source, program))
        assertContentEquals(untouched.rgba, source.rgba)

        var by = ok(photo.apply(source, PixelOperation(PixelOperation.CROP, 1, 1, 7, 5)))
        by = ok(photo.apply(by, PixelOperation(PixelOperation.ROTATE_90)))
        by = ok(photo.apply(by, PixelOperation(PixelOperation.FLIP_HORIZONTAL)))
        assertTrue(photo.adjustInPlace(by, PhotoAdjust(PhotoAdjust.EXPOSURE, 40)).isSuccess)
        assertTrue(photo.adjustInPlace(by, PhotoAdjust(PhotoAdjust.SATURATION, -30)).isSuccess)
        by = ok(photo.apply(by, PixelOperation(PixelOperation.GRAYSCALE)))
        by = ok(photo.resize(by, PhotoResize(6, 4)))
        by = ok(photo.straighten(by, PhotoStraighten(150, 5, 3)))
        assertEquals(5, viaPipeline.width)
        assertEquals(3, viaPipeline.height)
        assertContentEquals(by.rgba, viaPipeline.rgba)
    }

    @Test
    fun scaleAndAnEmptyProgramMatchTheirDefinitions() {
        val source = noise(7, 5)
        val copy = ok(port.run(source, emptyList()))
        assertNotSame(source.rgba, copy.rgba)
        assertContentEquals(source.rgba, copy.rgba)
        val scaled = ok(port.run(source, listOf(PhotoStep.scale(150))))
        assertEquals(PhotoSize(11, 8), PhotoSize(scaled.width, scaled.height))
        assertContentEquals(ok(photo.resize(source, PhotoResize(11, 8))).rgba, scaled.rgba)
    }

    @Test
    fun everyNewFilterRunsThroughAProgram() {
        val source = noise(6, 5)
        for ((kind, amount) in
            listOf(
                PhotoFilterId.HUE to 90,
                PhotoFilterId.SEPIA to 100,
                PhotoFilterId.INVERT to 100,
                PhotoFilterId.GRAYSCALE to 100,
                PhotoFilterId.SHARPEN to 50,
            )) {
            val changed = ok(port.run(source, listOf(PhotoStep.filter(kind, amount))))
            assertEquals(6, changed.width)
            assertEquals(5, changed.height)
            assertTrue(!changed.rgba.contentEquals(source.rgba), "filter $kind changes the pixels")
            // Alpha is untouched by every colour filter except the sharpen kernel's rounding.
            if (kind != PhotoFilterId.SHARPEN) {
                for (index in 3 until source.rgba.size step 4) assertEquals(
                    source.rgba[index],
                    changed.rgba[index],
                    "filter $kind alpha",
                )
            }
        }
        // Blur sigma scales with the image's longest side (sigma100 = amount * max(w,h) /
        // 100, photo_filters.h), so on the 6x5 image above every allowed amount rounds to
        // an identity kernel by design. A 2048-wide source makes amount 3 a sigma of 0.61,
        // which changes pixels while staying inside the same bounds.
        val wide = noise(2048, 4)
        val blurred = ok(port.run(wide, listOf(PhotoStep.filter(PhotoFilterId.BLUR, 3))))
        assertEquals(2048, blurred.width)
        assertEquals(4, blurred.height)
        assertTrue(!blurred.rgba.contentEquals(wide.rgba), "blur changes the pixels")
    }

    @Test
    fun renderLayerEqualsBlendingTheFinishedLayerByHand() {
        val destination = noise(12, 9, seed = 7)
        val content = noise(5, 4, seed = 11)
        val stroke =
            PhotoStroke(
                PhotoStroke.ERASE,
                intArrayOf(centre(1), centre(2), centre(4), centre(3)),
                48,
                50,
                90,
            )
        val program = listOf(PhotoStep.rotate(1), PhotoStep.filter(PhotoFilterId.SEPIA, 60))
        val request =
            PhotoLayerRender(
                content = content,
                steps = program,
                maskStrokes = listOf(stroke),
                blendMode = PhotoBlend.MULTIPLY,
                opacityPercent = 70,
                x = 3,
                y = -1,
            )

        val rendered = destination.duplicate()
        val result = port.renderLayer(rendered, request)
        assertTrue(result.isSuccess, result.error)
        assertEquals(Unit, result.value)

        val finished = ok(port.run(content, program))
        assertEquals(4, finished.width)
        assertEquals(5, finished.height)
        val mask =
            PhotoMask(
                finished.width,
                finished.height,
                ByteArray(finished.width * finished.height) { -1 },
            )
        assertTrue(layers.strokeInto(mask, stroke).isSuccess)
        assertTrue(mask.values.any { it != (-1).toByte() }, "the erase stroke must hide something")
        val manual = destination.duplicate()
        assertTrue(
            layers
                .blendInto(manual, finished, PhotoBlend(PhotoBlend.MULTIPLY, 70, 3, -1), mask)
                .isSuccess
        )
        assertContentEquals(manual.rgba, rendered.rgba)
        assertTrue(!rendered.rgba.contentEquals(destination.rgba))
    }

    @Test
    fun aPaintLayerStartsTransparentAndTakesItsStrokes() {
        val destination = noise(10, 8, seed = 3)
        val red =
            PhotoStroke(
                PhotoStroke.PAINT,
                intArrayOf(centre(3), centre(3), centre(6), centre(4)),
                40,
                100,
                100,
                0xFF0000FF.toInt(),
            )
        val cutout = PhotoStroke(PhotoStroke.ERASE, intArrayOf(centre(4), centre(3)), 24, 100, 100)
        val request =
            PhotoLayerRender(
                content = null,
                canvasWidth = 10,
                canvasHeight = 8,
                paintStrokes = listOf(red, cutout),
                blendMode = PhotoBlend.NORMAL,
                opacityPercent = 100,
            )
        val rendered = destination.duplicate()
        assertTrue(port.renderLayer(rendered, request).isSuccess)

        val canvas = PhotoPixels(10, 8, ByteArray(10 * 8 * 4))
        assertTrue(layers.strokeInto(canvas, red).isSuccess)
        assertTrue(layers.strokeInto(canvas, cutout).isSuccess)
        val manual = destination.duplicate()
        assertTrue(
            layers.blendInto(manual, canvas, PhotoBlend(PhotoBlend.NORMAL, 100, 0, 0)).isSuccess
        )
        assertContentEquals(manual.rgba, rendered.rgba)
        assertTrue(!rendered.rgba.contentEquals(destination.rgba))
    }

    @Test
    fun aRefusedLayerLeavesTheDestinationUntouched() {
        val destination = noise(8, 6, seed = 5)
        val before = destination.duplicate()
        val content = noise(4, 4, seed = 6)
        fun refused(request: PhotoLayerRender): String {
            val result = port.renderLayer(destination, request)
            assertEquals(1, result.status)
            assertNull(result.value)
            assertContentEquals(before.rgba, destination.rgba)
            return checkNotNull(result.error)
        }
        assertTrue(refused(PhotoLayerRender(content, blendMode = 99)).isNotEmpty())
        assertEquals(
            "Step 2: Crop is outside the image",
            refused(
                PhotoLayerRender(
                    content,
                    steps = listOf(PhotoStep.grayscale(), PhotoStep.crop(3, 3, 3, 3)),
                )
            ),
        )
        assertTrue(refused(PhotoLayerRender(content, opacityPercent = 101)).isNotEmpty())
        assertTrue(refused(PhotoLayerRender(null, canvasWidth = 0, canvasHeight = 0)).isNotEmpty())
        assertTrue(
            refused(PhotoLayerRender(content, canvasWidth = 4, canvasHeight = 4)).isNotEmpty()
        )
        val badStroke = PhotoStroke(PhotoStroke.PAINT, intArrayOf(0, 0), 1, 0, 100)
        assertTrue(
            refused(PhotoLayerRender(content, paintStrokes = listOf(badStroke))).isNotEmpty()
        )
        // The layer is the destination's own array: a native overlap refusal, not an aliased write.
        assertTrue(refused(PhotoLayerRender(destination)).isNotEmpty())
    }

    @Test
    fun convertPacksAndUnpacksBitmapIntsAndFlattensOverWhite() {
        val rgba = PhotoPixels(3, 1, byteArrayOf(10, 20, 30, 40, -1, -128, 0, -1, 0, 0, 0, 0))
        val argb = port.rgbaToArgb(rgba)
        assertTrue(argb.isSuccess, argb.error)
        assertContentEquals(
            intArrayOf((40 shl 24) or (10 shl 16) or (20 shl 8) or 30, 0xFFFF8000.toInt(), 0),
            argb.value,
        )
        val back = ok(port.argbToRgba(checkNotNull(argb.value), 3, 1))
        assertContentEquals(rgba.rgba, back.rgba)

        val translucent =
            PhotoPixels(3, 1, byteArrayOf(-56, 100, 50, -128, 77, 88, 99, -1, 5, 6, 7, 0))
        val flat = checkNotNull(port.rgbaToArgb(translucent, flattenOnWhite = true).value)
        // (c*a + 255*(255-a) + 127) / 255 with a = 128; opaque is unchanged; transparent is white.
        assertContentEquals(
            intArrayOf(
                (255 shl 24) or (227 shl 16) or (177 shl 8) or 152,
                (255 shl 24) or (77 shl 16) or (88 shl 8) or 99,
                0xFFFFFFFF.toInt(),
            ),
            flat,
        )
        val flatRgba =
            ok(
                port.argbToRgba(
                    intArrayOf(0x00123456, 0x80FF0000.toInt()),
                    2,
                    1,
                    flattenOnWhite = true,
                )
            )
        assertEquals(listOf(255, 255, 255, 255), flatRgba.rgba.take(4).map { it.toInt() and 255 })
        assertEquals(listOf(255, 127, 127, 255), flatRgba.rgba.drop(4).map { it.toInt() and 255 })
    }

    @Test
    fun convertRefusesBadSizesAndNeverHalfWritesATarget() {
        assertEquals(1, port.rgbaToArgb(PhotoPixels(2, 2, ByteArray(4))).status)
        assertEquals(1, port.argbToRgba(IntArray(3), 2, 2).status)
        val oversize = port.rgbaToArgb(PhotoPixels(20_000, 1, ByteArray(4)))
        assertEquals(1, oversize.status)
        assertTrue(checkNotNull(oversize.error).contains("outside 12,000,000 pixels"))
        assertEquals(1, port.argbToRgba(IntArray(1), 0, 1).status)

        val target = IntArray(2) { 0x11223344 }
        val mismatch =
            PhotoPipelineNativeBridge.convertToArgb(
                byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
                2,
                1,
                99,
                0,
                target,
            )
        assertEquals(5, mismatch.status)
        assertContentEquals(intArrayOf(0x11223344, 0x11223344), target)
        val bytes = ByteArray(8) { 9 }
        val refused = PhotoPipelineNativeBridge.convertToRgba(intArrayOf(1, 2), 2, 1, 99, 0, bytes)
        assertEquals(5, refused.status)
        assertContentEquals(ByteArray(8) { 9 }, bytes)
    }

    @Test
    fun progressReportsFractionsAndCancelsWithoutAResult() {
        val source = noise(40, 30)
        val program =
            listOf(
                PhotoStep.filter(PhotoFilterId.BLUR, 4),
                PhotoStep.resize(80, 60),
                PhotoStep.grayscale(),
            )
        val fractions = mutableListOf<Double>()
        assertTrue(
            port
                .run(source, program) {
                    fractions += it
                    true
                }
                .isSuccess
        )
        assertTrue(fractions.size >= 4, "one report before each step, one after the last")
        assertTrue(fractions.all { it in 0.0..1.0 })
        assertEquals(fractions.sorted(), fractions)
        assertEquals(1.0, fractions.last())

        val immediately = port.run(source, program) { false }
        assertEquals(4, immediately.status)
        assertNull(immediately.value)
        assertTrue(checkNotNull(immediately.error).isNotEmpty())
        // Every report can cancel, including the last one at 1.0; a run that is never refused
        // finishes.
        for (cancelAt in 1..fractions.size) {
            var calls = 0
            val result = port.run(source, program) { ++calls < cancelAt }
            assertEquals(4, result.status, "cancel at call $cancelAt")
            assertNull(result.value)
        }
        assertTrue(port.run(source, program) { true }.isSuccess)

        val destination = noise(12, 9)
        val before = destination.duplicate()
        val layer =
            PhotoLayerRender(noise(6, 6), steps = listOf(PhotoStep.filter(PhotoFilterId.BLUR, 2)))
        val cancelled = port.renderLayer(destination, layer) { false }
        assertEquals(4, cancelled.status)
        assertContentEquals(before.rgba, destination.rgba)
    }

    @Test
    fun aThrowingProgressCallbackSurfacesItsOwnException() {
        val source = noise(8, 8)
        val failure =
            assertFailsWith<IllegalStateException> {
                port.run(source, listOf(PhotoStep.grayscale())) {
                    throw IllegalStateException("callback failed")
                }
            }
        assertEquals("callback failed", failure.message)
        val destination = noise(8, 8)
        val before = destination.duplicate()
        assertFailsWith<IllegalStateException> {
            port.renderLayer(destination, PhotoLayerRender(noise(4, 4))) {
                throw IllegalStateException("layer callback failed")
            }
        }
        assertContentEquals(before.rgba, destination.rgba)
    }
}
