package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoCropTest {
    private fun sequence(effects: String = """[{"effect":"motion"},{"effect":"opacity"}]""", selection: String = "[9]", locked: Boolean = false) =
        Json.parseToJsonElement("""{
          "selection":$selection,"transitionSelection":[],"gapSelection":null,
          "video":[{"locked":$locked,"enabled":true,"items":[{"clip":9,"start":100,"duration":500,
            "enabled":true,"effects":$effects}]}],"audio":[]
        }""").jsonObject
    private val clip = CraftClip("9", "clip", "V1", 100, 500, selected = true,
        enabled = true, trackLocked = false, trackEnabled = true)

    @Test
    fun createsOneCropAndAllFourStaticParametersForTheExplicitClip() {
        val context = craftVideoCropContext(sequence(), "7")!!
        val draft = CraftVideoCropDraft("9", left = 15, top = 4, right = 10, bottom = 2)
        val edits = craftVideoCropPlan(context, "7", listOf(clip), 200, draft)!!
        assertEquals(listOf("effects.apply") + List(4) { "effects.setParam" }, edits.map { it.command })
        assertEquals("crop", edits.first().parameters["effect"]?.jsonPrimitive?.content)
        assertEquals(9L, edits.first().parameters["clips"]!!.jsonArray.single().jsonPrimitive.long)
        assertEquals(listOf("left", "top", "right", "bottom"), edits.drop(1).map { it.parameters["param"]!!.jsonPrimitive.content })
        assertEquals(listOf(15, 4, 10, 2), edits.drop(1).map { it.parameters["value"]!!.jsonPrimitive.int })
        assertTrue(edits.drop(1).all { it.parameters["effect"]?.jsonPrimitive?.content == "crop" && "keyframe" !in it.parameters })
    }

    @Test
    fun existingCropAndAmbiguousOrLockedTargetsAreRefused() {
        assertNull(craftVideoCropContext(sequence(effects = """[{"effect":"crop"},{"effect":"motion"}]"""), "7"))
        assertNull(craftVideoCropContext(sequence(effects = "null"), "7"))
        assertNull(craftVideoCropContext(sequence(selection = "[9,10]"), "7"))
        assertNull(craftVideoCropContext(sequence(locked = true), "7"))
        assertNull(craftVideoCropContext(sequence(), "not-a-revision"))
    }

    @Test
    fun neutralInvalidStaleAndOutOfClipDraftsDoNotCreateCommands() {
        val context = craftVideoCropContext(sequence(), "7")!!
        fun plan(draft: CraftVideoCropDraft, revision: String = "7", at: Long = 200, target: CraftClip = clip) =
            craftVideoCropPlan(context, revision, listOf(target), at, draft)
        assertNull(plan(CraftVideoCropDraft("9")))
        assertNull(plan(CraftVideoCropDraft("9", left = 50, right = 50)))
        assertNull(plan(CraftVideoCropDraft("9", top = -1)))
        assertNull(plan(CraftVideoCropDraft("9", left = 1), revision = "8"))
        assertNull(plan(CraftVideoCropDraft("9", left = 1), at = 600))
        assertNull(plan(CraftVideoCropDraft("9", left = 1), target = clip.copy(trackLocked = true)))
        assertNotNull(plan(CraftVideoCropDraft("9", left = 99)))
    }
}
