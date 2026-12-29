package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCard
import dev.hearth.core.automation.WorkshopShortcut
import dev.hearth.feature.craft.CraftClip
import dev.hearth.feature.craft.CraftVideoEffectStackContext
import dev.hearth.feature.craft.CraftVideoSpeedImpactSnapshot
import dev.hearth.feature.craft.CraftWorkspaceState
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkshopVideoEditsTest {
    private val clip = CraftClip("6", "private name", "V1", 0, 90, selected = true, speed = 1.0, reverse = false,
        enabled = true, trackLocked = false, trackEnabled = true)
    private val stack = CraftVideoEffectStackContext("5", "6", "V1", 0, 90, Json.parseToJsonElement(
        """[{"effect":"motion","enabled":true},{"effect":"edge_glow","enabled":true},
            {"effect":"rgb_split","enabled":true,"params":{"secret":"private value"}}]"""
    ).jsonArray)
    private val workspace = CraftWorkspaceState(
        projectId = "sample", photo = false, activeVideoSequenceId = "4", time = 8, duration = 90,
        revision = "5", videoEffectStackContext = stack, clips = listOf(clip),
        videoSpeedImpact = CraftVideoSpeedImpactSnapshot("5", "6", 0, 90, 90, 1, 180, curveMovie = true),
    )

    private fun context(state: CraftWorkspaceState) = buildJsonObject {
        putJsonObject("_tools") {
            put("handoffTarget", "live")
            put("effects", state.chatEffects())
            put("curveEligible", state.chatCurveEligible())
        }
        put("nativeReady", true)
        put("busy", state.busy)
        put("previewBusy", state.previewBusy)
        put("hasDraft", state.draftCount > 0)
        put("pendingReview", false)
        put("playing", state.playing)
        put("durationSeconds", 3)
    }

    @Test fun liveSelectionSuppliesOnlyEffectsAndBindsTheExactNativeSlots() {
        val context = context(workspace)
        assertFalse(context.toString().contains("private"))
        assertEquals(JsonNull, workspace.chatEffects()[0])
        val reorder = WorkshopShortcut.offers("Move RGB split above Edge glow", false, context)
            .single() as WorkshopCard.TimelineOp
        assertTrue(reorder.matches(context))
        assertEquals(Json.parseToJsonElement("""{"kind":"reorder","clip":6,"sequence":4,"from":2,"to":1,
            "fromEffect":"rgb_split","toEffect":"edge_glow"}"""), reorder.operation(6, 4))
        assertFalse(reorder.matches(context(workspace.copy(revision = "6"))))
    }

    @Test fun plainEnglishRampAndHandoffRequireOneIdleVideo() {
        val text = "Add a continuous slow-to-fast speed ramp at 75% strength and play it"
        val cards = WorkshopShortcut.offers(text, false, context(workspace))
        val ramp = cards.first() as WorkshopCard.TimelineOp
        assertEquals("slow_fast", ramp.curve)
        assertEquals(75, ramp.strength)
        assertTrue((cards.last() as WorkshopCard.Playback).play)
        listOf(workspace.copy(playing = true), workspace.copy(exportActive = true),
            workspace.copy(busy = true), workspace.copy(draftCount = 1), workspace.copy(revision = "6"),
            workspace.copy(clips = listOf(clip.copy(selected = false)))).forEach {
            assertTrue(WorkshopShortcut.offers(text, false, context(it)).isEmpty())
        }
    }
}
