package dev.hearth.feature.compare

import kotlin.test.*

class ComparisonMeasurementTest {
    private val a = ComparedImage("a.png", "A", 1080, 1920, "Fixture")
    private val b = ComparedImage("b.png", "B", 1440, 2560, "Fixture")
    private val session = ComparisonSession("00000000-0000-4000-8000-000000000001", a, b)

    @Test
    fun fourDpRemainsFourAcrossPlacementAndViewportWhileMinimumWidthIsNotDpi() {
        val correct =
            session
                .calibrate(CompareSlot.A, ImageCalibration(logicalDpi = 450.0))
                .copy(
                    unit = MeasureUnit.DP,
                    axis = GuideAxis.HORIZONTAL,
                    placementA = ImagePlacement(scale = 2.0),
                    line1 = 100.0,
                    line2 = 122.5,
                )
        assertEquals(4.0, correct.measuredDistance())
        assertEquals(11.25, correct.copy(unit = MeasureUnit.PX).measuredDistance())
        val screen = ComparisonViewport(490.0, 800.0, a.width, a.height, 16.0, -80.0, 45.0)
        val world1 = screen.worldY(screen.screenY(correct.line1))
        val world2 = screen.worldY(screen.screenY(correct.line2))
        assertEquals(
            4.0,
            assertNotNull(correct.copy(line1 = world1, line2 = world2).measuredDistance()),
            1e-8,
        )
        val wrong = correct.calibrate(CompareSlot.A, ImageCalibration(logicalDpi = 384.0))
        assertEquals(4.6875, wrong.measuredDistance())
        val reported =
            correct.copy(placementA = ImagePlacement(), line1 = 0.0, line2 = 91.49 * 384 / 160)
        assertEquals(78.07146666666667, assertNotNull(reported.measuredDistance()), 1e-8)
    }

    @Test
    fun dpUsesCaptureDensityAndResizeFactorInsteadOfViewerZoom() {
        val calibrated =
            session
                .calibrate(CompareSlot.A, ImageCalibration(logicalDpi = 480.0, captureScale = .5))
                .copy(line1 = 10.0, line2 = 82.0, unit = MeasureUnit.DP)
        assertEquals(48.0, calibrated.measuredDistance())
        assertEquals(48.0, calibrated.copy(zoom = 16.0, panX = -500.0).measuredDistance())
        assertEquals(48.0, calibrated.copy(layout = CompareLayout.OVERLAY).measuredDistance())
    }

    @Test
    fun unknownCalibrationNeverProducesInventedDpOrPhysicalSizes() {
        assertEquals(540.0, session.measuredDistance())
        assertNull(session.copy(unit = MeasureUnit.DP).measuredDistance())
        val logicalOnly = session.calibrate(CompareSlot.A, ImageCalibration(logicalDpi = 600.0))
        assertNull(logicalOnly.copy(unit = MeasureUnit.CM).measuredDistance())
        assertNull(logicalOnly.copy(unit = MeasureUnit.INCH).worldToUnit(100.0))
        assertFailsWith<IllegalStateException> { logicalOnly.normalizedB() }
    }

    @Test
    fun imagePlacementAndScaleAreIncludedInCoordinatesAndDistance() {
        val moved =
            session.copy(
                placementB = ImagePlacement(x = 80.0, y = -20.0, scale = .5),
                line1 = 90.0,
                line2 = 140.0,
                measurementSource = CompareSlot.B,
            )
        assertEquals(20.0, moved.worldToUnit(90.0))
        assertEquals(90.0, moved.unitToWorld(20.0))
        assertEquals(100.0, moved.measuredDistance())
        assertEquals(100.0, moved.copy(line1 = 140.0, line2 = 90.0).measuredDistance())
        assertEquals(60.0, moved.copy(axis = GuideAxis.HORIZONTAL).worldToUnit(10.0))
    }

    @Test
    fun normalizationEqualizesDpAndDoesNotOverwritePositionOrOpacity() {
        val calibrated =
            session
                .calibrate(CompareSlot.A, ImageCalibration(logicalDpi = 320.0))
                .calibrate(CompareSlot.B, ImageCalibration(logicalDpi = 640.0))
                .copy(
                    line1 = 0.0,
                    line2 = 96.0,
                    unit = MeasureUnit.DP,
                    placementB = ImagePlacement(10.0, 20.0, opacity = .3),
                )
        val normalized = calibrated.normalizedB()
        assertEquals(.5, normalized.placementB.scale)
        assertEquals(.3, normalized.placementB.opacity)
        assertEquals(10.0, normalized.placementB.x)
        assertEquals(48.0, normalized.measuredDistance(CompareSlot.A))
        assertEquals(48.0, normalized.measuredDistance(CompareSlot.B))
    }

