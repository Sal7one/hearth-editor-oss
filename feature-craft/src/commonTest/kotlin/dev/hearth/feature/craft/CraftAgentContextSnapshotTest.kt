package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CraftAgentContextSnapshotTest {
    @Test
    fun snapshotCopiesNoUserStringsEvenWhenTheyResembleToolOrTrackMetadata() {
        val secret = "PRIVATE_user_photo_content_/storage/emulated/0/sample.jpg"
        val state = CraftWorkspaceState(
            projectId = secret,
            title = secret,
            error = secret,
            notice = secret,
            query = secret,
            selectedTool = secret,
            parameters = mapOf(secret to secret),
            layers = listOf(CraftLayer(secret, secret, secret, selected = true)),
            tools = listOf(CraftTool(secret, secret, secret, secret, secret, true, secret, true)),
            width = 600,
            height = 400,
            draftCount = 1,
            previewReady = true,
        )
        val snapshot = craftAgentContextSnapshot(state)
        assertFalse(snapshot.toString().contains(secret))
        assertFalse(craftAgentContextJson(snapshot).toString().contains(secret))
        assertTrue(craftAgentContextJson(snapshot).toString().length < 768)
        assertEquals(CraftAgentEditor.PHOTO, snapshot.editor)
        assertEquals(CraftAgentSelection.ONE_PHOTO_LAYER, snapshot.selection)
        assertEquals(CraftAgentCanvas(600, 400), snapshot.canvas)
        assertEquals(1, snapshot.availablePreviewTools)
        assertTrue(snapshot.readiness.hasDraft)
        assertNull(snapshot.timeline)
    }

    @Test
    fun videoSelectionAndTimeUseOnlyBoundedTypedFacts() {
        val state = CraftWorkspaceState(
            photo = false,
            panel = CraftPanel.TIMELINE,
            clips = listOf(CraftClip("private-id", "private-name", "A1", 0, 50, selected = true)),
            time = 25,
            duration = 50,
            playing = true,
            timelineSeekReady = false,
        )
        val snapshot = craftAgentContextSnapshot(state)
        assertEquals(CraftAgentSelection.ONE_AUDIO_CLIP, snapshot.selection)
        assertEquals(CraftAgentPanel.TIMELINE, snapshot.panel)
        assertEquals(CraftAgentTimeline(25, 50, true, false), snapshot.timeline)
        assertFalse(snapshot.toString().contains("private"))
        assertNull(craftAgentContextSnapshot(state.copy(time = 51)).timeline?.positionTicks)
        assertNull(craftAgentContextSnapshot(state.copy(duration = Long.MAX_VALUE)).timeline?.durationTicks)
        assertNull(craftAgentContextSnapshot(state.copy(width = 32769, height = 1)).canvas)
    }

    @Test
    fun oversizedCollectionsAreUnknownInsteadOfPartialCounts() {
        val layer = CraftLayer("id", "name", "type", selected = true)
        val tool = CraftTool("id", "name", "category", "path", "params", true, null, true)
        val state = CraftWorkspaceState(layers = List(257) { layer }, tools = List(257) { tool })
        val snapshot = craftAgentContextSnapshot(state)
        assertEquals(CraftAgentSelection.UNKNOWN, snapshot.selection)
        assertNull(snapshot.availablePreviewTools)
        assertEquals(CraftAgentSelection.MULTIPLE, craftAgentContextSnapshot(state.copy(layers = listOf(layer, layer))).selection)
    }
}
