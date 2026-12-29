package dev.hearth.feature.craft

import kotlin.test.*

class CraftTimelineTouchTest {
    private val frame = 8_475_667_200L // 30000/1001 fps
    private val trim = CraftVideoTrimContext("7", "8", "V1", 10 * frame, 60 * frame, frame)

    @Test
    fun fastReleaseSeeksEvenBetweenDecoderRequestsWithoutRepeatingAFrame() {
        val tap = TimelineScrub(10)
        assertFalse(tap.needsSeek(frame, 10, released = false))
        assertTrue(tap.needsSeek(2 * frame, 32, released = true))
        val drag = TimelineScrub(0)
        assertTrue(drag.needsSeek(0, 60, released = false))
        assertFalse(drag.needsSeek(frame, 80, released = false))
        assertTrue(drag.needsSeek(2 * frame, 90, released = true))
        val hold = TimelineScrub(0)
        assertTrue(hold.needsSeek(frame, 70, released = false))
        assertFalse(hold.needsSeek(frame, 145, released = true))
    }

    @Test
    fun dragLetsSlowFramesFinishButAlwaysDispatchesTheLastChangedPosition() {
        val drag = TimelineScrub(0)
        assertTrue(drag.needsSeek(frame, 60, released = false))
        assertFalse(drag.needsSeek(frame * 2, 120, released = false, previewBusy = true))
        assertFalse(drag.needsSeek(frame * 3, 180, released = false, previewBusy = true))
        assertTrue(drag.needsSeek(frame * 4, 182, released = false, previewBusy = false))
        assertTrue(drag.needsSeek(frame * 5, 183, released = true, previewBusy = true))
        assertFalse(drag.needsSeek(frame * 5, 184, released = true, previewBusy = true))
        assertTrue(TimelineScrub(0).needsSeek(0, 1, released = true, previewBusy = true))
    }

    @Test
    fun zoomLimitAccommodatesMobileAndWideViewports() {
        assertEquals(1, timelineZoomLimit(0))
        assertEquals(32, timelineZoomLimit(1080))
        assertEquals(16, timelineZoomLimit(2560))
        assertEquals(8, timelineZoomLimit(4096))
        for (width in listOf(100, 1200, 2047, 2048, 5000, 65534)) {
            val limit = timelineZoomLimit(width)
            assertTrue(limit * width <= 65534)
            assertTrue(timelineZoomLevels.contains(limit))
            assertTrue(limit == timelineZoomLevels.last() || limit * width * 2 > 65534)
        }
    }

    @Test
    fun virtualizedZoomKeepsCurrentAndAdjacentContentWithoutShufflingAtEveryPixel() {
        val all = CraftTimelineInterval(0.0, 1.0)
        assertEquals(all, timelineRenderWindow(100, 100, 0))
        assertEquals(all, timelineRenderWindow(100, 0, 0))
        val middle = timelineRenderWindow(3200, 100, 800)
        assertEquals(CraftTimelineInterval(7.0 / 32, 11.0 / 32), middle)
        assertEquals(middle, timelineRenderWindow(3200, 100, 899))
        assertEquals(0.0, timelineRenderWindow(3200, 100, -10).start)
        assertEquals(1.0, timelineRenderWindow(3200, 100, 3200).end)
        for (offset in 0..2081) {
            val window = timelineRenderWindow(2318, 237, offset)
            assertTrue(window.start <= offset / 2318.0)
            assertTrue(window.end >= (offset + 237) / 2318.0)
        }
    }

    @Test
    fun markerFollowsContentWhileScrolledAndDoesNotStickToTheViewportEdges() {
        assertEquals(0f, timelineMarkerX(0, 100, 400, 0))
        assertEquals(150f, timelineMarkerX(50, 100, 800, 250))
        assertEquals(-150f, timelineMarkerX(0, 100, 800, 150))
        assertEquals(199f, timelineMarkerX(100, 100, 800, 600))
        assertEquals(199f, timelineMarkerX(Long.MAX_VALUE - 1, Long.MAX_VALUE, 800, 600))
        assertEquals(0f, timelineMarkerX(1, 0, 200, 100))
    }

    @Test
    fun accessibleRulerDispatchesOnlyRealFramePositions() {
        assertEquals(0L, timelineProgressTarget(-1f, 90 * frame, frame))
        assertEquals(4 * frame, timelineProgressTarget(3.6f, 90 * frame, frame))
        assertEquals(89 * frame, timelineProgressTarget(90f, 90 * frame, frame))
        assertEquals(Long.MAX_VALUE - 1, timelineProgressTarget(Float.MAX_VALUE, Long.MAX_VALUE, 2))
        assertNull(timelineProgressTarget(Float.NaN, 90 * frame, frame))
        assertNull(timelineProgressTarget(15f, 90 * frame, 0))
    }

