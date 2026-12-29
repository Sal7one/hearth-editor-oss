package com.sal7one.heartheditor

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoTimelineGeometryTest {
    @Test
    fun sourceCoordinatesArePhysicalLtrAndZoomKeepsPlayheadAnchored() {
        val fitted = VideoTimelineGeometry(3_000_000, 1_500_000, 320f, 44f, 1f)
        assertEquals(44f, fitted.xAt(0), 0.001f)
        assertEquals(276f, fitted.xAt(3_000_000), 0.001f)
        assertEquals(160f, fitted.xAt(1_500_000), 0f)
        assertTrue(fitted.xAt(510_000) < fitted.xAt(1_730_000))
        for (zoom in listOf(0.5f, 1f, 4f, 32f)) {
            val geometry = fitted.copy(zoom = zoom)
            assertEquals(160f, geometry.xAt(1_500_000), 0f)
            for (time in listOf(0L, 510_000L, 1_730_000L, 3_000_000L)) {
                assertTrue(
                    "Round trip at $time, zoom $zoom",
                    abs(geometry.timeAt(geometry.xAt(time)) - time) <= 1,
                )
            }
        }
        assertTrue(fitted.pan(30f) < fitted.playheadUs)
        assertEquals(0L, fitted.pan(10_000f))
        assertEquals(3_000_000L, fitted.pan(-10_000f))
    }

    @Test
    fun trimBoundsCannotCrossOrOverflowAndKeepExactMicroseconds() {
        assertEquals(0L, constrainedTrimEdge(510_000, 1_730_000, 3_000_000, true, Long.MIN_VALUE))
        assertEquals(
            1_729_999L,
            constrainedTrimEdge(510_000, 1_730_000, 3_000_000, true, Long.MAX_VALUE),
        )
        assertEquals(
            510_001L,
            constrainedTrimEdge(510_000, 1_730_000, 3_000_000, false, Long.MIN_VALUE),
        )
        assertEquals(
            3_000_000L,
            constrainedTrimEdge(510_000, 1_730_000, 3_000_000, false, Long.MAX_VALUE),
        )
        assertEquals(510_001L, constrainedTrimEdge(510_000, 1_730_000, 3_000_000, true, 1))
        assertEquals(1_729_999L, constrainedTrimEdge(510_000, 1_730_000, 3_000_000, false, -1))
    }
}
