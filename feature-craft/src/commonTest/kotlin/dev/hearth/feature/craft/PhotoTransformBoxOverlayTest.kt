package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoTransformBoxOverlayTest {

    private fun assertOffsetNear(expected: Offset, actual: Offset, tol: Float = 1e-3f) {
        assertTrue(
            abs(expected.x - actual.x) <= tol && abs(expected.y - actual.y) <= tol,
            "Expected $expected (±$tol), got $actual",
        )
    }

    @Test
    fun `snapLayerTranslation snaps inside threshold and leaves outside values intact`() {
        val bothIn = snapLayerTranslation(rawDx = 5, rawDy = -8, thresholdPx = 8, snapEnabled = true)
        assertEquals(LayerSnapResult(dx = 0, dy = 0, snappedX = true, snappedY = true), bothIn)

        val bothOut = snapLayerTranslation(rawDx = 9, rawDy = -9, thresholdPx = 8, snapEnabled = true)
        assertEquals(LayerSnapResult(dx = 9, dy = -9, snappedX = false, snappedY = false), bothOut)

        val xOnly = snapLayerTranslation(rawDx = -4, rawDy = 30, thresholdPx = 8, snapEnabled = true)
        assertEquals(LayerSnapResult(dx = 0, dy = 30, snappedX = true, snappedY = false), xOnly)

        val yOnly = snapLayerTranslation(rawDx = -24, rawDy = 0, thresholdPx = 8, snapEnabled = true)
        assertEquals(LayerSnapResult(dx = -24, dy = 0, snappedX = false, snappedY = true), yOnly)

        val extreme = snapLayerTranslation(rawDx = Int.MIN_VALUE, rawDy = Int.MAX_VALUE, thresholdPx = 8, snapEnabled = true)
        assertEquals(LayerSnapResult(dx = Int.MIN_VALUE, dy = Int.MAX_VALUE, snappedX = false, snappedY = false), extreme)
    }

    @Test
    fun `snapLayerTranslation respects snapEnabled false`() {
        val disabledNear = snapLayerTranslation(rawDx = 3, rawDy = -2, thresholdPx = 8, snapEnabled = false)
        assertEquals(LayerSnapResult(dx = 3, dy = -2, snappedX = false, snappedY = false), disabledNear)

        val disabledZero = snapLayerTranslation(rawDx = 0, rawDy = 0, thresholdPx = 8, snapEnabled = false)
        assertEquals(LayerSnapResult(dx = 0, dy = 0, snappedX = false, snappedY = false), disabledZero)
    }

    @Test
    fun `snapFreeTransform snaps cardinal and diagonal angles within threshold`() {
        val cases = listOf(
            2.5 to 0.0,
            -3.5 to 0.0,
            43.0 to 45.0,
            48.5 to 45.0,
            88.0 to 90.0,
            92.5 to 90.0,
            -91.8 to -90.0,
            -46.2 to -45.0,
            133.0 to 135.0,
            -137.0 to -135.0,
            177.0 to 180.0,
            -177.5 to -180.0,
        )
        for ((inputAngle, expectedAngle) in cases) {
            val res = snapFreeTransform(
                PhotoFreeTransformValues(scaleX = 125.0, scaleY = 125.0, rotate = inputAngle, dx = 40, dy = -40),
            )
            assertEquals(expectedAngle, res.values.rotate, "angle=$inputAngle")
            assertTrue(res.snappedAngle, "angle=$inputAngle should snap")
            assertFalse(res.snappedScale)
            assertFalse(res.snappedCenterX)
            assertFalse(res.snappedCenterY)
        }

        val unsnapped = snapFreeTransform(
            PhotoFreeTransformValues(scaleX = 125.0, scaleY = 125.0, rotate = 22.0, dx = 40, dy = -40),
        )
        assertEquals(22.0, unsnapped.values.rotate)
        assertFalse(unsnapped.snappedAngle)
    }

    @Test
    fun `snapFreeTransform snaps scale milestones 50 100 150 200 and center translation`() {
        val scaleCases = listOf(
            52.0 to 50.0,
            47.5 to 50.0,
            102.5 to 100.0,
            97.0 to 100.0,
            148.0 to 150.0,
            152.8 to 150.0,
            197.5 to 200.0,
            202.0 to 200.0,
        )
        for ((inputScale, expectedScale) in scaleCases) {
            val res = snapFreeTransform(
                PhotoFreeTransformValues(scaleX = inputScale, scaleY = inputScale, rotate = 17.0, dx = 35, dy = -25),
            )
            assertEquals(expectedScale, res.values.scaleX, "scale=$inputScale")
            assertEquals(expectedScale, res.values.scaleY, "scale=$inputScale")
            assertTrue(res.snappedScale, "scale=$inputScale should snap")
            assertFalse(res.snappedAngle)
        }

        val nonUniform = snapFreeTransform(
            PhotoFreeTransformValues(scaleX = 101.5, scaleY = 132.0, rotate = 14.0, dx = 5, dy = -20),
        )
        assertEquals(100.0, nonUniform.values.scaleX)
        assertEquals(132.0, nonUniform.values.scaleY)
        assertTrue(nonUniform.snappedScale)
        assertEquals(0, nonUniform.values.dx)
        assertEquals(-20, nonUniform.values.dy)
        assertTrue(nonUniform.snappedCenterX)
        assertFalse(nonUniform.snappedCenterY)

        val bothCenter = snapFreeTransform(
            PhotoFreeTransformValues(scaleX = 125.0, scaleY = 125.0, rotate = 15.0, dx = -7, dy = 6),
        )
        assertEquals(0, bothCenter.values.dx)
        assertEquals(0, bothCenter.values.dy)
        assertTrue(bothCenter.snappedCenterX)
        assertTrue(bothCenter.snappedCenterY)
        assertFalse(bothCenter.snappedScale)
        assertFalse(bothCenter.snappedAngle)
    }

    @Test
    fun `snapFreeTransform disabled leaves all values unsnapped`() {
        val raw = PhotoFreeTransformValues(scaleX = 101.0, scaleY = 99.0, rotate = 1.5, dx = 3, dy = -4)
        val res = snapFreeTransform(raw, snapEnabled = false)
        assertEquals(raw, res.values)
        assertFalse(res.snappedScale)
        assertFalse(res.snappedAngle)
        assertFalse(res.snappedCenterX)
        assertFalse(res.snappedCenterY)
    }

    @Test
    fun `computeTransformBoxCorners handles identity 90 degree rotation and 200 percent scale`() {
        val center = Offset(100f, 100f)

        val identity = computeTransformBoxCorners(center, halfW = 40f, halfH = 20f, scaleX = 1f, scaleY = 1f, rotateDeg = 0f)
        assertEquals(4, identity.size)
        assertOffsetNear(Offset(60f, 80f), identity[0])   // TOP_LEFT
        assertOffsetNear(Offset(140f, 80f), identity[1])  // TOP_RIGHT
        assertOffsetNear(Offset(140f, 120f), identity[2]) // BOTTOM_RIGHT
        assertOffsetNear(Offset(60f, 120f), identity[3])  // BOTTOM_LEFT
        assertOffsetNear(Offset(100f, 48f), computeRotateHandlePosition(identity, stemLengthPx = 32f))

        val rot90 = computeTransformBoxCorners(center, halfW = 40f, halfH = 20f, scaleX = 1f, scaleY = 1f, rotateDeg = 90f)
        assertOffsetNear(Offset(120f, 60f), rot90[0])   // TOP_LEFT rotated 90° CW
        assertOffsetNear(Offset(120f, 140f), rot90[1])  // TOP_RIGHT rotated 90° CW
        assertOffsetNear(Offset(80f, 140f), rot90[2])   // BOTTOM_RIGHT rotated 90° CW
        assertOffsetNear(Offset(80f, 60f), rot90[3])    // BOTTOM_LEFT rotated 90° CW
        assertOffsetNear(Offset(152f, 100f), computeRotateHandlePosition(rot90, stemLengthPx = 32f))

        val scaled200 = computeTransformBoxCorners(center, halfW = 40f, halfH = 20f, scaleX = 2f, scaleY = 2f, rotateDeg = 0f)
        assertOffsetNear(Offset(20f, 60f), scaled200[0])
        assertOffsetNear(Offset(180f, 60f), scaled200[1])
        assertOffsetNear(Offset(180f, 140f), scaled200[2])
        assertOffsetNear(Offset(20f, 140f), scaled200[3])
    }

    @Test
    fun `hitTestTransformHandle identifies corners rotate knob interior body and outside`() {
        val corners = computeTransformBoxCorners(
            center = Offset(200f, 200f),
            halfW = 80f,
            halfH = 60f,
            scaleX = 1f,
            scaleY = 1f,
            rotateDeg = 0f,
        )
        val rotateHandle = computeRotateHandlePosition(corners, stemLengthPx = 36f)
        val hitRadius = 20f

        assertEquals(TransformHandle.TOP_LEFT, hitTestTransformHandle(corners[0] + Offset(4f, -3f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.TOP_RIGHT, hitTestTransformHandle(corners[1] + Offset(-5f, 5f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.BOTTOM_RIGHT, hitTestTransformHandle(corners[2] + Offset(2f, 8f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.BOTTOM_LEFT, hitTestTransformHandle(corners[3] + Offset(-6f, -2f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.ROTATE, hitTestTransformHandle(rotateHandle + Offset(3f, -4f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.BODY, hitTestTransformHandle(Offset(200f, 200f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.BODY, hitTestTransformHandle(Offset(240f, 175f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.NONE, hitTestTransformHandle(Offset(40f, 40f), corners, rotateHandle, hitRadius))
        assertEquals(TransformHandle.NONE, hitTestTransformHandle(Offset(350f, 200f), corners, rotateHandle, hitRadius))

        // Rotated 45° diamond: interior vs exterior points
        val rotated = computeTransformBoxCorners(
            center = Offset(200f, 200f),
            halfW = 60f,
            halfH = 60f,
            scaleX = 1f,
            scaleY = 1f,
            rotateDeg = 45f,
        )
        val rotatedKnob = computeRotateHandlePosition(rotated, stemLengthPx = 36f)
        assertEquals(TransformHandle.BODY, hitTestTransformHandle(Offset(200f, 200f), rotated, rotatedKnob, hitRadius))
        assertEquals(TransformHandle.ROTATE, hitTestTransformHandle(rotatedKnob, rotated, rotatedKnob, hitRadius))
        // Point (140, 140) is inside the unrotated AABB of the diamond (and away from the top-right rotate knob),
        // but outside the 45°-rotated square itself.
        assertEquals(TransformHandle.NONE, hitTestTransformHandle(Offset(140f, 140f), rotated, rotatedKnob, hitRadius))

        // Invalid inputs fail safely to NONE
        assertEquals(TransformHandle.NONE, hitTestTransformHandle(Offset.Zero, emptyList(), Offset.Zero, hitRadius))
        assertEquals(TransformHandle.NONE, hitTestTransformHandle(Offset(Float.NaN, 200f), corners, rotateHandle, hitRadius))
    }

    @Test
    fun `corner snapping preserves nonuniform aspect and other transform fields`() {
        val start = PhotoFreeTransformValues(80.0, 60.0, 21.0, -10, 32)
        val (scaled, snapped) = scaleTransformCorner(start, 1.23, true)
        assertTrue(snapped)
        assertEquals(start.copy(scaleX = 100.0, scaleY = 75.0), scaled)
        assertEquals(start.copy(scaleX = 98.4, scaleY = 73.8) to false, scaleTransformCorner(start, 1.23, false))
    }

    @Test
    fun `corner drag respects full numeric range and rejects a snap past its limit`() {
        val wide = PhotoFreeTransformValues(499.0, 49.0)
        assertEquals(wide to false, scaleTransformCorner(wide, 1.0, true))
        assertEquals(500.0, scaleTransformCorner(wide, 2.0, true).first.scaleX)
        assertEquals(5.0, scaleTransformCorner(wide, 0.0, true).first.scaleY)
        assertEquals(wide to false, scaleTransformCorner(wide, Double.NaN, true))
    }

    @Test
    fun `oversized transform corners stay reachable and match hit testing`() {
        val corners = computeTransformBoxCorners(Offset(100f, 75f), 100f, 75f, 2f, 2f, 0f)
        val grips = corners.map { clampHandleIntoViewport(it, IntSize(200, 150), 18f) }
        assertOffsetNear(Offset(18f, 18f), grips.first())
        assertEquals(TransformHandle.BOTTOM_RIGHT, hitTestTransformHandle(
            Offset(182f, 132f), grips, Offset(100f, 18f), 28f,
        ))
        assertOffsetNear(Offset(10f, 8f), clampHandleIntoViewport(corners.first(), IntSize(20, 16), 18f))
    }

    @Test fun oversizedRotatedLayerKeepsRotationSeparateFromScale() {
        val pivot = Offset(200f, 200f)
        val size = IntSize(400, 400)
        val corners = computeTransformBoxCorners(pivot, 200f, 200f, 5f, 5f, 30f)
        val handles = corners.map { clampHandleIntoViewport(it, size, 18f, pivot) }
        val knob = clampHandleIntoViewport(computeRotateHandlePosition(corners, 28f), size, 18f, pivot)
        assertTrue(handles.all { (it - knob).getDistance() > 44f })
        assertEquals(TransformHandle.TOP_RIGHT, hitTestTransformHandle(handles[1], handles, knob, 22f, corners))
    }
}
