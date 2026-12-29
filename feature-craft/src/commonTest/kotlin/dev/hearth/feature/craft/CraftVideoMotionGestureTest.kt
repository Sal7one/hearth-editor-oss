package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CraftVideoMotionGestureTest {
    private val clip = CraftClip("42", "Camera", "V1", 0, 300, selected = true,
        enabled = true, trackEnabled = true, trackLocked = false,
        scaleSnapshot = CraftVideoScaleSnapshot(100f, animated = false, uniform = true),
        rotationSnapshot = CraftVideoRotationSnapshot(0f, animated = false),
        positionSnapshot = CraftVideoPositionSnapshot(CraftVideoPosition(320.0, 180.0), animated = false))
    private val state = CraftWorkspaceState(
        photo = false, panel = CraftPanel.TIMELINE, time = 70, clips = listOf(clip),
        tools = listOf(CraftTool("effects.setParam", "Motion", "", "", "", true, null, true)),
        width = 640, height = 360)
    private val start = Offset(100f, 0f)
    private val initial = VideoMotionGesture(100f, 0f)

    @Test fun pinchAndTwistProduceNativeParametersWithoutChangingTheAnchor() {
        val motion = assertNotNull(editableVideoMotion(state, clip))
        val next = assertNotNull(motion.transform(start, Offset(0f, 150f), fine = false))
        assertEquals(VideoMotionGesture(150f, 90f), next)
        val changes = motion.changes(clip, next)
        assertEquals(listOf(CraftVideoProperty.SCALE, CraftVideoProperty.ROTATION), changes.map { it.key.property })
        for (change in changes) {
            assertEquals(clip.id, change.key.clipId)
            assertNotNull(craftVideoParameterParams(change.key, change.value))
        }
    }

    @Test fun smallDriftIsIgnoredAndFineModeScalesDeltas() {
        val jitter = assertNotNull(initial.transform(start, Offset(101f, 3f), fine = false))
        assertTrue(initial.changes(clip, jitter).isEmpty())
        assertEquals(VideoMotionGesture(112.5f, -22.5f), initial.transform(start, Offset(0f, -150f), true))
        assertEquals(VideoMotionGesture(100f, 45f), initial.transform(start, Offset(71f, 69f), false))
        assertNull(initial.transform(start, Offset.Zero, false))
        assertNull(initial.transform(Offset(Float.NaN, 0f), start, false))
        assertEquals(VideoMotionGesture(10000f, -100f),
            VideoMotionGesture(8000f, 170f).transform(start, Offset(0f, 200f), false))
    }

    @Test fun stagedValuesAreTheNextOriginAndResetsRunLast() {
        val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.SCALE)
        val staged = state.copy(draftCount = 1, previewReady = true,
            videoParameterDrafts = mapOf(key to CraftVideoParameterValue.Scale(50f)))
        val motion = assertNotNull(editableVideoMotion(staged, clip))
        val next = assertNotNull(motion.transform(start, Offset(0f, 200f), false))
        assertEquals(VideoMotionGesture(100f, 90f), next)
        assertEquals(listOf(CraftVideoProperty.ROTATION, CraftVideoProperty.SCALE),
            motion.changes(clip, next).map { it.key.property })
        assertNull(editableVideoMotion(staged.copy(previewReady = false), clip))
        assertNull(editableVideoMotion(staged.copy(previewBusy = true), clip))
        assertNull(editableVideoMotion(staged.copy(time = 300), clip))
        assertNull(editableVideoMotion(staged.copy(draftCount = 2), clip))
    }

    @Test fun skipsNonuniformAndKeyframedPropertiesAndRejectsLockedOrStaleTargets() {
        fun inspect(candidate: CraftClip) = editableVideoMotion(state.copy(clips = listOf(candidate)), candidate)
        val nonUniform = clip.copy(scaleSnapshot = CraftVideoScaleSnapshot(75f, false, false))
        assertEquals(VideoMotionGesture(null, 0f), inspect(nonUniform))
        val animated = CraftVideoRotationSnapshot(10f, true)
        assertNull(inspect(nonUniform.copy(rotationSnapshot = animated)))
        assertEquals(VideoMotionGesture(100f, null), inspect(clip.copy(rotationSnapshot = animated)))
        assertNull(inspect(clip.copy(trackLocked = true)))
        assertNull(editableVideoMotion(state, nonUniform))
    }
}
