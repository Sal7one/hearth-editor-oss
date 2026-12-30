package dev.hearth.feature.craft

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CraftTimelineLayoutTest {
    @Test
    fun lanesShareTheViewportAndPreserveOneWholeLaneInShortWindows() {
        assertEquals(88, timelineLaneHeightPx(200, 1, 48, 88))
        assertEquals(75, timelineLaneHeightPx(151, 2, 48, 88))
        assertEquals(50, timelineLaneHeightPx(151, 3, 48, 88))
        assertEquals(48, timelineLaneHeightPx(151, 4, 48, 88))
        assertEquals(38, timelineLaneHeightPx(38, 4, 48, 88))
    }

    @Test
    fun selectionScrollAndStripRequestsShareTheSameResizedRows() {
        val rows = List(5) { listOf(CraftClip("$it", "clip", "V$it", 0, 100)) }
        val lane = timelineLaneHeightPx(132, rows.size, 48, 88)
        val top = timelineTrackScroll(4, 0, lane, 132)
        assertEquals(108, top)
        assertEquals(listOf("2", "3", "4"), timelineStripTargets(rows, 100, 0, 100, top, top + 132, lane, 0))
        assertEquals(top, timelineTrackScroll(3, top, lane, 132))
        assertEquals(48, timelineTrackScroll(1, top, lane, 132))
        assertEquals(152, timelineTrackScroll(4, top, 38, 38))
        assertEquals(top, timelineTrackScroll(-1, top, lane, 132))
    }

    private data class Tile(val sample: Int, val x: Int, val y: Int, val width: Int, val height: Int)

    private val full = CraftTimelineInterval(0.0, 1.0)

    private fun tiles(
        width: Int, height: Int, frameWidth: Int = 112, frameHeight: Int = 63,
        clip: CraftTimelineInterval = full, window: CraftTimelineInterval = full,
    ): List<Tile> = buildList {
        timelineVideoFrames(width, height, frameWidth, frameHeight, clip, window) { sample, x, y, w, h ->
            add(Tile(sample, x, y, w, h))
        }
    }

    @Test
    fun narrowAndWideClipsUseOnlyWholeNativeFramesInTimeOrder() {
        assertEquals(listOf(Tile(0, 0, 23, 32, 18)), tiles(32, 64))
        assertEquals(listOf(0, 2), tiles(224, 63).map { it.sample })
        assertEquals(listOf(0, 1, 2), tiles(336, 63).map { it.sample })
        for ((w, h) in listOf(112 to 63, 63 to 112, 112 to 112)) {
            val frames = tiles(65_534, 80, w, h)
            assertEquals(listOf(0, 1, 2), frames.map { it.sample }.distinct())
            assertTrue(frames.zipWithNext().all { (a, b) -> a.x + a.width <= b.x })
            assertTrue(frames.all {
                it.x >= 0 && it.x + it.width <= 65_534 && it.y >= 0 && it.y + it.height <= 80 &&
                    it.height >= 78 && abs(it.width - it.height * w.toDouble() / h) <= 1.0
            })
        }
    }

    @Test
    fun zoomedWindowsDrawOnlyNearbyTilesAtStableClipRelativePositions() {
        val clip = CraftTimelineInterval(.25, .75)
        val all = tiles(32_000, 63, clip = clip)
        val visible = tiles(32_000, 63, clip = clip, window = CraftTimelineInterval(.49, .51))
        assertTrue(visible.size in 1..16)
        assertTrue(visible.all { it.sample == 1 && it in all })
        assertTrue(visible.first().x <= 15_360 && visible.last().x + visible.last().width >= 16_640)
        assertTrue(tiles(32_000, 63, clip = clip, window = CraftTimelineInterval(.75, 1.0)).isEmpty())
    }
}
