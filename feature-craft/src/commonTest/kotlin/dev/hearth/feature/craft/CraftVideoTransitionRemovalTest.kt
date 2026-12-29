package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class CraftVideoTransitionRemovalTest {
    private val frame = 8_467_200_000L
    private val sequence = """{"settings":{"frame_rate":{"num":30,"den":1}},"selection":[7],"transitionSelection":[],"gapSelection":null,
        "video":[{"enabled":true,"locked":false,"items":[{"clip":7,"start":0,"duration":${frame * 60},"enabled":true},{"clip":8,"start":${frame * 60},"duration":${frame * 60},"enabled":true}],
        "transitions":[{"id":31,"effect":"cross_dissolve","start":${frame * 29},"duration":${frame * 2},"align":"start","from":7,"to":8}]}],
        "audio":[{"items":[],"transitions":[]}]}"""
    private fun context(raw: String = sequence) = craftTransitionRemovalContext(Json.parseToJsonElement(raw).jsonObject, "5")
    private val clip = CraftClip("7", "clip", "V1", 0, frame * 60, selected = true, enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun `only attached transition on selected unlocked video clip can be reviewed`() {
        val value = context()!!
        assertTrue(craftTransitionRemoveValid(value, "5", listOf(clip), frame * 30, 31))
        assertFalse(craftTransitionRemoveValid(value, "6", listOf(clip), frame * 30, 31))
        assertFalse(craftTransitionRemoveValid(value, "5", listOf(clip), frame * 31, 31))
        assertFalse(craftTransitionRemoveValid(value, "5", listOf(clip), frame * 30 + 1, 31))
        assertNull(context(sequence.replace("\"locked\":false", "\"locked\":true")))
        assertTrue(context(sequence.replace("\"from\":7", "\"from\":9"))!!.transitions.isEmpty())
    }

    @Test fun `duplicate transition ids and ambiguous targets fail closed`() {
        val duplicate = sequence.replace("\"audio\":[{\"items\":[],\"transitions\":[]}]", "\"audio\":[{\"items\":[],\"transitions\":[{\"id\":31,\"from\":null,\"to\":null}]}]")
        assertNull(context(duplicate))
        val params = craftTransitionRemoveParams(31)!!
        assertEquals(31L, craftTransitionRemoveId(params))
        assertNull(craftTransitionRemoveId("""{"transitions":[31,32]}"""))
        assertNull(craftTransitionRemoveId("""{"transitions":[31],"other":true}"""))
    }

    @Test fun `duration can only shorten known aligned transitions at an overlapping frame`() {
        val startRaw = sequence.replace("\"start\":${frame * 29},\"duration\":${frame * 2},\"align\":\"start\"", "\"start\":${frame * 60},\"duration\":${frame * 2},\"align\":\"start\"")
        val value = context(startRaw)!!
        val plan = assertNotNull(craftTransitionDurationPlan(value, "5", listOf(clip), frame * 60, 31, 1))
        assertEquals(frame * 60, plan.start)
        assertEquals(frame, plan.duration)
        assertNull(craftTransitionDurationPlan(value, "5", listOf(clip), frame * 61, 31, 1))
        assertNull(craftTransitionDurationPlan(value, "5", listOf(clip), frame * 60, 31, 2))
        assertNull(craftTransitionDurationPlan(context(startRaw.replace("\"align\":\"start\"", "\"align\":\"center\"")), "5", listOf(clip), frame * 60, 31, 1))
        val endRaw = startRaw.replace("\"start\":${frame * 60},\"duration\":${frame * 2},\"align\":\"start\"", "\"start\":${frame * 58},\"duration\":${frame * 2},\"align\":\"end\"")
        val end = context(endRaw)!!
        assertEquals(frame * 59, assertNotNull(craftTransitionDurationPlan(end, "5", listOf(clip), frame * 59, 31, 1)).start)
        assertEquals(31L to 1, craftTransitionDurationDraft(craftTransitionDurationParams(31, 1)!!))
        assertNull(craftTransitionDurationDraft("""{"transition":31,"frames":1,"reverse":true}"""))
    }

    @Test fun `centered and custom transitions shorten around the native anchor and cover the cut`() {
        val center = sequence.replace("\"start\":${frame * 29},\"duration\":${frame * 2},\"align\":\"start\"", "\"start\":${frame * 58},\"duration\":${frame * 4},\"align\":\"center\"")
        val centered = assertNotNull(craftTransitionDurationPlan(context(center), "5", listOf(clip), frame * 59, 31, 2))
        assertEquals(frame * 59, centered.start)
        val custom = sequence.replace("\"start\":${frame * 29},\"duration\":${frame * 2},\"align\":\"start\"", "\"start\":${frame * 55},\"duration\":${frame * 8},\"align\":\"custom\"")
        val customPlan = assertNotNull(craftTransitionDurationPlan(context(custom), "5", listOf(clip), frame * 59, 31, 4))
        assertEquals(frame * 57, customPlan.start)
        assertNull(craftTransitionDurationPlan(context(custom.replace("\"align\":\"custom\"", "\"align\":\"center\"")), "5", listOf(clip), frame * 59, 31, 4))
    }
}
