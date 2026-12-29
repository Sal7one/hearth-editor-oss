package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoSlipTest {
    private val frame = 8_467_200_000L
    private fun snapshot(type: String = "Movie", hold: String = "false", link: String = "null", sourceIn: Long = frame * 20) =
        Json.parseToJsonElement("""{
            "root":{"children":[{"item":4,"type":"$type","duration":${frame * 100}}]},
            "sequence":{"settings":{"frame_rate":{"num":30,"den":1}},
            "selection":[9],"transitionSelection":[],"gapSelection":null,
            "video":[{"locked":false,"enabled":true,"transitions":[],"items":[{"clip":9,"item":4,
            "start":${frame * 3},"duration":${frame * 60},"sourceIn":$sourceIn,"sourceOut":${sourceIn + frame * 60},
            "frameHold":$hold,"enabled":true,"link":$link,"speed":1.0,"reverse":false}]}],"audio":[]}}
        """).jsonObject
    private val clip get() = CraftClip("9", "clip", "V1", frame * 3, frame * 60,
        selected = true, speed = 1.0, reverse = false, enabled = true, trackLocked = false, trackEnabled = true)

    @Test fun sourceWindowIsBoundedInBothDirectionsAndDoesNotMoveTimeline() {
        val context = craftVideoSlipContext(snapshot(), "7")!!
        assertTrue(craftVideoSlipPlan(context, "7", listOf(clip), frame * 4, CraftVideoSlipDraft("9", -20)))
        assertFalse(craftVideoSlipPlan(context, "7", listOf(clip), frame * 4, CraftVideoSlipDraft("9", -21)))
        assertTrue(craftVideoSlipPlan(context, "7", listOf(clip), frame * 4, CraftVideoSlipDraft("9", 20)))
        assertFalse(craftVideoSlipPlan(context, "7", listOf(clip), frame * 4, CraftVideoSlipDraft("9", 21)))
        assertFalse(craftVideoSlipPlan(context, "7", listOf(clip), frame * 4, CraftVideoSlipDraft("9", 0)))
        assertFalse(craftVideoSlipPlan(context, "8", listOf(clip), frame * 4, CraftVideoSlipDraft("9", 1)))
        assertFalse(craftVideoSlipPlan(context, "7", listOf(clip), frame * 63, CraftVideoSlipDraft("9", 1)))
        val draft = CraftVideoSlipDraft("9", -5)
        assertEquals(draft, craftVideoSlipDraft(craftVideoSlipParams(draft), "9"))
        assertEquals(-5, Json.parseToJsonElement(craftVideoSlipParams(draft)!!).jsonObject["deltaFrames"]!!.jsonPrimitive.int)
        val later = CraftVideoSlipDraft("9", 5)
        assertEquals(later, craftVideoSlipDraft(craftVideoSlipParams(later), "9"))
        assertEquals(5, Json.parseToJsonElement(craftVideoSlipParams(later)!!).jsonObject["deltaFrames"]!!.jsonPrimitive.int)
    }

    @Test fun heldSubclipLinkedOrUninspectedSourceFailsClosed() {
        assertNull(craftVideoSlipContext(snapshot(type = "Subclip"), "7"))
        assertNull(craftVideoSlipContext(snapshot(hold = "true"), "7"))
        assertNull(craftVideoSlipContext(snapshot(hold = "null"), "7"))
        assertNull(craftVideoSlipContext(snapshot(link = "1"), "7"))
        assertNull(craftVideoSlipContext(snapshot(sourceIn = 3), "7"))
        assertNull(craftVideoSlipDraft("""{"clip":9,"deltaFrames":0}""", "9"))
        assertNull(craftVideoSlipDraft("""{"clip":9,"deltaFrames":-1,"linked":false}""", "9"))
    }
}
