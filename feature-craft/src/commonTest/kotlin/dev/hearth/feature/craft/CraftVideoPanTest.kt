package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoPanTest {
    private val trim = CraftVideoTrimContext("7", "9", "V1", 1000, 4000, 1000)
    private val source = CraftVideoSlipContext(trim, 12, 3000, 10_000)
    private val point = CraftVideoPosition(960.5, 540.25)
    private val context = CraftVideoGradeContext("7", "9", "V1", 1000, 4000, listOf("motion", "opacity"),
        fade = CraftVideoFadeContext(source, 80f), zoom = CraftVideoZoomContext(source, 100.0), pan = CraftVideoPanContext(source, point))
    private val clip = CraftClip("9", "clip", "V1", 1000, 4000, selected = true, speed = 1.0, reverse = false,
        positionSnapshot = CraftVideoPositionSnapshot(point, false), scaleSnapshot = CraftVideoScaleSnapshot(100f, false, true),
        opacitySnapshot = CraftVideoOpacitySnapshot(80f, false), enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun panZoomAndFadeKeepIndependentOrderedNativeKeyframes() {
        val draft = CraftVideoGradeDraft("9", panX = 20, panY = -30, zoom = CraftVideoZoom.IN, zoomAmount = 10, fade = CraftVideoFade.OUT)
        val plan = craftVideoGradePlan(context, "7", listOf(clip), 2000, draft)!!
        val position = plan.filter { it.parameters["param"]?.jsonPrimitive?.content == "position" }
        assertEquals(listOf(1000L, 4000L), position.map { it.parameters.getValue("time").jsonPrimitive.long })
        assertEquals(listOf(listOf(960.5, 540.25), listOf(980.5, 510.25)), position.map { edit ->
            edit.parameters.getValue("value").jsonArray.map { it.jsonPrimitive.double }
        })
        assertEquals(2, plan.count { it.parameters["param"]?.jsonPrimitive?.content == "scale" })
        assertEquals(2, plan.count { it.parameters["param"]?.jsonPrimitive?.content == "opacity" })
        assertTrue(position.all { it.parameters.getValue("keyframe").jsonPrimitive.boolean })
        assertEquals(10, draft.copy(panX = 0, panY = 0).zoomAmount)
    }

    @Test fun unsafeOrAnimatedPositionIsUnavailable() {
        assertTrue(craftVideoPanValid(context, "7", listOf(clip), 2000))
        assertFalse(craftVideoPanValid(context, "8", listOf(clip), 2000))
        assertFalse(craftVideoPanValid(context, "7", listOf(clip), 1000))
        assertFalse(craftVideoPanValid(context, "7", listOf(clip.copy(positionSnapshot = CraftVideoPositionSnapshot(point, true))), 2000))
        assertFalse(craftVideoPanValid(context, "7", listOf(clip.copy(positionSnapshot = null)), 2000))
        assertFalse(craftVideoPanValid(context, "7", listOf(clip.copy(reverse = true)), 2000))
        assertNull(craftVideoGradePlan(context, "7", listOf(clip), 2000, CraftVideoGradeDraft("9", panX = 201)))
        assertNull(craftVideoGradePlan(context.copy(pan = null), "7", listOf(clip), 2000, CraftVideoGradeDraft("9", panX = 1)))
    }
}
