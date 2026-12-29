package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CraftVideoPositionMonitorTest {
    private val anchor = CraftVideoPosition(960.0, 540.0)
    private val clip = CraftClip(
        id = "42", name = "Overlay", track = "V2", start = 123L, duration = 256L, selected = true,
        positionSnapshot = CraftVideoPositionSnapshot(anchor, animated = false),
        enabled = true, trackEnabled = true, trackLocked = false,
    )
    private val tool = CraftTool("effects.setParam", "Motion", "", "", "", true, null, true)
    private val state = CraftWorkspaceState(
        photo = false, panel = CraftPanel.TIMELINE, time = clip.start,
        clips = listOf(clip), tools = listOf(tool), width = 1920, height = 1080,
    )
    private val frame = CraftVideoPositionFrame(
        photoFittedCanvasRect(480f, 600f, 640, 360)!!, state.width, state.height,
    )

    @Test
    fun monitorMovesOnlyTheCurrentReadyTitleAndKeepsItsBoxInsideTheSequence() {
        val tpf = 8_467_200_000L
        val context = CraftVideoTitleContext("5", "9", tpf * 20, tpf, 1920, 1080, emptyList(), emptyList())
        val title = CraftVideoTitleDraft("Box", 50, 200, 100, 36, 400, 180, color = CraftVideoTitleColor.RED)
        val ready = state.copy(panel = CraftPanel.TEXT, activeVideoSequenceId = "9", time = context.time,
            revision = "5", videoTitleContext = context, videoTitleDraft = title, draftCount = 1, previewReady = true)
        assertEquals(title, craftMovableTitle(ready))
        assertEquals(CraftVideoPosition(1520.0, 900.0), frame.titleAnchor(CraftVideoPosition(1900.0, 1000.0), title))
        assertEquals(CraftVideoPosition(0.0, 101.0), frame.titleAnchor(CraftVideoPosition(-40.0, 100.9), title))
        assertNull(craftMovableTitle(ready.copy(time = 0)))
        assertNull(craftMovableTitle(ready.copy(activeVideoSequenceId = "10")))
        assertNull(craftMovableTitle(ready.copy(revision = "6")))
        assertNull(craftMovableTitle(ready.copy(previewBusy = true)))
        assertNull(craftMovableTitle(ready.copy(draftCount = 2)))
        val shifted = ready.copy(time = tpf, videoTitleContext = context.copy(time = tpf))
        assertEquals(tpf, craftVideoTitlePlan(shifted.videoTitleContext, "5", craftMovableTitle(shifted)!!)!!.start)
    }

    @Test
    fun cutShortcutsOpenTheRequestedInspectorAndDoNotOfferVideoTrimOnAudio() {
        assertEquals("position", CraftCutPage.TRANSFORM.forClip(clip).initialTool)
        assertEquals("speed", CraftCutPage.TIMING.forClip(clip).initialTool)
        assertEquals("transition", CraftCutPage.CLIP.forClip(clip).initialTool)
        for (page in CraftCutPage.entries) assertEquals(CraftCutPage.AUDIO, page.forClip(clip.copy(track = "A2")))
        assertEquals(CraftCutPage.TRIM, CraftCutPage.AUDIO.forClip(clip))
    }

    @Test
    fun downsampledLetterboxedMonitorMapsDragsIntoSequencePixels() {
        assertEquals(Rect(0f, 165f, 480f, 435f), frame.bounds)
        assertEquals(Offset(240f, 300f), frame.anchor(anchor))
        val delta = Offset(30f, -15f)
        assertEquals(CraftVideoPosition(1080.0, 480.0), frame.drag(anchor, delta, false, 6f))
        assertEquals(CraftVideoPosition(990.0, 525.0), frame.drag(anchor, delta, true, 6f))
    }

    @Test
    fun magneticCenterUsesScreenDistanceAndFineCanCrossIt() {
        val origin = CraftVideoPosition(900.0, 410.0)
        assertEquals(CraftVideoPosition(960.0, 450.0), frame.drag(origin, Offset(11f, 10f), false, 6f))
        assertEquals(CraftVideoPosition(996.0, 450.0), frame.drag(origin, Offset(24f, 10f), false, 6f))
        assertEquals(CraftVideoPosition(959.0, 410.0), frame.drag(origin, Offset(59f, 0f), true, 6f))
        val offCenter = CraftVideoPosition(959.75, 540.0)
        assertEquals(CraftVideoPosition(959.75, 580.0), frame.drag(offCenter, Offset(0f, 10f), false, 6f))
    }

    @Test
    fun paragraphSnapsItsCenterRatherThanItsTopLeftAndFineModeBypassesSnap() {
        val title = CraftVideoTitleDraft("Box", 50, 700, 400, 36, 400, 180)
        val origin = CraftVideoPosition(700.0, 400.0)
        assertEquals(CraftVideoPosition(760.0, 450.0), frame.drag(origin, Offset(14f, 12f), false, 6f, title))
        assertEquals(CraftVideoPosition(756.0, 448.0), frame.drag(origin, Offset(56f, 48f), true, 6f, title))
        assertEquals(CraftVideoPosition(956.0, 536.0), frame.drag(origin, Offset(64f, 34f), false, 6f, title))
        assertEquals(CraftVideoPosition(1520.0, 0.0), frame.drag(origin, Offset(400f, -200f), false, 6f, title))
    }

    @Test
    fun oddFrameUsesIntegerTitleAnchorAndSubpixelMotionCenter() {
        val odd = frame.copy(width = 1919, height = 1079)
        val title = CraftVideoTitleDraft("Box", 50, 700, 400, 36, 400, 180)
        assertEquals(CraftVideoPosition(959.5, 539.5), odd.centeredAnchor(null))
        assertEquals(CraftVideoPosition(760.0, 450.0), odd.centeredAnchor(title))
        assertEquals(CraftVideoPosition(960.0, 540.0), odd.centeredAnchor(title.copy(boxWidth = null, boxHeight = null)))
    }

    @Test
    fun invalidGeometryAndUnrepresentableValuesDoNotStage() {
        assertNull(frame.copy(bounds = Rect.Zero).drag(anchor, Offset.Zero, false, 6f))
        assertNull(frame.copy(width = 0).drag(anchor, Offset.Zero, false, 6f))
        assertNull(frame.drag(anchor, Offset(Float.NaN, 0f), true, 6f))
        assertNull(frame.drag(anchor, Offset(1_000_000f, 0f), false, 6f))
    }

    @Test
    fun secondDragUsesStagedAnchorAndRequiresTheSameSingleClip() {
        val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.POSITION)
        val staged = CraftVideoPosition(870.25, 379.0)
        val draft = state.copy(
            draftCount = 1, videoParameterDrafts = mapOf(key to CraftVideoParameterValue.Position(staged)),
        )
        assertEquals(anchor, craftEditableVideoPosition(state, clip.id))
        assertEquals(staged, craftEditableVideoPosition(draft, clip.id))
        assertNull(craftEditableVideoPosition(draft.copy(draftCount = 2), clip.id))
        assertNull(craftEditableVideoPosition(draft, "43"))
        assertNull(craftEditableVideoPosition(state.copy(clips = listOf(clip, clip.copy(id = "43"))), clip.id))
    }

    @Test
    fun positionRequiresAnEditableStaticTargetAndAcknowledgedTime() {
        listOf(
            state.copy(photo = true), state.copy(busy = true), state.copy(playing = true),
            state.copy(timelineSeekReady = false), state.copy(gainAuditionActive = true),
            state.copy(exportActive = true), state.copy(time = clip.start + clip.duration),
            state.copy(time = clip.start - 1), state.copy(tools = listOf(tool.copy(previewable = false))),
            state.copy(clips = listOf(clip.copy(trackLocked = true))),
            state.copy(clips = listOf(clip.copy(positionSnapshot = CraftVideoPositionSnapshot(anchor, true)))),
        ).forEach { assertNull(craftEditableVideoPosition(it, clip.id)) }
    }
}
