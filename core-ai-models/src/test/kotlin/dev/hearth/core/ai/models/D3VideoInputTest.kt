package dev.hearth.core.ai.models

import kotlinx.coroutines.runBlocking
import kotlin.test.*
import org.junit.Test

class D3VideoInputTest {
    @Test fun checkpointSamplingUsesEvenDistributionAndTiesToEven() {
        assertEquals(listOf(0, 20, 39, 59), d3VideoSamplingPlan(60, 30.0, true)?.indices)
        val times = requireNotNull(d3VideoSamplingPlan(60, 30.0, true)).checkpointTemporalPairSeconds()
        assertEquals(1.0 / 3.0, times[0], 1e-12)
        assertEquals(49.0 / 30.0, times[1], 1e-12)
        assertEquals(listOf(0, 20, 40, 59, 79, 99), d3VideoSamplingPlan(100, 30.0, true)?.indices)
        assertEquals(listOf(0), d3VideoSamplingPlan(1, 24.0, true)?.indices)
        assertEquals(listOf(0.0), d3VideoSamplingPlan(1, 24.0, true)?.checkpointTemporalPairSeconds())
        assertEquals(32, d3VideoSamplingPlan(900, 30.0, true)?.indices?.size)
    }

    @Test fun unprovenOrOutOfBoundsSourcesAreRefused() {
        assertNull(d3VideoSamplingPlan(100, 30.0, false))
        assertNull(d3VideoSamplingPlan(0, 30.0, true))
        assertNull(d3VideoSamplingPlan(301_000, 1000.0, true))
        assertNull(d3VideoSamplingPlan(100, Double.NaN, true))
        assertNull(d3VideoSamplingPlan(100, 0.0, true))
    }

    @Test fun sourceIndicesAndTimestampValidationFailBeforeImageDecode() = runBlocking<Unit> {
        val plan = requireNotNull(d3VideoSamplingPlan(1, 24.0, true))
        assertFailsWith<IllegalArgumentException> {
            prepareD3VideoFrames(plan, listOf(D3VideoFrameInput(1, 0, byteArrayOf(1))))
        }
        assertFailsWith<IllegalArgumentException> {
            prepareD3VideoFrames(plan, listOf(D3VideoFrameInput(0, -1, byteArrayOf(1))))
        }
        assertFailsWith<IllegalArgumentException> {
            prepareD3VideoFrames(plan, listOf(D3VideoFrameInput(0, 100_000, byteArrayOf(1))))
        }
        assertFailsWith<IllegalArgumentException> { prepareD3VideoFrames(plan, emptyList()) }
        assertFailsWith<UnsupportedOperationException> { requireD3VideoRuntime() }
    }

    @Test fun preparedVideoDoesNotRetainMutableFrameAliases() {
        val bytes = byteArrayOf(1, 2, 3)
        val sourceFrames = mutableListOf(D3PreparedVideoFrame(0, 0, bytes))
        val video = D3PreparedVideo(1, 24.0, 32, 128, sourceFrames)
        bytes.fill(0)
        sourceFrames.clear()
        assertContentEquals(byteArrayOf(1, 2, 3), video.encodedFrame(0))
        val consumerCopy = video.encodedFrame(0)
        consumerCopy.fill(0)
        assertContentEquals(byteArrayOf(1, 2, 3), video.encodedFrame(0))
    }
}
