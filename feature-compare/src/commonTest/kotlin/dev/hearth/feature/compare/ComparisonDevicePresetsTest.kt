package dev.hearth.feature.compare

import kotlin.test.*

class ComparisonDevicePresetsTest {
    private fun image(width: Int, height: Int, calibration: ImageCalibration = ImageCalibration()) =
        ComparedImage("a.png", "Screenshot", width, height, "Fixture", calibration)

    @Test
    fun catalogSeparatesPanelsAndNeverUsesPhysicalPpiForDp() {
        assertEquals(18, ComparisonDevicePresets.all.size)
        assertEquals(18, ComparisonDevicePresets.all.map { it.id }.toSet().size)
        ComparisonDevicePresets.all.forEach { p ->
            val c = assertNotNull(p.calibrate(image(p.width, p.height)))
            assertNull(c.logicalDpi)
            assertNull(c.pixelsPerUnit(MeasureUnit.DP, GuideAxis.VERTICAL))
            assertEquals(p.ppi, c.ppiX)
            assertTrue(p.ppi in 250.0..600.0)
        }
        assertEquals(489.0, ComparisonDevicePresets.find("pixel-8-pro")!!.ppi)
        assertNotEquals(
            ComparisonDevicePresets.find("galaxy-z-fold7-inner")!!.ppi,
            ComparisonDevicePresets.find("galaxy-z-fold7-cover")!!.ppi,
        )
        assertTrue(ComparisonDevicePresets.find("galaxy-s26-ultra")!!.estimated)
    }

    @Test
    fun reducedResolutionAndResizeNeverDoubleScaleDp() {
        val preset = ComparisonDevicePresets.find("galaxy-s24-ultra")!!
        val source = image(540, 1170, ImageCalibration(logicalDpi = 480.0, captureScale = .5))
        val c = assertNotNull(preset.calibrate(source))
        assertEquals(.375, c.physicalPixelScale)
        assertEquals(1.5, c.pixelsPerUnit(MeasureUnit.DP, GuideAxis.VERTICAL))
        assertEquals(505.0 * .375, c.pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL))
        assertEquals(
            c.pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL),
            c.copy(captureScale = .25).pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL),
        )
        val manual = c.asManual()
        assertNull(manual.devicePresetId)
        assertEquals(
            c.pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL),
            manual.pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL),
        )
    }

    @Test
    fun rotationAndRoundingAreAllowedButStretchedOrCroppedFullFramesAreRefused() {
        val p = ComparisonDevicePresets.find("pixel-8-pro")!!
        assertEquals(1.0, p.fullScreenPixelScale(image(2992, 1344)))
        assertNotNull(p.fullScreenPixelScale(image(1008, 2244)))
        assertNull(p.fullScreenPixelScale(image(1344, 2000)))
        assertNull(p.calibrate(image(600, 1000)))
        val explicitCrop = assertNotNull(p.calibrate(image(600, 1000), nativePixelCrop = true))
        assertEquals(1.0, explicitCrop.physicalPixelScale)
    }

    @Test
    fun knownLengthUsesPhysicalFactorAndLeavesOtherAxisIntact() {
        val p = ComparisonDevicePresets.find("galaxy-s24-ultra")!!
        val c = assertNotNull(p.calibrate(image(1080, 2340, ImageCalibration(captureScale = .5))))
        val session =
            ComparisonSession(
                "00000000-0000-4000-8000-000000000001",
                image(1080, 2340, c),
                line1 = 0.0,
                line2 = 150.0,
                unit = MeasureUnit.INCH,
            )
        val result = session.calibratedLength(1.0, MeasureUnit.INCH)
        assertEquals(1.0, result.measuredDistance())
        assertEquals(200.0, result.imageA.calibration.ppiX)
        assertEquals(c.ppiY, result.imageA.calibration.ppiY)
        assertNull(result.imageA.calibration.devicePresetId)
    }

    @Test
    fun presetMetadataPersistsAndOldCalibrationNeedsNoMigration() {
        val p = ComparisonDevicePresets.find("galaxy-z-fold7-inner")!!
        val session =
            ComparisonSession(
                "00000000-0000-4000-8000-000000000001",
                image(1968, 2184, assertNotNull(p.calibrate(image(1968, 2184)))),
            )
        val encoded = ComparisonSessionCodec.encode(session)
        assertEquals(session, ComparisonSessionCodec.decode(encoded))
        val legacy =
            encoded.replace(
                ",\"devicePresetId\":\"galaxy-z-fold7-inner\",\"physicalPixelScale\":1.0",
                "",
            )
        val old = ComparisonSessionCodec.decode(legacy)
        assertNull(old.imageA.calibration.devicePresetId)
        assertNull(old.imageA.calibration.physicalPixelScale)
        assertEquals(
            368.0,
            old.imageA.calibration.pixelsPerUnit(MeasureUnit.INCH, GuideAxis.VERTICAL),
        )
    }
}
