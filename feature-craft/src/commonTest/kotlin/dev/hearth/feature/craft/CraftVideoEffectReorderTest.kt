package dev.hearth.feature.craft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class CraftVideoEffectReorderTest {
    private val effects = Json.parseToJsonElement(
        """[{"effect":"motion","enabled":true},
            {"effect":"gaussian_blur","enabled":true,"params":{"blurriness":{"keyframes":3}}},
            {"effect":"invert","enabled":true},
            {"effect":"gaussian_blur","enabled":false}]""",
    ).jsonArray
    private val context = CraftVideoEffectStackContext("42", "7", "V1", 10, 50, effects)
    private val clip = CraftClip("7", "clip", "V1", 10, 50, selected = true, enabled = true, trackLocked = false, trackEnabled = true)
    private val state = CraftWorkspaceState(
        projectId = "project", photo = false, activeVideoSequenceId = "9", time = 20, duration = 60,
        revision = "42", videoEffectStackContext = context, clips = listOf(clip),
    )

    @Test fun disabledDuplicateMovesUpUsingItsNativePositionAndBothEffectKeys() {
        val action = assertNotNull(craftVideoEffectReorder(state, 3, 2))
        assertEquals(
            Json.parseToJsonElement("""{"sequence":9,"clip":7,"from":3,"to":2,"fromEffect":"gaussian_blur","toEffect":"invert"}""").jsonObject,
            action.parameters(state),
        )
        assertEquals(listOf(0, 1, 3, 2), effects.indices.sortedBy(action::displayIndex))
    }

    @Test fun oneReviewCanMoveAnAnimatedEntryAcrossSeveralSlotsInEitherDirection() {
        val down = assertNotNull(craftVideoEffectReorder(state, 1, 3))
        val up = assertNotNull(craftVideoEffectReorder(state, 3, 1))
        assertEquals(listOf(0, 2, 3, 1), effects.indices.sortedBy(down::displayIndex))
        assertEquals(listOf(0, 3, 1, 2), effects.indices.sortedBy(up::displayIndex))
        assertEquals(effects, context.effects)
    }

    @Test fun boundariesNoOpsAndCrossingHiddenRowsAreUnavailable() {
        for ((from, to) in listOf(1 to 1, 1 to 0, 0 to 1, 3 to 4, -1 to 1, 1 to Int.MAX_VALUE)) {
            assertNull(craftVideoEffectReorder(state, from, to))
        }
        for (key in listOf("motion", "unrecognized")) {
            val hidden = Json.parseToJsonElement(effects.toString().replace("invert", key)).jsonArray
            val gap = state.copy(videoEffectStackContext = context.copy(effects = hidden))
            assertNull(craftVideoEffectReorder(gap, 1, 3))
            assertNull(craftVideoEffectReorder(gap, 3, 1))
        }
        val tooMany = context.copy(effects = JsonArray(List(257) { effects[1] }))
        assertNull(craftVideoEffectReorder(state.copy(videoEffectStackContext = tooMany), 1, 2))
    }

    @Test fun reviewRejectsChangedTargetRevisionOrStackEvenWhenTheKeysMatch() {
        val action = assertNotNull(craftVideoEffectReorder(state, 1, 3))
        val changed = Json.parseToJsonElement(effects.toString().replace("false", "true")).jsonArray
        for (newState in listOf(
            state.copy(projectId = "other"), state.copy(activeVideoSequenceId = "10"), state.copy(time = 21),
            state.copy(revision = "43"), state.copy(videoEffectStackContext = context.copy(effects = changed)),
            state.copy(clips = listOf(clip.copy(trackLocked = true))), state.copy(clips = listOf(clip.copy(id = "8"))),
            state.copy(clips = listOf(clip, clip.copy(id = "8"))), state.copy(videoEffectStackContext = null),
        )) assertNull(action.parameters(newState))
    }

    @Test fun controlsAreUnavailableDuringPlaybackSeekExportOrPendingEdits() {
        for (blocked in listOf(
            state.copy(photo = true), state.copy(playing = true), state.copy(timelineSeekReady = false),
            state.copy(time = 60), state.copy(busy = true), state.copy(previewBusy = true),
            state.copy(exportActive = true), state.copy(gainAuditionActive = true), state.copy(draftCount = 1),
            state.copy(stagedTools = setOf("effects.remove")), state.copy(activeVideoSequenceId = null),
        )) assertNull(craftVideoEffectReorder(blocked, 1, 2))
    }
}
