package com.sal7one.heartheditor

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CraftPlaybackTest {
    private val second = 254_016_000_000L
    private val frame = second / 30

    @Test fun replayBudgetKeepsRecentPicturesAndNeverUpscales() {
        val frames = PlaybackFrames<String>(10L)
        frames.put(10, 256, "first", 4)
        frames.put(20, 480, "second", 4)
        assertNull(frames.get(10, 360))
        assertEquals("first", frames.get(10, 256))
        frames.put(30, 360, "third", 4)
        assertNull(frames.get(20, 256))
        frames.put(10, 480, "upgrade", 6)
        frames.put(10, 256, "lower", 3)
        assertEquals("upgrade", frames.get(10, 480))
        assertEquals("third", frames.get(30, 256))
        frames.put(40, 960, "large", 8)
        frames.put(50, 480, "oversize", 11)
        assertNull(frames.get(40, 256))
        assertNull(frames.get(50, 256))
        assertEquals("upgrade", frames.get(10, 360))
    }

    @Test fun mixerPrimesInOneNativeCallWithoutCrossingTheTailOrBridgeLimit() {
        assertEquals(14_400, playbackMixFrames(144_000, 48_000, 19_200))
        assertEquals(8_192, playbackMixFrames(144_000, 48_000, 8_192))
        assertEquals(4_800, playbackMixFrames(144_000, 48_000, 512))
        assertEquals(1_599, playbackMixFrames(1_599, 48_000, 19_200))
        assertEquals(0, playbackMixFrames(0, 48_000, 19_200))
        assertEquals(48_000, playbackMixFrames(Long.MAX_VALUE, 192_000, 76_800))
    }

    @Test fun renderTimeComesOutOfFrameBudgetAndSlowFramesCatchUpToAudio() = runBlocking {
        var ms = 0L
        val frames = mutableListOf<Long>()
        val delivered = mutableListOf<Long>()
        playCraftFrames(
            second, second + 5 * frame, 48_000, frame,
            playbackHead = { (ms * 48).toInt() },
            writeMix = { _, _ -> },
            render = {
                frames += it
                ms += if (it == second + frame) 115 else 15
                it
            },
            present = { tick, picture ->
                assertEquals(tick, picture)
                delivered += ms
            },
            nanoTime = { ms * 1_000_000 },
            waitMillis = { ms += it },
        )
        assertEquals(listOf(0, 1, 3, 4).map { second + it * frame }, frames)
        // Frame one starts while frame zero is on screen. A 115ms decode misses frame two.
        // The overdue frame three starts immediately, without a gratuitous sleep.
        assertEquals(listOf(15L, 130L, 145L, 160L), delivered)
        assertTrue(ms in 166L..168L)
    }

    @Test fun aStationaryHeadNeverRendersTheSameFrameTwiceOrPlaysPastTheEnd() = runBlocking {
        val heads = listOf(0, 0, 600, 1550, 1600, 1700, 3200).iterator()
        val frames = mutableListOf<Long>()
        playCraftFrames(
            0, frame * 2, 48_000, frame, heads::next, { _, _ -> },
            { frames += it }, waitMillis = {},
        )
        assertEquals(listOf(0L, frame), frames)
    }

    @Test fun unalignedPlaybackStartAndUnknownFrameRateDoNotJumpBackwards() = runBlocking {
        for (grid in listOf(frame, null)) {
            val heads = listOf(0, 800, 800, 2400).iterator()
            val frames = mutableListOf<Long>()
            playCraftFrames(
                frame / 2, frame * 2, 48_000, grid, heads::next, { _, _ -> },
                { frames += it }, waitMillis = {},
            )
            assertEquals(listOf(frame / 2, frame), frames)
        }
    }

    @Test fun sourceRateCanExceedThirtyFramesPerSecond() = runBlocking {
        var ms = 0L
        val grid = second / 60
        val frames = mutableListOf<Long>()
        playCraftFrames(
            0, second, 48_000, grid, { (ms * 48).toInt() }, { _, _ -> },
            render = { frames += it; ms += 4 }, nanoTime = { ms * 1_000_000 },
            waitMillis = { ms += it },
        )
        assertEquals((0L until 60L).map { it * grid }, frames)
        assertEquals(1000L, ms)
    }

    @Test fun unsignedPlaybackHeadWrapDoesNotRewindTheVideo() = runBlocking {
        val rate = 96_000
        val wrap = 1L shl 32
        val duration = ((wrap + rate).toDouble() / rate * second).toLong()
        val heads = listOf(0, -1, 0, 48_000, rate).iterator()
        val frames = mutableListOf<Long>()
        playCraftFrames(
            0, duration, rate, frame, heads::next, { _, _ -> },
            { frames += it }, waitMillis = {},
        )
        assertTrue(frames.zipWithNext().all { (a, b) -> a < b })
        assertTrue(frames.last() > duration - second)
    }

    @Test fun unresponsiveAudioHeadFailsInsteadOfRenderingForever() = runBlocking {
        var elapsed = 0L
        var renders = 0
        val failure = runCatching {
            playCraftFrames(
                0, frame, 48_000, frame, { 0 }, { _, _ -> }, { renders++ },
                nanoTime = { elapsed }, waitMillis = { elapsed += it * 1_000_000 },
                stopAfterBuffer = { fail("A stationary clock must not signal EOS") },
            )
        }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertEquals(1, renders)
    }

    @Test fun pauseCannotReleaseAudioBeforeTheLastWriterFinishes() = runBlocking {
        val running = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val playback = launch {
            try {
                playCraftFrames(
                    second, second * 2, 48_000, frame, { 0 },
                    writeMix = { first, limit ->
                        assertEquals(48_000L, first)
                        assertEquals(96_000L, limit)
                        running.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            withContext(NonCancellable) { yield(); events += "writer exited" }
                        }
                    },
                    render = {},
                )
            } finally {
                events += "release"
            }
        }
        running.await()
        playback.cancelAndJoin()
        assertEquals(listOf("writer exited", "release"), events)
    }

    @Test fun playbackResolutionDropsOnlyForPersistentPressureAndRecoversGradually() {
        val quality = PlaybackRenderSize(frame)
        assertEquals(480, quality.side)
        repeat(6) { quality.record(10_000_000) }
        assertEquals(640, quality.side)
        repeat(6) { quality.record(10_000_000) }
        assertEquals(960, quality.side)
        repeat(2) { quality.record(44_000_000) }
        quality.record(10_000_000)
        assertEquals(960, quality.side)
        repeat(3) { quality.record(38_000_000) }
        assertEquals(640, quality.side)
        repeat(40) { quality.record(50_000_000) }
        assertEquals(256, quality.side)
        repeat(23) { quality.record(10_000_000) }
        assertEquals(256, quality.side)
        quality.record(10_000_000)
        assertEquals(360, quality.side)
        repeat(90) { quality.record(10_000_000) }
        assertEquals(960, quality.side)
    }

    @Test fun resolutionFollowsSequenceRateAndResetsForEachPlay() {
        for (grid in listOf(frame, null, 0L, second + 1L, second / 60)) {
            val quality = PlaybackRenderSize(grid)
            repeat(3) { quality.record(21_000_000) }
            assertEquals(if (grid == second / 60) 360 else 480, quality.side)
        }
    }

    @Test fun aBusyUiReceivesOnlyTheMostRecentWaitingFrame() = runBlocking {
        val received = mutableListOf<Pair<Long, Int>>()
        val dispatcher = coroutineContext[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher
        withPlaybackDisplay<Int>(dispatcher, { time, bitmap -> received += time to bitmap }, {}) { present ->
            // Main can't run until the producer yields.
            repeat(60) { present(it * frame, it) }
        }
        assertEquals(listOf(59 * frame to 59), received)
    }

    @Test fun stoppingDuringDecodeSignalsCancellationBeforeDisposal() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val playback = launch {
            try {
                withPlaybackDisplay<Int>(Dispatchers.Unconfined, { _, _ -> fail() }, { events += "cancel" }) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            } finally {
                events += "dispose"
            }
        }
        started.await()
        playback.cancelAndJoin()
        assertEquals(listOf("cancel", "dispose"), events)
    }

    @Test fun playFromReopenedEndRestartsButExplicitSeekHonorsFinalFrame() {
        assertEquals(0L, playbackStartTick(89 * frame, 90 * frame, frame, false, false))
        assertEquals(89 * frame, playbackStartTick(89 * frame, 90 * frame, frame, false, true))
        assertEquals(88 * frame, playbackStartTick(88 * frame, 90 * frame, frame, false, false))
        assertEquals(0L, playbackStartTick(89 * frame, 90 * frame, null, true, false))
    }

    @Test fun primingFitsShortTailsAndSmallAudioTracks() {
        assertEquals(1, playbackPrimeFrames(1, 48_000, 19200))
        assertEquals(1600, playbackPrimeFrames(1600, 48_000, 19200))
        assertEquals(8192, playbackPrimeFrames(96000, 48_000, 8192))
        assertEquals(14400, playbackPrimeFrames(Long.MAX_VALUE, 48_000, 19200))
    }

    @Test fun streamingThresholdFitsShortTailsAndLimitsNativeMixBlockSize() {
        assertEquals(1, playbackStartFrames(1, 48_000))
        assertEquals(1_600, playbackStartFrames(1_600, 48_000))
        assertEquals(4_800, playbackStartFrames(Long.MAX_VALUE, 48_000))
        assertEquals(48_000, playbackStartFrames(Long.MAX_VALUE, 768_000))
    }

    @Test fun backwardsAudioHeadJitterCannotEndPlaybackOrRewindPicture() = runBlocking {
        val heads = listOf(0, 1600, 1599, 1640, 3200, 4800).iterator()
        val frames = mutableListOf<Long>()
        val waits = mutableListOf<Long>()
        val shown = mutableListOf<Long>()
        playCraftFrames(
            0, 3 * frame, 48_000, frame, heads::next, { _, _ -> },
            { frames += it }, nanoTime = { 0 }, waitMillis = { waits += it },
            present = { tick, _ -> shown += tick },
        )
        assertEquals(listOf(0L, frame, 2 * frame), frames)
        assertEquals(frames, shown)
        assertTrue(waits.isNotEmpty() && waits.all { it <= 5L })
    }

    @Test fun playingATwoMillisecondTailDoesNotWaitAWholeFrame() = runBlocking {
        val heads = listOf(0, 96).iterator()
        val waits = mutableListOf<Long>()
        playCraftFrames(
            0, second / 500, 48_000, frame, heads::next, { _, _ -> },
            {}, nanoTime = { 0 }, waitMillis = { waits += it },
        )
        assertEquals(listOf(2L), waits)
    }

    @Test fun exactFrameCutsKeepTheirFirstSampleAndFrameEvenOnLongerRuns() = runBlocking {
        val grid = second / 60
        val start = 69 * grid
        val end = start + 124 * grid
        val frames = mutableListOf<Long>()
        val heads = listOf(0, 123 * 800, 124 * 800).iterator()
        playCraftFrames(
            start, end, 48_000, grid, heads::next,
            writeMix = { first, limit ->
                assertEquals(69 * 800L, first)
                assertEquals(193 * 800L, limit)
            },
            render = { frames += it }, waitMillis = {},
        )
        assertEquals(listOf(start, end - grid), frames)
    }

    @Test fun nativeSizeCapAndTwoSevereRendersSkipRedundantPlaybackLevels() {
        val quality = PlaybackRenderSize(frame)
        repeat(12) { quality.record(10_000_000) }
        quality.record(150_000_000, 640)
        assertEquals(640, quality.side)
        quality.record(105_000_000, 640)
        assertEquals(360, quality.side)
        repeat(2) { quality.record(90_000_000, 360) }
        assertEquals(256, quality.side)
        assertTrue(quality.timing().contains("960->640 frames=1 avgMs=150"))
        assertTrue(quality.timing().contains("360->360 frames=2 avgMs=90"))
        repeat(150) { quality.record(8_000_000) }
        assertEquals(640, quality.side)
    }

    @Test fun oneColdRenderDoesNotReduceNativeResolution() {
        val quality = PlaybackRenderSize(frame)
        quality.record(130_000_000)
        quality.record(10_000_000)
        assertEquals(480, quality.side)
        quality.record(80_000_000)
        quality.record(80_000_000)
        assertEquals(256, quality.side)
    }

    @Test fun aBursty20msHeadAndVariableDecodeDeliverAll90FramesWithoutLeadingAudio() = runBlocking {
        var ms = 0L
        val starts = mutableListOf<Long>()
        val shown = mutableListOf<Long>()
        val times = mutableListOf<Long>()
        fun headMs() = ms / 20 * 20
        playCraftFrames(
            0, 3 * second, 48_000, frame,
            playbackHead = { (headMs() * 48).toInt() },
            writeMix = { _, _ -> },
            render = { tick ->
                starts += ms
                assertTrue(starts.size - shown.size <= 1)
                ms += if (starts.size % 5 == 0) 31 else 19
                tick
            },
            nanoTime = { ms * 1_000_000 }, waitMillis = { ms += it },
            present = { tick, value ->
                assertEquals(tick, value)
                assertTrue(tick <= headMs() * (second / 1000))
                shown += tick
                times += ms
            },
        )
        assertEquals((0L until 90).map { it * frame }, shown)
        assertEquals(90, starts.size)
        assertTrue(starts[2] < 2 * 1000 / 30)
        // Even with a 31 ms render, publish within one device clock update of the target.
        times.forEachIndexed { index, time ->
            assertTrue(time - index * 1000L / 30 in 0L..20L)
        }
        assertTrue(times.zipWithNext().all { (a, b) -> b > a && b - a <= 50 })
        assertTrue(ms in 3000L..3019L)
    }

    @Test fun aPreparedFrameWaitsForTheAudioClockAndIsDiscardedOnPause() = runBlocking {
        var ms = 0L
        val rendered = mutableListOf<Long>()
        val shown = mutableListOf<Long>()
        val playback = launch {
            playCraftFrames(
                0, second, 48_000, frame, { 480 }, { _, _ -> },
                render = { rendered += it },
                nanoTime = { ms * 1_000_000 }, waitMillis = { ms += it; yield() },
                present = { time, _ -> shown += time },
                stopAfterBuffer = { fail("A paused stream must not drain") },
            )
        }
        while (ms < 80 && playback.isActive) yield()
        assertTrue(playback.isActive)
        playback.cancelAndJoin()
        assertEquals(listOf(0L, frame), rendered)
        assertEquals(listOf(0L), shown)
    }

    @Test fun eosDrainsExactlyOnceOnTheFinalFrameWithoutReadingTheResetHead() = runBlocking {
        var ms = 0L
        var stoppedAt = -1L
        val shown = mutableListOf<Long>()
        playCraftFrames(
            0, second, 48_000, frame,
            playbackHead = {
                assertEquals(-1L, stoppedAt)
                (ms * 48).toInt()
            },
            writeMix = { first, limit -> assertEquals(48_000L, limit - first) },
            render = { ms += 10 },
            nanoTime = { ms * 1_000_000 }, waitMillis = { ms += it },
            present = { time, _ -> shown += time },
            stopAfterBuffer = {
                assertEquals(-1L, stoppedAt)
                assertEquals(29 * frame, shown.last())
                stoppedAt = ms
            },
        )
        assertEquals(30, shown.size)
        assertTrue(stoppedAt in 967L..971L)
        assertEquals(1000L, ms)
    }

    @Test fun eosCannotInterruptTheWriter() = runBlocking {
        var ms = 0L
        val events = mutableListOf<String>()
        val writable = CompletableDeferred<Unit>()
        playCraftFrames(
            0, 3 * frame, 48_000, frame,
            playbackHead = { (ms * 48).toInt() },
            writeMix = { _, _ -> writable.await(); events += "written" },
            render = {},
            nanoTime = { ms * 1_000_000 },
            waitMillis = {
                ms += it
                if (ms >= 75) writable.complete(Unit)
                yield()
            },
            stopAfterBuffer = { events += "drain" },
        )
        assertEquals(listOf("written", "drain"), events)
        assertEquals(100L, ms)
    }
}