    @Test
    fun physicalCalibrationIsAxisSpecificAndUsesResizedSourcePixels() {
        val calibrated =
            session
                .copy(placementA = ImagePlacement(scale = 2.0), line1 = 20.0, line2 = 220.0)
                .calibrate(
                    CompareSlot.A,
                    ImageCalibration(logicalDpi = 480.0, captureScale = .5, ppiY = 200.0),
                )
                .calibratedLength(2.54, MeasureUnit.CM)
        assertEquals(200.0, calibrated.imageA.calibration.ppiX)
        assertEquals(480.0, calibrated.imageA.calibration.logicalDpi)
        assertEquals(2.54, calibrated.copy(unit = MeasureUnit.CM).measuredDistance())
        assertEquals(1.0, calibrated.copy(unit = MeasureUnit.INCH).measuredDistance())
        assertEquals(
            2.54,
            calibrated.copy(unit = MeasureUnit.CM, axis = GuideAxis.HORIZONTAL).measuredDistance(),
        )
        assertFailsWith<IllegalArgumentException> {
            session.copy(line1 = 0.0, line2 = 0.0).calibratedLength(1.0, MeasureUnit.CM)
        }
    }

    @Test
    fun viewRoundTripAndRulerRemainBoundedWithNegativePanAndHugeSources() {
        val view = ComparisonViewport(320.0, 240.0, 1080, 1920, 4.0, -250.0, 600.0)
        assertEquals(37.0, view.worldX(view.screenX(37.0)), 1e-8)
        assertEquals(-42.0, view.worldY(view.screenY(-42.0)), 1e-8)
        for ((start, end) in listOf(-1000.0 to 1000.0, 1e6 to (1e6 + .01), 0.0 to 1e8)) {
            val ticks = rulerTicks(start, end)
            assertTrue(ticks.size in 1..21)
            assertTrue(ticks.all { it in start..end })
            assertTrue(ticks.zipWithNext().all { (a, b) -> a < b })
        }
        assertEquals("0.0042", compareNumber(2.54 / 600))
    }

    @Test
    fun sessionRoundTripPreservesEveryControlAndRejectsUnknownSchemaAndUnsafeAssets() {
        val changed =
            session
                .copy(
                    layout = CompareLayout.OVERLAY,
                    selected = CompareSlot.A,
                    front = CompareSlot.A,
                    freeMove = true,
                    line1 = -30.0,
                    line2 = 500.0,
                    zoom = 4.0,
                    panX = -300.0,
                    unit = MeasureUnit.DP,
                    placementB = ImagePlacement(10.0, 50.0, .75, .2),
                )
                .calibrate(CompareSlot.B, ImageCalibration(640.0, .5, 400.0, 420.0))
        assertEquals(changed, ComparisonSessionCodec.decode(ComparisonSessionCodec.encode(changed)))
        assertFails {
            ComparisonSessionCodec.decode(
                ComparisonSessionCodec.encode(changed)
                    .replace("\"schemaVersion\":1", "\"schemaVersion\":2")
            )
        }
        assertFails { a.copy(fileName = "../a.png") }
        assertFails { ImagePlacement(scale = Double.NaN) }
        assertFails { ImageCalibration(logicalDpi = 0.0) }
        assertFails { a.copy(width = 100000, height = 100000) }
    }

    @Test
    fun switchingAxesPreservesBothMeasurementsAndSelectingTheSameAxisIsAnIdentity() {
        val vertical = session.copy(line1 = 10.0, line2 = 30.0)
        val horizontal = vertical.withAxis(GuideAxis.HORIZONTAL).copy(line1 = 50.0, line2 = 90.0)
        assertEquals(horizontal, horizontal.withAxis(GuideAxis.HORIZONTAL))
        val returned = horizontal.withAxis(GuideAxis.VERTICAL)
        assertEquals(10.0, returned.line1)
        assertEquals(30.0, returned.line2)
        assertEquals(horizontal, returned.withAxis(GuideAxis.HORIZONTAL))
        assertEquals(
            returned,
            ComparisonSessionCodec.decode(ComparisonSessionCodec.encode(returned)),
        )
    }
}