    @Test
    fun frameNudgesNeverStepOutsideTheSequence() {
        assertNull(craftTimelineFrameStep(0, frame * 3, frame, false))
        assertEquals(frame, craftTimelineFrameStep(0, frame * 3, frame, true))
        assertNull(craftTimelineFrameStep(frame * 2, frame * 3, frame, true))
        assertEquals(frame * 2, craftTimelineFrameStep(frame * 3, frame * 3, frame, false))
        assertNull(craftTimelineFrameStep(1, frame * 3, frame, true))
        assertNull(craftTimelineFrameStep(0, frame * 3, null, true))
    }

    @Test
    fun dragDistanceDoesNotLoseLongTicksOrOverflow() {
        val span = 9_007_199_254_740_999L
        assertEquals(span, timelineTouchTicks(512f, 512, span))
        assertEquals(3_002_399_751_580_333L, timelineTouchTicks(1f, 3, span))
        assertEquals(Long.MAX_VALUE / 2 + 1, timelineTouchTicks(.5f, 1, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, timelineTouchTicks(250f, 120, Long.MAX_VALUE))
        assertEquals(0L, timelineTouchTicks(-1f, 100, span))
        assertEquals(0L, timelineTouchTicks(Float.NaN, 100, span))
    }

    @Test
    fun exactAlignedEdgesAcrossTracksWinWithinTheTouchRadiusOnly() {
        val clips = listOf(
            CraftClip("8", "base", "V1", 10 * frame, 60 * frame),
            CraftClip("9", "overlay", "V2", 14 * frame, frame),
            CraftClip("10", "music", "A1", 14 * frame, 2 * frame + 1),
            CraftClip("11", "invalid", "A2", frame, Long.MAX_VALUE),
        )
        val magnets = timelineMagnets(clips, 70 * frame, frame)
        assertEquals(listOf(10 * frame, 14 * frame, 15 * frame), magnets)
        assertEquals(14 * frame, magnets.timelineMagnet(14 * frame + frame / 2, frame / 2))
        assertEquals(15 * frame, magnets.timelineMagnet(15 * frame + 1, 1))
        assertNull(magnets.timelineMagnet(14 * frame - 2, 1))
        assertNull(emptyList<Long>().timelineMagnet(frame, frame))
        val trimEdges = timelineMagnets(clips, 70 * frame, frame, trim, 33 * frame)
        assertEquals(listOf(14 * frame, 15 * frame, 33 * frame), trimEdges)
        assertEquals(4, trim.dragFrames(CraftVideoTrimEdge.START, 3 * frame, trimEdges, frame))
        assertEquals(37, trim.dragFrames(CraftVideoTrimEdge.END, 36 * frame, trimEdges, frame))
    }

    @Test
    fun seekClampsToTheLastVisibleFrameEvenAtTheFarRight() {
        assertEquals(0L, timelineSeekTick(-1, 12 * frame, frame))
        assertEquals(frame, timelineSeekTick(frame / 2, 12 * frame, frame))
        assertEquals(11 * frame, timelineSeekTick(12 * frame, 12 * frame, frame))
        assertEquals(12 * frame, timelineSeekTick(13 * frame, 12 * frame + 1, frame))
        assertEquals(Long.MAX_VALUE - 1, timelineSeekTick(Long.MAX_VALUE, Long.MAX_VALUE, null))
        assertEquals(Long.MAX_VALUE - 1, timelineSeekTick(Long.MAX_VALUE, Long.MAX_VALUE, 2))
    }

    @Test
    fun directHandlesRespectTheExistingInwardTrimContract() {
        val clip = CraftClip("8", "base", "V1", trim.start, trim.duration,
            selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true)
        for (edge in CraftVideoTrimEdge.entries) {
            assertEquals(0, trim.dragFrames(edge, -frame, emptyList(), frame))
            assertEquals(0, trim.dragFrames(edge, frame / 3, emptyList(), 0))
            assertEquals(59, trim.dragFrames(edge, Long.MAX_VALUE, emptyList(), 0))
            val long = trim.copy(duration = 900 * frame)
            assertEquals(300, long.dragFrames(edge, Long.MAX_VALUE, emptyList(), 0))
            val draft = CraftVideoTrimDraft(clip.id, edge, trim.dragFrames(edge, 3 * frame / 2, emptyList(), 0))
            val plan = assertNotNull(craftVideoTrimPlan(trim, "7", listOf(clip), draft))
            assertEquals(58 * frame, plan.resultDuration)
            assertEquals(draft, craftVideoTrimDraft(craftVideoTrimParams(draft), clip.id))
            assertNull(craftVideoTrimPlan(trim, "8", listOf(clip), draft))
        }
    }

    @Test
    fun pinchKeepsTheTimeUnderTheFingersAndFitRestoresTheOrigin() {
        assertEquals(225f, timelineZoomOffset(0f, 225f, 400, 1f, 2f))
        assertEquals(675f, timelineZoomOffset(225f, 225f, 400, 2f, 4f))
        assertEquals(0f, timelineZoomOffset(675f, 225f, 400, 4f, 1f))
        assertEquals(400f, timelineZoomOffset(1200f, 20f, 400, 4f, 2f))
    }

    @Test
    fun movingPinchAnchorsTheOriginalTimeAndTwoFingersCanPanAtTheZoomLimit() {
        // Time 300 on a 2x rail must stay under the fingers as they move from x=200 to x=250.
        assertEquals(350f, timelineZoomOffset(100f, 250f, 400, 2f, 4f, previousFocus = 200f))
        assertEquals(50f, timelineZoomOffset(100f, 250f, 400, 8f, 8f, previousFocus = 200f))
        assertEquals(150f, timelineZoomOffset(100f, 150f, 400, 8f, 8f, previousFocus = 200f))
        assertEquals(0f, timelineZoomOffset(10f, 250f, 400, 8f, 8f, previousFocus = 200f))
        assertEquals(2800f, timelineZoomOffset(2790f, 150f, 400, 8f, 8f, previousFocus = 200f))
    }

    @Test
    fun jumpSkipsCurrentCutAndStopsAtFirstOrLastVisibleFrame() {
        val edges = listOf(3 * frame, 6 * frame)
        val duration = 10 * frame
        assertEquals(0L, edges.timelineJump(3 * frame, duration, frame, false))
        assertEquals(6 * frame, edges.timelineJump(3 * frame, duration, frame, true))
        assertEquals(3 * frame, edges.timelineJump(4 * frame, duration, frame, false))
        assertEquals(6 * frame, edges.timelineJump(4 * frame, duration, frame, true))
        assertEquals(9 * frame, edges.timelineJump(6 * frame, duration, frame, true))
        assertNull(edges.timelineJump(9 * frame, duration, frame, true))
        assertNull(edges.timelineJump(0, duration, frame, false))
        assertNull(edges.timelineJump(0, duration, 0, true))
    }

    @Test
    fun typedFrameUsesIntegerFilmCraftTimeEvenBeyondExactDoubleRange() {
        val index = (Long.MAX_VALUE - 1) / frame
        assertEquals(index * frame, timelineFrameTarget(index.toString(), Long.MAX_VALUE, frame))
        assertNull(timelineFrameTarget((index + 1).toString(), Long.MAX_VALUE, frame))
        assertEquals(0L, timelineFrameTarget("0", 1, frame))
        assertEquals(2 * frame, timelineFrameTarget("٢", 3 * frame, frame))
        for (bad in listOf("", "3", "-1", "2.1", "9".repeat(30)))
            assertNull(timelineFrameTarget(bad, 3 * frame, frame))
    }

    @Test
    fun zoomCentersOnPlayheadAndOnlyFollowsBeyondCurrentViewport() {
        assertEquals(0, timelinePlayheadOffset(0, 100, 800, 200))
        assertEquals(300, timelinePlayheadOffset(50, 100, 800, 200))
        assertEquals(600, timelinePlayheadOffset(100, 100, 800, 200))
        assertEquals(220, timelinePlayheadOffset(50, 100, 800, 200, 220))
        assertEquals(300, timelinePlayheadOffset(50, 100, 800, 200, 200))
        assertEquals(0, timelinePlayheadOffset(50, 100, 200, 200, 220))
    }

    @Test fun splitFollowsTheRightClipAndChecksLinkedLanes() {
        val v = CraftClip("6", "clip", "V1", 0, 90 * frame, selected = true, trackLocked = false, linkId = 5)
        val a = v.copy(id = "7", track = "A1", selected = false)
        val before = listOf(v, a)
        val cut = 45 * frame
        val right = v.copy(id = "8", selected = false, start = cut, duration = cut, linkId = 9)
        val after = listOf(v.copy(duration = cut), a.copy(duration = cut), right,
            right.copy(id = "10", track = "A1"))
        assertTrue(canSplitLinkedClips(v, before, cut))
        assertFalse(canSplitLinkedClips(v, listOf(v, a.copy(trackLocked = true)), cut))
        assertFalse(canSplitLinkedClips(v, listOf(v, a.copy(duration = cut)), cut))
        assertEquals(right, craftClipAfterSplit(before, after, "6", cut))
        assertNull(craftClipAfterSplit(before, after, "6", cut + frame))
        assertNull(craftClipAfterSplit(before, after, "7", cut))
        assertNull(craftClipAfterSplit(before, after + right.copy(id = "11"), "6", cut))
        assertNull(craftClipAfterSplit(before, before, "6", cut))
    }

    @Test fun importedClipLabelsDescribeTheAssetInsteadOfTheProject() {
        val state = CraftWorkspaceState(photo = false, title = "Source.mp4")
        val overlay = CraftClip("1", "c632f7db-6bac-4d77-8208-d426ccb43732.png", "V2", 0, frame)
        assertEquals("Overlay · PNG", state.videoClipLabel(overlay))
        assertEquals("Credits", state.videoClipLabel(overlay.copy(name = "Credits")))
        assertEquals("Audio", state.videoClipLabel(overlay.copy(track = "A2", name = "")))
    }
}
